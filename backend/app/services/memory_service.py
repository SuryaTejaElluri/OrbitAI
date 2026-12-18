"""Personal memory: storage, semantic search and recall. Every query is scoped to the user."""

from __future__ import annotations

import uuid
from dataclasses import dataclass

from sqlalchemy import Float, func, literal, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.errors import not_found
from app.db.vector import EmbeddingType
from app.embeddings import Embedder, EmbeddingError, cosine
from app.models import Memory

RECENT_FOR_RECALL = 8  # always give the model the latest memories ("what did I ask you to remember?")
RELEVANT_FOR_RECALL = 6
MIN_SCORE = 0.3  # cosine similarity below this is noise


@dataclass
class Scored:
    memory: Memory
    score: float


async def _embed_one(embedder: Embedder, text: str) -> list[float] | None:
    try:
        return (await embedder.embed([text]))[0]
    except EmbeddingError:
        return None  # still saved and listed; semantic search just won't find it until re-embedded


async def create(
    db: AsyncSession,
    embedder: Embedder,
    user_id: uuid.UUID,
    content: str,
    *,
    kind: str = "note",
    importance: int = 3,
    source: str = "explicit",
    source_message_id: uuid.UUID | None = None,
) -> Memory:
    content = " ".join(content.split())
    # A pending suggestion for the same thing is settled by saving it.
    from app.models import MemorySuggestion

    for suggestion in (
        await db.scalars(
            select(MemorySuggestion).where(
                MemorySuggestion.user_id == user_id,
                MemorySuggestion.status == "pending",
                func.lower(MemorySuggestion.content) == content.lower(),
            )
        )
    ).all():
        suggestion.status = "accepted"
    existing = await db.scalar(
        select(Memory).where(Memory.user_id == user_id, func.lower(Memory.content) == content.lower())
    )
    if existing is not None:  # saying the same thing twice doesn't duplicate it
        await db.commit()
        return existing
    memory = Memory(
        user_id=user_id,
        content=content,
        kind=kind,
        importance=importance,
        source=source,
        pinned=False,
        source_message_id=source_message_id,
        embedding=await _embed_one(embedder, content),
    )
    db.add(memory)
    await db.commit()
    return memory


async def get_owned(db: AsyncSession, user_id: uuid.UUID, memory_id: uuid.UUID) -> Memory:
    memory = await db.scalar(select(Memory).where(Memory.id == memory_id, Memory.user_id == user_id))
    if memory is None:
        raise not_found("Memory")
    return memory


async def list_memories(
    db: AsyncSession, user_id: uuid.UUID, *, kind: str | None = None, limit: int = 50, offset: int = 0
) -> tuple[list[Memory], int]:
    query = select(Memory).where(Memory.user_id == user_id)
    count = select(func.count(Memory.id)).where(Memory.user_id == user_id)
    if kind:
        query = query.where(Memory.kind == kind)
        count = count.where(Memory.kind == kind)
    rows = await db.scalars(query.order_by(Memory.pinned.desc(), Memory.created_at.desc()).limit(limit).offset(offset))
    return list(rows.all()), int(await db.scalar(count) or 0)


async def search(
    db: AsyncSession, embedder: Embedder, user_id: uuid.UUID, query: str, *, limit: int = 10, min_score: float = MIN_SCORE
) -> list[Scored]:
    vector = await _embed_one(embedder, query)
    if vector is None:
        return []
    if db.bind.dialect.name == "postgresql":
        distance = Memory.embedding.op("<=>", return_type=Float)(literal(vector, type_=EmbeddingType()))
        rows = await db.execute(
            select(Memory, distance.label("distance"))
            .where(Memory.user_id == user_id, Memory.embedding.is_not(None))
            .order_by(distance)
            .limit(limit)
        )
        scored = [Scored(m, 1.0 - float(d)) for m, d in rows.all()]
    else:  # SQLite (development/tests): compare in Python
        rows = await db.scalars(select(Memory).where(Memory.user_id == user_id, Memory.embedding.is_not(None)).limit(5000))
        scored = sorted((Scored(m, cosine(vector, m.embedding or [])) for m in rows.all()), key=lambda s: s.score, reverse=True)[:limit]
    return [s for s in scored if s.score >= min_score]


async def recall(db: AsyncSession, embedder: Embedder, user_id: uuid.UUID, message: str) -> list[Memory]:
    """Memories to give the model for this message: pinned + relevant + most recent, oldest first."""
    relevant = [s.memory for s in await search(db, embedder, user_id, message, limit=RELEVANT_FOR_RECALL)]
    recent = (
        await db.scalars(
            select(Memory)
            .where(Memory.user_id == user_id)
            .order_by(Memory.pinned.desc(), Memory.created_at.desc())
            .limit(RECENT_FOR_RECALL)
        )
    ).all()
    seen: dict[uuid.UUID, Memory] = {}
    for memory in [*relevant, *recent]:
        seen.setdefault(memory.id, memory)
    return sorted(seen.values(), key=lambda m: m.created_at)


async def update(
    db: AsyncSession,
    embedder: Embedder,
    user_id: uuid.UUID,
    memory_id: uuid.UUID,
    *,
    content: str | None = None,
    kind: str | None = None,
    importance: int | None = None,
    pinned: bool | None = None,
) -> Memory:
    memory = await get_owned(db, user_id, memory_id)
    if content is not None and " ".join(content.split()) != memory.content:
        memory.content = " ".join(content.split())
        memory.embedding = await _embed_one(embedder, memory.content)
    if kind is not None:
        memory.kind = kind
    if importance is not None:
        memory.importance = importance
    if pinned is not None:
        memory.pinned = pinned
    await db.commit()
    return memory


async def delete(db: AsyncSession, user_id: uuid.UUID, memory_id: uuid.UUID) -> None:
    memory = await get_owned(db, user_id, memory_id)
    await db.delete(memory)  # hard delete, embedding included
    await db.commit()


async def delete_all(db: AsyncSession, user_id: uuid.UUID) -> int:
    memories = (await db.scalars(select(Memory).where(Memory.user_id == user_id))).all()
    for memory in memories:
        await db.delete(memory)
    await db.commit()
    return len(memories)
