"""Basic AI conversation (Phase 1). Phase 4 replaces the single LLM call with the agent graph."""

from __future__ import annotations

import logging
import uuid
from datetime import timedelta

from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings
from app.core.errors import AppError, not_found
from app.core.security import utcnow
from app.llm import ChatTurn, LLMError, LLMNotConfiguredError, LLMProvider
from app.embeddings import Embedder
from app.models import AgentRun, Conversation, Memory, Message, User
from app.agents.graph import run_agent
from app.schemas.chat import ActionOut, ApprovalOut, ChatResponse, DeviceActionOut, MessageOut
from app.services.task_service import zone
from app.schemas.memory import MemoryOut
from app.services import memory_policy, memory_service
from app.services.conversation_service import get_owned

logger = logging.getLogger("orbit.chat")

TITLE_LENGTH = 60

BASE_SYSTEM_PROMPT = """You are OrbitAI, a personal AI operating system for {name}.
You are a calm, capable assistant that helps with planning, tasks, knowledge and everyday life.
Today is {today} (UTC).

Honesty rules:
- You have a long-term memory of things the user explicitly asked you to remember. The relevant ones
  are listed below with the date they were saved. Use them naturally when they help. Never claim to
  remember anything that isn't listed or in this conversation.
- Timed reminders, tasks and device control are not available in this mode. If asked to remind the user at a time,
  say it's saved as a memory and that timed reminders are coming soon. Never claim to have scheduled
  anything.
- Do not invent facts about the user.
"""

VOICE_STYLE = """The user is speaking through earbuds and will hear your reply as speech.
Answer in one to three short, natural sentences. No markdown, lists, emojis or URLs."""

TEXT_STYLE = "Format replies with concise Markdown when it helps readability."


def build_system_prompt(
    user: User, channel: str, *, memories: list[Memory] | None = None, saved: list[Memory] | None = None
) -> str:
    name = user.display_name or "the user"
    style = VOICE_STYLE if channel == "voice" else TEXT_STYLE
    parts = [BASE_SYSTEM_PROMPT.format(name=name, today=utcnow().strftime("%A %d %B %Y"))]
    saved_ids = {m.id for m in saved or []}
    remembered = [m for m in memories or [] if m.id not in saved_ids]
    if remembered:
        lines = "\n".join(f"- (saved {m.created_at:%d %b %Y}) {m.content}" for m in remembered)
        parts.append(f"What you remember about the user:\n{lines}")
    else:
        parts.append("You don't have any saved memories about the user yet.")
    if saved:
        lines = "\n".join(f"- {m.content}" for m in saved)
        parts.append(f"You just saved these new memories because the user asked. Confirm briefly what you saved:\n{lines}")
    parts.append(style)
    return "\n\n".join(parts)


def make_title(message: str) -> str:
    title = " ".join(message.split())
    return title if len(title) <= TITLE_LENGTH else title[: TITLE_LENGTH - 1].rstrip() + "…"


