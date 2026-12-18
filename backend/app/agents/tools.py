"""Agent tools: what OrbitAI's agents can do, each with an owning agent and a risk level.

Risk levels: "low" runs immediately; "device" runs on the user's own device, which confirms first (a
phone call shows a cancel countdown); "sensitive"/"irreversible" creates an Approval and waits for the
user. Every call is written to the tool_executions audit log.
"""

from __future__ import annotations

import json
import uuid
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from datetime import timedelta
from typing import Any
from zoneinfo import ZoneInfo

from sqlalchemy.ext.asyncio import AsyncSession

from app.core.errors import AppError
from app.core.security import utcnow
from app.embeddings import Embedder
from app.models import Approval, MemorySuggestion, ToolExecution
from app.schemas.memory import MemoryOut
from app.services import document_service, memory_policy, memory_service, task_service

APPROVAL_TTL = timedelta(hours=24)


@dataclass
class ToolContext:
    db: AsyncSession
    embedder: Embedder
    user_id: uuid.UUID
    user_message: str
    tz: ZoneInfo
    run_id: uuid.UUID | None = None
    # Who is asking: "android" | "web" | "windows" | None, and what that device can do itself
    # ("open_app", "phone_call"), sent by the app in X-Orbit-Client / X-Orbit-Capabilities.
    client: str | None = None
    capabilities: frozenset[str] = frozenset()
    hub: Any = None  # app.realtime.Hub, for commands to other devices
    # Plain snapshots (not ORM objects), so they stay valid whatever happens to the session.
    actions: list[dict] = field(default_factory=list)
    approvals: list[dict] = field(default_factory=list)
    saved_memories: list[dict] = field(default_factory=list)
    device_actions: list[dict] = field(default_factory=list)  # for the asking device to carry out
    agents_used: set[str] = field(default_factory=set)


Handler = Callable[[ToolContext, dict[str, Any]], Awaitable[str]]


@dataclass(frozen=True)
class Tool:
    name: str
    agent: str
    risk: str
    description: str
    parameters: dict[str, Any]
    handler: Handler
    summarize: Callable[[dict[str, Any]], str] = lambda args: ""

    def spec(self) -> dict[str, Any]:
        return {"type": "function", "name": self.name, "description": self.description, "parameters": self.parameters}


def _obj(properties: dict[str, Any], required: list[str]) -> dict[str, Any]:
    return {"type": "object", "properties": properties, "required": required, "additionalProperties": False}


def _uuid(args: dict[str, Any], key: str) -> uuid.UUID:
    try:
        return uuid.UUID(str(args.get(key)))
    except ValueError as exc:
        raise AppError(422, "invalid_id", f"'{args.get(key)}' is not a valid id.") from exc


# ---- Memory agent ------------------------------------------------------------------------------


async def save_memory(ctx: ToolContext, args: dict[str, Any]) -> str:
    content = " ".join(str(args.get("content", "")).split())[:500]
    kind = str(args.get("kind", "note"))
    if kind not in memory_policy.KINDS:
        kind = "note"
    if not content:
        raise AppError(422, "validation_error", "Memory content is empty.")
    if memory_policy.is_save_request(ctx.user_message):
        memory = await memory_service.create(ctx.db, ctx.embedder, ctx.user_id, content, kind=kind)
        ctx.saved_memories.append(MemoryOut.model_validate(memory).model_dump(mode="json"))
        return f"Saved memory: {memory.content}"
    # Intentional-memory policy: the user didn't ask, so only suggest it.
    suggestion = MemorySuggestion(user_id=ctx.user_id, content=content, kind=kind, reason=str(args.get("reason", ""))[:300] or None)
    ctx.db.add(suggestion)
    await ctx.db.commit()
    return "Not saved: the user didn't explicitly ask. A memory suggestion was created that they can accept in the Memory screen."


