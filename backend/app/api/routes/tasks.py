"""Tasks & reminders. Clients schedule reminders locally from remind_at (the phone rings)."""

from __future__ import annotations

import uuid
from datetime import datetime
from typing import Annotated, Literal

from fastapi import APIRouter, Query, Response, status
from pydantic import BaseModel, ConfigDict, Field

from app.api.deps import CurrentUser, DbSession
from app.services import task_service

router = APIRouter(prefix="/tasks", tags=["tasks"])

Priority = Literal["low", "medium", "high", "urgent"]
Status = Literal["todo", "done", "cancelled"]


class TaskOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: uuid.UUID
    title: str
    notes: str | None
    status: str
    priority: str
    due_at: datetime | None
    remind_at: datetime | None
    completed_at: datetime | None
    source: str
    action: dict | None = None
    created_at: datetime
    updated_at: datetime


class TaskAction(BaseModel):
    """What the reminder can do: today, call a contact (looked up on the phone)."""

    model_config = ConfigDict(extra="forbid")

    type: Literal["call"]
    contact: str = Field(min_length=1, max_length=100)


class TaskCreate(BaseModel):
    model_config = ConfigDict(extra="forbid")

    title: str = Field(min_length=1, max_length=300)
    notes: str | None = Field(default=None, max_length=4000)
    priority: Priority = "medium"
    due_at: datetime | None = None
    remind_at: datetime | None = None
    action: TaskAction | None = None


class TaskUpdate(BaseModel):
    model_config = ConfigDict(extra="forbid")

    title: str | None = Field(default=None, min_length=1, max_length=300)
    notes: str | None = Field(default=None, max_length=4000)
    priority: Priority | None = None
    status: Status | None = None
    due_at: datetime | None = None
    remind_at: datetime | None = None
    action: TaskAction | None = None


def _aware(value: datetime | None) -> datetime | None:
    from datetime import UTC

    return value if value is None or value.tzinfo else value.replace(tzinfo=UTC)


@router.get("", response_model=list[TaskOut])
async def list_tasks(
    user: CurrentUser,
    db: DbSession,
    status_filter: Annotated[Literal["todo", "done", "cancelled", "all"], Query(alias="status")] = "todo",
    limit: Annotated[int, Query(ge=1, le=500)] = 200,
) -> list[TaskOut]:
    return [TaskOut.model_validate(t) for t in await task_service.list_tasks(db, user.id, status=status_filter, limit=limit)]


@router.post("", response_model=TaskOut, status_code=status.HTTP_201_CREATED)
async def create_task(body: TaskCreate, user: CurrentUser, db: DbSession) -> TaskOut:
    task = await task_service.create(
        db, user.id, title=body.title, notes=body.notes, priority=body.priority, due_at=_aware(body.due_at), remind_at=_aware(body.remind_at),
        action=body.action.model_dump() if body.action else None,
    )
    return TaskOut.model_validate(task)


@router.patch("/{task_id}", response_model=TaskOut)
async def update_task(task_id: uuid.UUID, body: TaskUpdate, user: CurrentUser, db: DbSession) -> TaskOut:
    changes = body.model_dump(exclude_unset=True)
    for key in ("due_at", "remind_at"):
        if key in changes:
            changes[key] = _aware(changes[key])
    return TaskOut.model_validate(await task_service.update(db, user.id, task_id, **changes))


@router.delete("/{task_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_task(task_id: uuid.UUID, user: CurrentUser, db: DbSession) -> Response:
    await task_service.delete(db, user.id, task_id)  # the user's own tap: no approval needed
    return Response(status_code=status.HTTP_204_NO_CONTENT)
