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
from app.models import Conversation, Message, User
from app.schemas.chat import ChatResponse, MessageOut
from app.services.conversation_service import get_owned

logger = logging.getLogger("orbit.chat")

TITLE_LENGTH = 60

BASE_SYSTEM_PROMPT = """You are OrbitAI, a personal AI operating system for {name}.
You are a calm, capable assistant that helps with planning, tasks, knowledge and everyday life.

Honesty rules:
- Long-term memory, tasks, reminders and device control are not active yet. You only know what is in
  this conversation. If asked to remember something for later, say you have noted it in this
  conversation and that long-term memory is coming soon. Never claim to have saved, scheduled or
  done anything outside this conversation.
- Do not invent facts about the user.
"""

VOICE_STYLE = """The user is speaking through earbuds and will hear your reply as speech.
Answer in one to three short, natural sentences. No markdown, lists, emojis or URLs."""

TEXT_STYLE = "Format replies with concise Markdown when it helps readability."


def build_system_prompt(user: User, channel: str) -> str:
    name = user.display_name or "the user"
    style = VOICE_STYLE if channel == "voice" else TEXT_STYLE
    return BASE_SYSTEM_PROMPT.format(name=name) + "\n" + style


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

    # End the read transaction so no database lock is held during the (slow) LLM call.
    await db.commit()

    try:
        reply = await llm.generate(
            system_prompt=build_system_prompt(user, channel),
            turns=[*history, ChatTurn(role="user", content=message)],
        )
    except LLMNotConfiguredError as exc:
        raise AppError(503, "llm_not_configured", "The AI provider is not configured.") from exc
    except LLMError as exc:
        logger.warning("LLM call failed for provider %s", llm.name)
        raise AppError(502, "llm_unavailable", "The AI provider is unavailable. Try again.") from exc

    now = utcnow()
    if conversation is None:
        conversation = Conversation(user_id=user.id, title=make_title(message), created_at=now)
        db.add(conversation)
        await db.flush()

    user_message = Message(
        conversation_id=conversation.id,
        user_id=user.id,
        role="user",
        content=message,
        channel=channel,
        created_at=now,
    )
    assistant_message = Message(
        conversation_id=conversation.id,
        user_id=user.id,
        role="assistant",
        content=reply.text,
        channel=channel,
        model=reply.model,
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
    )