async def search_memories(ctx: ToolContext, args: dict[str, Any]) -> str:
    found = await memory_service.search(ctx.db, ctx.embedder, ctx.user_id, str(args.get("query", "")), limit=8)
    if not found:
        return "No matching memories."
    return "\n".join(f"[memory {s.memory.id}] (saved {s.memory.created_at:%d %b %Y}) {s.memory.content}" for s in found)


async def delete_memory(ctx: ToolContext, args: dict[str, Any]) -> str:
    memory = await memory_service.get_owned(ctx.db, ctx.user_id, _uuid(args, "memory_id"))
    content = memory.content
    await memory_service.delete(ctx.db, ctx.user_id, memory.id)
    return f"Deleted memory: {content}"


# ---- Task agent --------------------------------------------------------------------------------

TIME_HELP = "ISO 8601 in the user's local time, e.g. 2026-12-19T17:00 (or a date like 2026-12-19)."


async def create_task(ctx: ToolContext, args: dict[str, Any]) -> str:
    due = task_service.parse_when(args.get("due_at"), ctx.tz)
    remind = task_service.parse_when(args.get("remind_at"), ctx.tz)
    if remind is None and due is not None and args.get("remind", True) and due > utcnow():
        remind = due  # a timed task reminds at its time unless told otherwise
    contact = " ".join(str(args.get("call_contact") or "").split())
    task = await task_service.create(
        ctx.db, ctx.user_id, title=str(args.get("title", "")), notes=args.get("notes"), priority=str(args.get("priority") or "medium"),
        due_at=due, remind_at=remind, source="agent", action={"type": "call", "contact": contact} if contact else None,
    )  # fmt: skip
    extra = f" The reminder will offer a button to call {contact}." if contact else ""
    return "Created " + task_service.describe(task, ctx.tz) + extra


async def list_tasks(ctx: ToolContext, args: dict[str, Any]) -> str:
    status = str(args.get("status") or "todo")
    due_before = task_service.parse_when(args.get("due_before"), ctx.tz)
    tasks = await task_service.list_tasks(ctx.db, ctx.user_id, status=status, due_before=due_before, limit=50)
    return "\n".join(task_service.describe(t, ctx.tz) for t in tasks) or "No tasks."


async def update_task(ctx: ToolContext, args: dict[str, Any]) -> str:
    changes: dict[str, Any] = {}
    for key in ("title", "notes", "priority", "status"):
        if args.get(key) is not None:
            changes[key] = args[key]
    for key in ("due_at", "remind_at"):
        if key in args:
            changes[key] = task_service.parse_when(args[key], ctx.tz)
    task = await task_service.update(ctx.db, ctx.user_id, _uuid(args, "task_id"), **changes)
    return "Updated " + task_service.describe(task, ctx.tz)


async def complete_task(ctx: ToolContext, args: dict[str, Any]) -> str:
    task = await task_service.update(ctx.db, ctx.user_id, _uuid(args, "task_id"), status="done")
    return "Completed " + task_service.describe(task, ctx.tz)


async def delete_task(ctx: ToolContext, args: dict[str, Any]) -> str:
    task = await task_service.delete(ctx.db, ctx.user_id, _uuid(args, "task_id"))
    return f"Deleted task: {task.title}"


# ---- Research agent ----------------------------------------------------------------------------


async def search_documents(ctx: ToolContext, args: dict[str, Any]) -> str:
    passages = await document_service.search(ctx.db, ctx.embedder, ctx.user_id, str(args.get("query", "")), limit=5)
    if not passages:
        return "Nothing relevant in the user's documents."
    return "\n\n".join(f'[source: "{p.filename}", part {p.chunk_index + 1}]\n{p.content}' for p in passages)


# ---- Device agent --------------------------------------------------------------------------------


def _target_device(ctx: ToolContext, requested: str | None) -> str:
    requested = (requested or "this_device").lower()
    if requested in ("phone", "laptop"):
        return requested
    return "laptop" if ctx.client in ("web", "windows") else "phone"


