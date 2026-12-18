"""OrbitAI's agent graph (LangGraph).

    START -> context -> model -> (tool calls?) -> tools -> model -> ... -> END

- context (Context agent): local time, relevant memories, open tasks, document count.
- model: the LLM with every agent's tools (Memory, Task, Research, Device); one call can plan several steps.
- tools (Workflow agent): runs each tool call with its risk policy; sensitive/irreversible calls become
  approvals instead of actions. Everything is audited per run.
"""

from __future__ import annotations

import uuid
from dataclasses import dataclass
from typing import TypedDict
from zoneinfo import ZoneInfo

from langgraph.graph import END, START, StateGraph
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.agents import tools as agent_tools
from app.core.security import utcnow
from app.embeddings import Embedder
from app.llm import ChatTurn, LLMError, ToolCall
from app.models import AgentRun, Document, User
from app.services import memory_service, task_service

MAX_TOOL_ROUNDS = 6

AGENT_PROMPT = """You are OrbitAI, a personal AI operating system for {name}: one assistant across their
phone, earbuds and laptop. Be calm, warm and concise. Current local time: {now} ({tz}).

You coordinate specialized agents through tools:
- Memory agent: save_memory when the user explicitly asks you to remember something (resolve "tomorrow"
  etc. to real dates first); search_memories to look things up. Never invent memories.
- Task agent: create_task / list_tasks / update_task / complete_task. Reminders ring on the user's
  phone at remind_at. "Remind me at 5 to call Priya" -> create_task with due_at/remind_at at 17:00 local.
  For daily plans, list today's and overdue tasks and propose a realistic order.
  To schedule a call ("remind me to call Priya at 5"), set call_contact so the reminder has a Call button.
- Research agent: search_documents for questions about the user's uploaded files; cite file names.
- Device agent (acts on the user's phone/laptop; the phone looks up contacts and apps itself, so
  never ask for phone numbers):
  open_app to just open an app ("on my laptop" -> device laptop); call_contact to phone someone now;
  send_message for "send/message/text/WhatsApp Priya ..." (keep the user's exact words; the phone reads
  it back and sends only after they say yes, so say it's ready to confirm, never that it was sent);
  play_media for "play X on YouTube/Spotify"; navigate for directions; phone_setting for alarms,
  timers, flashlight, Do Not Disturb; phone_task for anything else inside an app ("open Amazon and add
  batteries to my cart"). Scheduled/later messages aren't supported: say so, and offer a reminder.
- Deleting things needs the user's approval: if a tool says so, tell the user to confirm in OrbitAI.
Use tools only when they help; answer simple questions directly. Report what you actually did.

What you remember about the user:
{memories}

Open tasks:
{tasks}

Uploaded documents: {documents}.
The user is talking from: {device}."""

DEVICE_LABELS = {"android": "their Android phone", "web": "the web dashboard on their laptop", "windows": "their Windows laptop"}


class AgentState(TypedDict):
    instructions: str
    items: list[dict]
    calls: list[ToolCall]
    text: str
    model: str
    rounds: int


@dataclass
class AgentResult:
    text: str
    model: str
    run_id: uuid.UUID
    actions: list[dict]
    approvals: list[dict]
    saved_memories: list[dict]
    device_actions: list[dict]


async def run_agent(
    *,
    db: AsyncSession,
    llm,
    embedder: Embedder,
    user: User,
    message: str,
    history: list[ChatTurn],
    style: str,
    tz: ZoneInfo,
    conversation_id: uuid.UUID | None,
    client: str | None = None,
    capabilities: frozenset[str] = frozenset(),
    hub=None,
) -> AgentResult:
    name = user.display_name or "the user"
    user_id = user.id
    run = AgentRun(user_id=user_id, conversation_id=conversation_id, request=message[:2000], agents=[], status="running", steps=0)
    db.add(run)
    await db.commit()
    run_id = run.id
    ctx = agent_tools.ToolContext(
        db=db, embedder=embedder, user_id=user_id, user_message=message, tz=tz, run_id=run_id,
        client=client, capabilities=capabilities, hub=hub,
    )  # fmt: skip
    tool_specs = agent_tools.specs()

    async def context_node(state: AgentState) -> dict:
        memories = await memory_service.recall(db, embedder, user_id, message)
        open_tasks = await task_service.list_tasks(db, user_id, status="todo", limit=15)
        doc_count = await db.scalar(select(func.count(Document.id)).where(Document.user_id == user_id)) or 0
        instructions = AGENT_PROMPT.format(
            name=name,
            now=utcnow().astimezone(tz).strftime("%A %d %B %Y, %H:%M"),
            tz=tz.key,
            memories="\n".join(f"- (saved {m.created_at:%d %b %Y}) {m.content}" for m in memories) or "(nothing saved yet)",
            tasks="\n".join(task_service.describe(t, tz) for t in open_tasks) or "(none)",
            documents=doc_count,
            device=DEVICE_LABELS.get(client or "", "an OrbitAI app"),
        )
        await db.commit()  # end the read transaction before the slow model call
        return {"instructions": instructions + "\n\n" + style}

    async def model_node(state: AgentState) -> dict:
        step = await llm.tool_step(instructions=state["instructions"], items=state["items"], tools=tool_specs)
        return {"items": state["items"] + step.items, "calls": step.tool_calls, "text": step.text, "model": step.model}

    async def tools_node(state: AgentState) -> dict:
        outputs = []
        for call in state["calls"]:
            result = await agent_tools.execute(ctx, call.name, call.arguments)
            outputs.append({"type": "function_call_output", "call_id": call.call_id, "output": result[:6000]})
        return {"items": state["items"] + outputs, "calls": [], "rounds": state["rounds"] + 1}

    def after_model(state: AgentState) -> str:
        return "tools" if state["calls"] and state["rounds"] < MAX_TOOL_ROUNDS else END

    graph = StateGraph(AgentState)
    graph.add_node("context", context_node)
    graph.add_node("model", model_node)
    graph.add_node("tools", tools_node)
    graph.add_edge(START, "context")
    graph.add_edge("context", "model")
    graph.add_conditional_edges("model", after_model, {"tools": "tools", END: END})
    graph.add_edge("tools", "model")

    items = [{"role": t.role, "content": t.content} for t in history] + [{"role": "user", "content": message}]
    try:
        final = await graph.compile().ainvoke(
            {"instructions": "", "items": items, "calls": [], "text": "", "model": "", "rounds": 0},
            {"recursion_limit": 4 * MAX_TOOL_ROUNDS + 5},
        )
    except LLMError:
        await _finish(db, run_id, ctx, status="failed", rounds=0, error="model unavailable")
        raise
    text = final["text"] or (
        "I started on that but couldn't finish in time. Here's what I did so far." if ctx.actions else "Sorry, I couldn't come up with an answer."
    )
    await _finish(db, run_id, ctx, status="completed", rounds=final["rounds"])
    return AgentResult(text, final["model"], run_id, ctx.actions, ctx.approvals, ctx.saved_memories, ctx.device_actions)


async def _finish(db: AsyncSession, run_id: uuid.UUID, ctx: agent_tools.ToolContext, *, status: str, rounds: int, error: str | None = None) -> None:
    run = await db.get(AgentRun, run_id)
    if run is not None:
        run.status = status
        run.steps = rounds
        run.agents = sorted(ctx.agents_used | {"context"})
        run.error = error
        run.finished_at = utcnow()
        await db.commit()
