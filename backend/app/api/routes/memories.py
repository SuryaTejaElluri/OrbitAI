"""Personal memory: the user can see, search, add, edit, pin and delete everything OrbitAI remembers."""

from __future__ import annotations

import uuid
from typing import Annotated

from fastapi import APIRouter, Query, Request, Response, status

from app.api.deps import CurrentUser, DbSession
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