async def open_app(ctx: ToolContext, args: dict[str, Any]) -> str:
    app = " ".join(str(args.get("app_name") or "").split())[:80]
    if not app:
        raise AppError(422, "validation_error", "Which app should I open?")
    device = _target_device(ctx, args.get("device"))
    if device == "laptop":
        sent = ctx.hub.send_command(ctx.user_id, "windows", {"action": "open_app", "target": app}) if ctx.hub else 0
        if not sent:
            return ("Not opened: the OrbitAI laptop companion isn't running. Tell the user to start it on their laptop "
                    "(Devices page in the dashboard).")
        return f"Sent to the laptop: open {app}. The companion opens it if it's on the user's approved list, and says so if not."
    if "open_app" not in ctx.capabilities:
        return "Not opened: phone apps can only be opened when the user is talking from the OrbitAI phone app."
    ctx.device_actions.append({"type": "open_app", "target": app})
    return f"Opening {app} on the phone now. (The phone finds the installed app; if it isn't installed it tells the user.)"


async def call_contact(ctx: ToolContext, args: dict[str, Any]) -> str:
    name = " ".join(str(args.get("contact_name") or "").split())[:100]
    if not name:
        raise AppError(422, "validation_error", "Who should I call?")
    if "phone_call" not in ctx.capabilities:
        return "Not called: calls can only be placed when the user is talking from the OrbitAI phone app."
    ctx.device_actions.append({"type": "call", "target": name})
    return (f"The phone is looking up {name} in the user's contacts (they never leave the phone) and will call after a "
            "3-second countdown the user can cancel. If several people match, it asks which one.")


def _clean(value: Any, limit: int) -> str:
    return " ".join(str(value or "").split())[:limit]


def _needs(ctx: ToolContext, capability: str, what: str) -> str | None:
    if capability in ctx.capabilities:
        return None
    return f"Not done: {what} only works when the user is talking from the OrbitAI phone app (with app actions turned on)."


async def send_message(ctx: ToolContext, args: dict[str, Any]) -> str:
    contact, text = _clean(args.get("contact_name"), 100), " ".join(str(args.get("text") or "").split(" "))[:1000].strip()
    app = _clean(args.get("app"), 20).lower() or "whatsapp"
    if not contact or not text:
        raise AppError(422, "validation_error", "Who should I message, and what should it say?")
    if app not in MESSAGE_APPS:
        raise AppError(422, "validation_error", f"Messages can go by {', '.join(MESSAGE_APPS)}.")
    if blocked := _needs(ctx, "messaging", "sending messages"):
        return blocked
    ctx.device_actions.append({"type": "send_message", "target": contact, "app": app, "text": text})
    return (f"The phone will find {contact} in the user's contacts, read the message back and send it by {app} only after "
            "the user says yes. Tell the user it's ready to confirm; don't claim it was sent.")


async def play_media(ctx: ToolContext, args: dict[str, Any]) -> str:
    query = _clean(args.get("query"), 200)
    app = _clean(args.get("app"), 20).lower() or "youtube"
    if not query:
        raise AppError(422, "validation_error", "What should I play?")
    if blocked := _needs(ctx, "media", "playing media"):
        return blocked
    ctx.device_actions.append({"type": "play_media", "target": query, "app": app})
    return f"Playing '{query}' on {app} on the phone now."


async def navigate(ctx: ToolContext, args: dict[str, Any]) -> str:
    destination = _clean(args.get("destination"), 200)
    mode = _clean(args.get("mode"), 12).lower() or "driving"
    if not destination:
        raise AppError(422, "validation_error", "Where to?")
    if blocked := _needs(ctx, "media", "navigation"):
        return blocked
    ctx.device_actions.append({"type": "navigate", "target": destination, "value": mode})
    return f"Starting {mode} directions to {destination} in Google Maps on the phone."


