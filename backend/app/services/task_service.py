"""Tasks and reminders. Times are stored in UTC; agents/clients send ISO 8601 (local time is resolved
with the user's time zone)."""

from __future__ import annotations

import uuid
from datetime import UTC, datetime
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.errors import AppError, not_found
from app.core.security import utcnow
from app.models import Task

PRIORITIES = ("low", "medium", "high", "urgent")
STATUSES = ("todo", "done", "cancelled")


def zone(name: str | None) -> ZoneInfo:
    try:
        return ZoneInfo(name or "UTC")
    except (ZoneInfoNotFoundError, ValueError):
        return ZoneInfo("UTC")


def parse_when(value: str | None, tz: ZoneInfo) -> datetime | None:
    """ISO 8601 date or datetime; without an offset it's the user's local time. Date-only = 09:00 local."""
    if value is None or not str(value).strip():
        return None
    text = str(value).strip().replace("Z", "+00:00")
    try:
        parsed = datetime.fromisoformat(text)
    except ValueError as exc:
        raise AppError(422, "invalid_time", f"Couldn't understand the time '{value}'. Use ISO 8601.") from exc
    if len(text) == 10:  # YYYY-MM-DD
        parsed = parsed.replace(hour=9)
    if parsed.tzinfo is None:
        parsed = parsed.replace(tzinfo=tz)
    return parsed.astimezone(UTC)


async def get_owned(db: AsyncSession, user_id: uuid.UUID, task_id: uuid.UUID) -> Task:
    task = await db.scalar(select(Task).where(Task.id == task_id, Task.user_id == user_id))
    if task is None:
        raise not_found("Task")
    return task


async def create(
    db: AsyncSession,
    user_id: uuid.UUID,
    *,
    title: str,
    notes: str | None = None,
    priority: str = "medium",
    due_at: datetime | None = None,
    remind_at: datetime | None = None,
    source: str = "manual",
    action: dict | None = None,
) -> Task:
    title = " ".join(title.split())[:300]
    if not title:
        raise AppError(422, "validation_error", "A task needs a title.")
    if priority not in PRIORITIES:
        priority = "medium"
    task = Task(
        user_id=user_id, title=title, notes=notes, priority=priority, due_at=due_at, remind_at=remind_at, source=source,
        status="todo", action=clean_action(action),
    )  # fmt: skip
    db.add(task)
    await db.commit()
    return task


async def list_tasks(db: AsyncSession, user_id: uuid.UUID, *, status: str | None = "todo", due_before: datetime | None = None, limit: int = 100) -> list[Task]:
    query = select(Task).where(Task.user_id == user_id)
    if status and status != "all":
        query = query.where(Task.status == status)
    if due_before is not None:
        query = query.where(Task.due_at.is_not(None), Task.due_at <= due_before)
    query = query.order_by(Task.status, Task.due_at.is_(None), Task.due_at, Task.created_at.desc()).limit(limit)
    return list((await db.scalars(query)).all())


async def update(db: AsyncSession, user_id: uuid.UUID, task_id: uuid.UUID, **changes) -> Task:
    task = await get_owned(db, user_id, task_id)
    # Validate everything first: a bad field must never leave a half-updated task in the session.
    clean: dict = {}
    for key, value in changes.items():
        if key == "title" and value is not None:
            value = " ".join(str(value).split())[:300]
            if not value:
                raise AppError(422, "validation_error", "A task needs a title.")
        if key == "priority" and value is not None and value not in PRIORITIES:
            raise AppError(422, "validation_error", f"Priority must be one of {', '.join(PRIORITIES)}.")
        if key == "status" and value is not None and value not in STATUSES:
            raise AppError(422, "validation_error", f"Status must be one of {', '.join(STATUSES)}.")
        if key == "action":
            value = clean_action(value)
        if value is not None or key in ("due_at", "remind_at", "notes", "action"):
            clean[key] = value
    for key, value in clean.items():
        setattr(task, key, value)
    if "status" in clean:
        task.completed_at = utcnow() if clean["status"] == "done" else None
    await db.commit()
    return task


async def delete(db: AsyncSession, user_id: uuid.UUID, task_id: uuid.UUID) -> Task:
    task = await get_owned(db, user_id, task_id)
    await db.delete(task)
    await db.commit()
    return task


def clean_action(action: dict | None) -> dict | None:
    """Only known, well-formed actions are kept. Today: {"type": "call", "contact": "<name>"}."""
    if not action:
        return None
    if action.get("type") == "call":
        contact = " ".join(str(action.get("contact") or "").split())[:100]
        if contact:
            return {"type": "call", "contact": contact}
    raise AppError(422, "validation_error", 'A task action must be {"type": "call", "contact": "<name>"}.')


def describe(task: Task, tz: ZoneInfo) -> str:
    def fmt(dt: datetime | None) -> str:
        return dt.astimezone(tz).strftime("%a %d %b %Y %H:%M") if dt else "none"

    call = f" call={task.action['contact']}" if task.action and task.action.get("type") == "call" else ""
    return (
        f"[task {task.id}] {task.title} | status={task.status} priority={task.priority} "
        f"due={fmt(task.due_at)} remind={fmt(task.remind_at)}{call}"
    )
