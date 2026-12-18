"""Agent Activity (runs + audit log) and Approvals for sensitive actions."""

from __future__ import annotations

import uuid
from datetime import datetime
from typing import Annotated, Literal

from fastapi import APIRouter, Query
from pydantic import BaseModel, ConfigDict
from sqlalchemy import select

from app.agents.tools import run_approved
from app.api.deps import CurrentUser, DbSession, EmbedderDep
from app.api.routes.chat import TimezoneHeader
from app.core.errors import AppError, not_found
from app.core.security import utcnow
from app.models import AgentRun, Approval, ToolExecution
from app.services.task_service import zone

router = APIRouter(tags=["agents"])


class ToolExecutionOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: uuid.UUID
    agent: str
    tool_name: str
    risk: str
    status: str
    result_summary: str | None
    created_at: datetime


class AgentRunOut(BaseModel):
    id: uuid.UUID
    request: str
    agents: list[str]
    status: str
    steps: int
    started_at: datetime
    finished_at: datetime | None
    tools: list[ToolExecutionOut]


class ApprovalItem(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: uuid.UUID
    tool_name: str
    summary: str
    status: str
    result_summary: str | None
    created_at: datetime
    expires_at: datetime
    decided_at: datetime | None


@router.get("/agent-runs", response_model=list[AgentRunOut])
async def list_runs(user: CurrentUser, db: DbSession, limit: Annotated[int, Query(ge=1, le=100)] = 30) -> list[AgentRunOut]:
    runs = (await db.scalars(select(AgentRun).where(AgentRun.user_id == user.id).order_by(AgentRun.started_at.desc()).limit(limit))).all()
    ids = [r.id for r in runs]
    executions = (
        await db.scalars(select(ToolExecution).where(ToolExecution.user_id == user.id, ToolExecution.agent_run_id.in_(ids)).order_by(ToolExecution.created_at))
    ).all() if ids else []  # fmt: skip
    by_run: dict[uuid.UUID, list[ToolExecutionOut]] = {}
    for e in executions:
        by_run.setdefault(e.agent_run_id, []).append(ToolExecutionOut.model_validate(e))
    return [
        AgentRunOut(id=r.id, request=r.request, agents=list(r.agents or []), status=r.status, steps=r.steps, started_at=r.started_at,
                    finished_at=r.finished_at, tools=by_run.get(r.id, []))  # fmt: skip
        for r in runs
    ]


@router.get("/approvals", response_model=list[ApprovalItem])
async def list_approvals(
    user: CurrentUser, db: DbSession, status: Literal["pending", "approved", "rejected", "expired", "all"] = "pending"
) -> list[ApprovalItem]:
    now = utcnow()
    for a in (await db.scalars(select(Approval).where(Approval.user_id == user.id, Approval.status == "pending", Approval.expires_at < now))).all():
        a.status = "expired"
    await db.commit()
    query = select(Approval).where(Approval.user_id == user.id)
    if status != "all":
        query = query.where(Approval.status == status)
    return [ApprovalItem.model_validate(a) for a in (await db.scalars(query.order_by(Approval.created_at.desc()).limit(100))).all()]


async def _pending(db, user_id: uuid.UUID, approval_id: uuid.UUID) -> Approval:
    approval = await db.scalar(select(Approval).where(Approval.id == approval_id, Approval.user_id == user_id))
    if approval is None:
        raise not_found("Approval")
    if approval.status != "pending":
        raise AppError(409, "already_decided", f"This request was already {approval.status}.")
    if approval.expires_at < utcnow():
        approval.status = "expired"
        await db.commit()
        raise AppError(409, "expired", "This request expired. Ask OrbitAI again.")
    return approval


@router.post("/approvals/{approval_id}/approve", response_model=ApprovalItem)
async def approve(approval_id: uuid.UUID, user: CurrentUser, db: DbSession, embedder: EmbedderDep, timezone: TimezoneHeader = None) -> ApprovalItem:
    approval = await _pending(db, user.id, approval_id)
    approval.status = "approved"
    approval.decided_at = utcnow()
    approval.result_summary = await run_approved(db, embedder, user.id, approval, zone(timezone))
    await db.commit()
    return ApprovalItem.model_validate(approval)


@router.post("/approvals/{approval_id}/reject", response_model=ApprovalItem)
async def reject(approval_id: uuid.UUID, user: CurrentUser, db: DbSession) -> ApprovalItem:
    approval = await _pending(db, user.id, approval_id)
    approval.status = "rejected"
    approval.decided_at = utcnow()
    db.add(
        ToolExecution(
            user_id=user.id, agent_run_id=approval.agent_run_id, agent="workflow", tool_name=approval.tool_name, risk="irreversible",
            arguments=dict(approval.arguments), result_summary="Rejected by the user", status="rejected", approval_id=approval.id,
        )
    )  # fmt: skip
    await db.commit()
    return ApprovalItem.model_validate(approval)