async def phone_setting(ctx: ToolContext, args: dict[str, Any]) -> str:
    setting = _clean(args.get("setting"), 20).lower()
    value = _clean(args.get("value"), 40)
    if setting not in PHONE_SETTINGS:
        raise AppError(422, "validation_error", f"I can change: {', '.join(PHONE_SETTINGS)}.")
    if blocked := _needs(ctx, "media", "phone settings"):
        return blocked
    ctx.device_actions.append({"type": "phone_setting", "target": setting, "value": value})
    return f"The phone will set {setting} {value}".strip() + "."


async def phone_task(ctx: ToolContext, args: dict[str, Any]) -> str:
    goal = _clean(args.get("goal"), 500)
    app = _clean(args.get("app"), 60)
    if not goal:
        raise AppError(422, "validation_error", "What should I do on the phone?")
    if blocked := _needs(ctx, "phone_agent", "doing things inside other apps"):
        return blocked
    ctx.device_actions.append({"type": "phone_task", "target": goal, "app": app or None})
    return ("OrbitAI is now doing this on the phone screen step by step; it asks the user before anything that sends, "
            "posts, pays, buys or deletes. Tell the user you've started and they can watch or tap Stop.")


MESSAGE_APPS = ("whatsapp", "sms", "telegram", "instagram")
PHONE_SETTINGS = ("alarm", "timer", "flashlight", "do_not_disturb")