async def send_message(
    db: AsyncSession,
    llm: LLMProvider,
    settings: Settings,
    user: User,
    *,
    message: str,
    conversation_id: uuid.UUID | None,
    channel: str,
    embedder: Embedder | None = None,
    tz: str | None = None,
    client: str | None = None,
    capabilities: frozenset[str] = frozenset(),
    hub=None,
) -> ChatResponse:
    conversation: Conversation | None = None
    history: list[ChatTurn] = []

    if conversation_id is not None:
        conversation = await get_owned(db, user.id, conversation_id)
        if settings.history_messages_limit:
            rows = await db.scalars(
                select(Message)
                .where(
                    Message.conversation_id == conversation.id,
                    Message.role.in_(("user", "assistant")),
                )
                .order_by(Message.created_at.desc())
                .limit(settings.history_messages_limit)
            )
            history = [ChatTurn(role=m.role, content=m.content) for m in reversed(rows.all())]

    user_id = user.id
    existing_conversation_id = conversation.id if conversation is not None else None
    saved_out: list[MemoryOut] = []
    actions: list[ActionOut] = []
    approvals: list[ApprovalOut] = []
    device_actions: list[DeviceActionOut] = []
    agent_run_id: uuid.UUID | None = None

    try:
        if embedder is not None and hasattr(llm, "tool_step"):
            # Phase 4: the agent graph (memory, tasks, documents, approvals, audit).
            result = await run_agent(
                db=db,
                llm=llm,
                embedder=embedder,
                user=user,
                message=message,
                history=history,
                style=VOICE_STYLE if channel == "voice" else TEXT_STYLE,
                tz=zone(tz),
                conversation_id=existing_conversation_id,
                client=client,
                capabilities=capabilities,
                hub=hub,
            )
            reply_text, reply_model, agent_run_id = result.text, result.model, result.run_id
            saved_out = [MemoryOut.model_validate(m) for m in result.saved_memories]
            actions = [ActionOut(**a) for a in result.actions]
            approvals = [ApprovalOut(**a) for a in result.approvals]
            device_actions = [DeviceActionOut(**a) for a in result.device_actions]
        else:
            # Providers without tool calling: explicit-memory policy + recall, single reply.
            saved: list[Memory] = []
            recalled: list[Memory] = []
            if embedder is not None:
                if memory_policy.is_save_request(message):
                    for draft in await memory_policy.extract(llm, message, utcnow()):
                        saved.append(await memory_service.create(db, embedder, user_id, draft.content, kind=draft.kind))
                recalled = await memory_service.recall(db, embedder, user_id, message)
            # End the read transaction so no database lock is held during the (slow) LLM call.
            await db.commit()
            reply = await llm.generate(
                system_prompt=build_system_prompt(user, channel, memories=recalled, saved=saved),
                turns=[*history, ChatTurn(role="user", content=message)],
            )
            reply_text, reply_model = reply.text, reply.model
            saved_out = [MemoryOut.model_validate(m) for m in saved]
    except LLMNotConfiguredError as exc:
        raise AppError(503, "llm_not_configured", "The AI provider is not configured.") from exc
    except LLMError as exc:
        logger.warning("LLM call failed for provider %s", llm.name)
        raise AppError(502, "llm_unavailable", "The AI provider is unavailable. Try again.") from exc

    now = utcnow()
    if existing_conversation_id is None:
        conversation = Conversation(user_id=user_id, title=make_title(message), created_at=now)
        db.add(conversation)
        await db.flush()
        if agent_run_id is not None:  # link the audit record to the conversation it started
            run = await db.get(AgentRun, agent_run_id)
            if run is not None:
                run.conversation_id = conversation.id
    else:
        conversation = await db.get(Conversation, existing_conversation_id)
        if conversation is None:
            raise not_found("Conversation")

    user_message = Message(
        conversation_id=conversation.id,
        user_id=user_id,
        role="user",
        content=message,
        channel=channel,
        created_at=now,
    )
    assistant_message = Message(
        conversation_id=conversation.id,
        user_id=user_id,
        role="assistant",
        content=reply_text,
        channel=channel,
        model=reply_model[:64] if reply_model else None,
        created_at=now + timedelta(microseconds=1),  # keeps ordering stable
    )
    db.add_all([user_message, assistant_message])
    conversation.updated_at = assistant_message.created_at
    try:
        await db.commit()
    except IntegrityError as exc:  # conversation deleted while the LLM was answering
        await db.rollback()
        raise not_found("Conversation") from exc

    return ChatResponse(
        conversation_id=conversation.id,
        user_message=MessageOut.model_validate(user_message),
        assistant_message=MessageOut.model_validate(assistant_message),
        saved_memories=saved_out,
        actions=actions,
        pending_approvals=approvals,
        device_actions=device_actions,
        agent_run_id=agent_run_id,
    )
