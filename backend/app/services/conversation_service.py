"""Conversation history. Every query is scoped to the owning user."""

from __future__ import annotations

import uuid

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm import selectinload

from app.core.errors import not_found
from app.models import Conversation, Message
from app.schemas.chat import ConversationDetail, ConversationList, ConversationOut, MessageOut


async def get_owned(
    db: AsyncSession, user_id: uuid.UUID, conversation_id: uuid.UUID, *, with_messages: bool = False
) -> Conversation:
    """Return the user's conversation, or 404 (also for conversations owned by someone else)."""
    query = select(Conversation).where(
        Conversation.id == conversation_id, Conversation.user_id == user_id
    )
    if with_messages:
        query = query.options(selectinload(Conversation.messages))
    conversation = await db.scalar(query)
    if conversation is None:
        raise not_found("Conversation")
    return conversation


def _count_messages():
    return (
        select(func.count(Message.id))
        .where(Message.conversation_id == Conversation.id)
        .correlate(Conversation)
        .scalar_subquery()
    )


async def list_conversations(
    db: AsyncSession, user_id: uuid.UUID, *, limit: int, offset: int
) -> ConversationList:
    total = await db.scalar(
        select(func.count(Conversation.id)).where(Conversation.user_id == user_id)
    )
    rows = await db.execute(
        select(Conversation, _count_messages().label("message_count"))
        .where(Conversation.user_id == user_id)
        .order_by(Conversation.updated_at.desc())
        .limit(limit)
        .offset(offset)
    )
    items = [_to_out(conversation, count) for conversation, count in rows.all()]
    return ConversationList(items=items, total=total or 0)


async def get_detail(
    db: AsyncSession, user_id: uuid.UUID, conversation_id: uuid.UUID
) -> ConversationDetail:
    conversation = await get_owned(db, user_id, conversation_id, with_messages=True)
    return ConversationDetail(
        **_to_out(conversation, len(conversation.messages)).model_dump(),
        messages=[MessageOut.model_validate(m) for m in conversation.messages],
    )


async def rename(
    db: AsyncSession, user_id: uuid.UUID, conversation_id: uuid.UUID, title: str
) -> ConversationOut:
    conversation = await get_owned(db, user_id, conversation_id)
    conversation.title = title
    await db.commit()
    count = await db.scalar(
        select(func.count(Message.id)).where(Message.conversation_id == conversation.id)
    )
    return _to_out(conversation, count or 0)


async def delete(db: AsyncSession, user_id: uuid.UUID, conversation_id: uuid.UUID) -> None:
    conversation = await get_owned(db, user_id, conversation_id)
    await db.delete(conversation)
    await db.commit()


def _to_out(conversation: Conversation, message_count: int) -> ConversationOut:
    return ConversationOut(
        id=conversation.id,
        title=conversation.title,
        created_at=conversation.created_at,
        updated_at=conversation.updated_at,
        message_count=message_count,
    )