TOOLS: dict[str, Tool] = {
    t.name: t
    for t in [
        Tool(
            "save_memory", "memory", "low",
            "Save something the user explicitly asked you to remember (resolve relative dates first). "
            "If they didn't ask, it becomes a suggestion they confirm.",
            _obj({"content": {"type": "string", "description": "One standalone sentence about the user."},
                  "kind": {"type": "string", "enum": sorted(memory_policy.KINDS)},
                  "reason": {"type": "string"}}, ["content", "kind"]),
            save_memory, lambda a: f"Remember: {a.get('content', '')}",
        ),
        Tool("search_memories", "memory", "low", "Search the user's saved memories by meaning.",
             _obj({"query": {"type": "string"}}, ["query"]), search_memories, lambda a: f"Search memories: {a.get('query', '')}"),
        Tool("delete_memory", "memory", "irreversible", "Delete one saved memory (needs the user's approval).",
             _obj({"memory_id": {"type": "string"}}, ["memory_id"]), delete_memory, lambda a: "Delete a memory"),
        Tool(
            "create_task", "task", "low",
            f"Create a task or reminder. due_at/remind_at: {TIME_HELP} A task with a due time reminds at that time by default. "
            "For a call to make later, set call_contact to the person's name: the reminder gets a Call button.",
            _obj({"title": {"type": "string"}, "notes": {"type": "string"},
                  "priority": {"type": "string", "enum": list(task_service.PRIORITIES)},
                  "due_at": {"type": "string"}, "remind_at": {"type": "string"},
                  "call_contact": {"type": "string", "description": "Name as in the user's contacts, e.g. 'Priya'."}}, ["title"]),
            create_task, lambda a: f"Create task: {a.get('title', '')}",
        ),
        Tool("list_tasks", "task", "low", f"List tasks. status: todo (default), done, cancelled or all. due_before: {TIME_HELP}",
             _obj({"status": {"type": "string", "enum": ["todo", "done", "cancelled", "all"]}, "due_before": {"type": "string"}}, []),
             list_tasks, lambda a: "Look at tasks"),
        Tool("update_task", "task", "low", f"Change a task (title, notes, priority, status, due_at, remind_at: {TIME_HELP}).",
             _obj({"task_id": {"type": "string"}, "title": {"type": "string"}, "notes": {"type": "string"},
                   "priority": {"type": "string", "enum": list(task_service.PRIORITIES)},
                   "status": {"type": "string", "enum": list(task_service.STATUSES)},
                   "due_at": {"type": "string"}, "remind_at": {"type": "string"}}, ["task_id"]),
             update_task, lambda a: "Update a task"),
        Tool("complete_task", "task", "low", "Mark a task as done.", _obj({"task_id": {"type": "string"}}, ["task_id"]),
             complete_task, lambda a: "Complete a task"),
        Tool("delete_task", "task", "irreversible", "Delete a task permanently (needs the user's approval). Prefer complete_task.",
             _obj({"task_id": {"type": "string"}}, ["task_id"]), delete_task, lambda a: "Delete a task"),
        Tool("search_documents", "research", "low", "Search the user's uploaded documents. Cite sources by file name.",
             _obj({"query": {"type": "string"}}, ["query"]), search_documents, lambda a: f"Search documents: {a.get('query', '')}"),
        Tool(
            "open_app", "device", "low",
            "Open an app. device: this_device (default: the device the user is talking from), phone, or laptop "
            "(the Windows companion opens only apps the user approved).",
            _obj({"app_name": {"type": "string", "description": "As the user said it, e.g. 'YouTube'."},
                  "device": {"type": "string", "enum": ["this_device", "phone", "laptop"]}}, ["app_name"]),
            open_app, lambda a: f"Open {a.get('app_name', '')}" + (" on the laptop" if a.get("device") == "laptop" else ""),
        ),
        Tool(
            "call_contact", "device", "device",
            "Phone someone now, only when the user directly asks to call them. The phone finds the contact and "
            "confirms with a short cancel countdown. To call later, use create_task with call_contact instead.",
            _obj({"contact_name": {"type": "string"}}, ["contact_name"]),
            call_contact, lambda a: f"Call {a.get('contact_name', '')}",
        ),
        Tool(
            "send_message", "device", "device",
            "Send a message the user dictated to one of their contacts, by whatsapp (default), sms, telegram or instagram. "
            "Use the user's exact words for text. The phone reads it back and sends only after the user says yes.",
            _obj({"contact_name": {"type": "string"}, "text": {"type": "string"},
                  "app": {"type": "string", "enum": list(MESSAGE_APPS)}}, ["contact_name", "text"]),
            send_message, lambda a: f"Message {a.get('contact_name', '')} on {a.get('app') or 'whatsapp'}",
        ),
        Tool(
            "play_media", "device", "low",
            "Search and play a video, song, artist or playlist: app youtube (default), youtube_music or spotify.",
            _obj({"query": {"type": "string"}, "app": {"type": "string", "enum": ["youtube", "youtube_music", "spotify"]}}, ["query"]),
            play_media, lambda a: f"Play {a.get('query', '')} on {a.get('app') or 'youtube'}",
        ),
        Tool(
            "navigate", "device", "low", "Start Google Maps directions on the phone.",
            _obj({"destination": {"type": "string"}, "mode": {"type": "string", "enum": ["driving", "walking", "transit", "bicycling"]}}, ["destination"]),
            navigate, lambda a: f"Directions to {a.get('destination', '')}",
        ),
        Tool(
            "phone_setting", "device", "low",
            "Phone controls: alarm (value HH:MM 24h), timer (value in seconds), flashlight (on/off), do_not_disturb (on/off).",
            _obj({"setting": {"type": "string", "enum": list(PHONE_SETTINGS)}, "value": {"type": "string"}}, ["setting", "value"]),
            phone_setting, lambda a: f"Set {a.get('setting', '')} {a.get('value', '')}".strip(),
        ),
        Tool(
            "phone_task", "device", "device",
            "Do something inside any phone app by operating its screen, when no other tool fits "
            "(e.g. 'in Amazon add AA batteries to my cart', 'like Ravi's latest Instagram post'). "
            "goal: the full task in the user's words; app: the app to start in, if known.",
            _obj({"goal": {"type": "string"}, "app": {"type": "string"}}, ["goal"]),
            phone_task, lambda a: f"On the phone: {a.get('goal', '')}",
        ),
    ]
}  # fmt: skip


