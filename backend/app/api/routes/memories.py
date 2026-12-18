"""Personal memory: the user can see, search, add, edit, pin and delete everything OrbitAI remembers."""

from __future__ import annotations

import uuid
from typing import Annotated

from datetime import datetime

from fastapi import APIRouter, Query, Request, Response, status
from pydantic import BaseModel, ConfigDict
from sqlalchemy import select

from app.api.deps import CurrentUser, DbSession
from app.core.errors import not_found
from app.models import MemorySuggestion
from app.embeddings import Embedder
from app.schemas.memory import Kind, MemoryCreate, MemoryList, MemoryOut, MemoryUpdate
from app.services import memory_service

router = APIRouter(prefix="/memories", tags=["memories"])


def get_embedder(request: Request) -> Embedder:
    return request.app.state.embedder


@router.get("", response_model=MemoryList)
async def list_or_search(
    user: CurrentUser,
    db: DbSession,
    request: Request,
    query: Annotated[str | None, Query(max_length=500)] = None,
    kind: Kind | None = None,
    limit: Annotated[int, Query(ge=1, le=100)] = 50,
    offset: Annotated[int, Query(ge=0)] = 0,
) -> MemoryList:
    if query and query.strip():
        found = await memory_service.search(db, get_embedder(request), user.id, query.strip(), limit=limit)
        items = [MemoryOut.model_validate(s.memory).model_copy(update={"score": round(s.score, 3)}) for s in found]
        if kind:
            items = [m for m in items if m.kind == kind]
        return MemoryList(items=items, total=len(items))
    memories, total = await memory_service.list_memories(db, user.id, kind=kind, limit=limit, offset=offset)
    return MemoryList(items=[MemoryOut.model_validate(m) for m in memories], total=total)


class SuggestionOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: uuid.UUID
    content: str
    kind: str
    reason: str | None
    created_at: datetime


@router.get("/suggestions", response_model=list[SuggestionOut])
async def list_suggestions(user: CurrentUser, db: DbSession) -> list[SuggestionOut]:
    """Things OrbitAI thought worth remembering but didn't save, because you didn't ask."""
    rows = await db.scalars(
        select(MemorySuggestion).where(MemorySuggestion.user_id == user.id, MemorySuggestion.status == "pending").order_by(MemorySuggestion.created_at.desc())
    )
    return [SuggestionOut.model_validate(s) for s in rows.all()]


async def _suggestion(db, user_id: uuid.UUID, suggestion_id: uuid.UUID) -> MemorySuggestion:
    s = await db.scalar(select(MemorySuggestion).where(MemorySuggestion.id == suggestion_id, MemorySuggestion.user_id == user_id))
    if s is None or s.status != "pending":
        raise not_found("Suggestion")
    return s


@router.post("/suggestions/{suggestion_id}/accept", response_model=MemoryOut)
async def accept_suggestion(suggestion_id: uuid.UUID, user: CurrentUser, db: DbSession, request: Request) -> MemoryOut:
    s = await _suggestion(db, user.id, suggestion_id)
    s.status = "accepted"
    memory = await memory_service.create(db, get_embedder(request), user.id, s.content, kind=s.kind, source="manual")
    return MemoryOut.model_validate(memory)


@router.post("/suggestions/{suggestion_id}/reject", status_code=status.HTTP_204_NO_CONTENT)
async def reject_suggestion(suggestion_id: uuid.UUID, user: CurrentUser, db: DbSession) -> Response:
    s = await _suggestion(db, user.id, suggestion_id)
    s.status = "rejected"
    await db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post("", response_model=MemoryOut, status_code=status.HTTP_201_CREATED)
async def create(body: MemoryCreate, user: CurrentUser, db: DbSession, request: Request) -> MemoryOut:
    memory = await memory_service.create(
        db, get_embedder(request), user.id, body.content, kind=body.kind, importance=body.importance, source="manual"
    )
    return MemoryOut.model_validate(memory)


@router.patch("/{memory_id}", response_model=MemoryOut)
async def update(memory_id: uuid.UUID, body: MemoryUpdate, user: CurrentUser, db: DbSession, request: Request) -> MemoryOut:
    memory = await memory_service.update(
        db,
        get_embedder(request),
        user.id,
        memory_id,
        content=body.content,
        kind=body.kind,
        importance=body.importance,
        pinned=body.pinned,
    )
    return MemoryOut.model_validate(memory)


@router.delete("/{memory_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete(memory_id: uuid.UUID, user: CurrentUser, db: DbSession) -> Response:
    await memory_service.delete(db, user.id, memory_id)
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.delete("", status_code=status.HTTP_200_OK)
async def delete_all(user: CurrentUser, db: DbSession, confirm: Annotated[bool, Query()] = False) -> dict[str, int]:
    """Forget everything. Requires ?confirm=true so it can't happen by accident."""
    if not confirm:
        from app.core.errors import AppError

        raise AppError(400, "confirmation_required", "Add ?confirm=true to delete all memories.")
    return {"deleted": await memory_service.delete_all(db, user.id)}