def specs() -> list[dict[str, Any]]:
    return [t.spec() for t in TOOLS.values()]


async def execute(ctx: ToolContext, name: str, raw_arguments: str) -> str:
    """Run (or hold for approval) one tool call; always audited. Returns text for the model."""
    tool = TOOLS.get(name)
    try:
        args = json.loads(raw_arguments or "{}")
        if not isinstance(args, dict):
            raise ValueError
    except ValueError:
        args = {}
    if tool is None:
        return f"Error: unknown tool {name}."
    ctx.agents_used.add(tool.agent)
    summary = tool.summarize(args)

    def audit(status: str, result: str | None, approval_id: uuid.UUID | None = None) -> None:
        ctx.db.add(
            ToolExecution(
                user_id=ctx.user_id, agent_run_id=ctx.run_id, agent=tool.agent, tool_name=tool.name,
                risk=tool.risk, arguments=args, result_summary=(result or "")[:1000], status=status, approval_id=approval_id,
            )
        )  # fmt: skip
        ctx.actions.append({"tool": tool.name, "agent": tool.agent, "status": status, "summary": summary})

    if tool.risk in ("sensitive", "irreversible"):
        approval = Approval(
            user_id=ctx.user_id, agent_run_id=ctx.run_id, tool_name=tool.name, arguments=args,
            summary=summary + await _describe_target(ctx, tool, args), status="pending", expires_at=utcnow() + APPROVAL_TTL,
        )  # fmt: skip
        ctx.db.add(approval)
        await ctx.db.flush()
        ctx.approvals.append({"id": str(approval.id), "tool": tool.name, "agent": tool.agent, "summary": approval.summary, "risk": tool.risk})
        audit("awaiting_approval", None, approval.id)
        await ctx.db.commit()
        return "Not done yet: this needs the user's approval. Tell them to confirm it in OrbitAI (Agent Activity or the prompt in chat)."

    try:
        result = await tool.handler(ctx, args)
    except AppError as exc:  # validated before any write, so nothing to undo
        audit("failed", exc.message)
        await ctx.db.commit()
        return f"Error: {exc.message}"
    except Exception:
        await ctx.db.rollback()
        audit("failed", "Unexpected error")
        await ctx.db.commit()
        return "Error: something went wrong running this action."
    status = "suggested" if result.startswith("Not saved:") else "success"
    audit(status, result)
    await ctx.db.commit()
    return result


async def _describe_target(ctx: ToolContext, tool: Tool, args: dict[str, Any]) -> str:
    """Make approval prompts concrete: 'Delete a task: Call Priya'."""
    try:
        if tool.name == "delete_task":
            return f": {(await task_service.get_owned(ctx.db, ctx.user_id, _uuid(args, 'task_id'))).title}"
        if tool.name == "delete_memory":
            return f": {(await memory_service.get_owned(ctx.db, ctx.user_id, _uuid(args, 'memory_id'))).content}"
    except AppError:
        pass
    return ""


async def run_approved(db: AsyncSession, embedder: Embedder, user_id: uuid.UUID, approval: Approval, tz: ZoneInfo) -> str:
    """Execute an approved action now, and audit it."""
    tool = TOOLS[approval.tool_name]
    ctx = ToolContext(db=db, embedder=embedder, user_id=user_id, user_message="", tz=tz)
    try:
        result = await tool.handler(ctx, dict(approval.arguments))
        status = "success"
    except AppError as exc:
        result, status = exc.message, "failed"
    db.add(
        ToolExecution(
            user_id=user_id, agent_run_id=approval.agent_run_id, agent=tool.agent, tool_name=tool.name, risk=tool.risk,
            arguments=dict(approval.arguments), result_summary=result[:1000], status=status, approval_id=approval.id,
        )
    )  # fmt: skip
    return result
