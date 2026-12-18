"""Privacy: export everything OrbitAI stores about you; delete your account."""

from __future__ import annotations

from typing import Any

from fastapi import APIRouter, Request, Response, status
from pydantic import BaseModel, ConfigDict, Field
from sqlalchemy import select

from app.api.deps import CurrentUser, DbSession
from app.api.routes.auth import COOKIE_PATH, REFRESH_COOKIE, _is_web
from app.core.errors import unauthorized
from app.core.security import utcnow, verify_password
from app.models import AgentRun, Approval, Conversation, Device, Document, Memory, MemorySuggestion, Message, Task, ToolExecution

router = APIRouter(tags=["privacy"])


def _row(obj: Any, *, skip: tuple[str, ...] = ()) -> dict[str, Any]:
    out = {}
    for column in obj.__table__.columns:
        if column.name in skip:
            continue
        value = getattr(obj, column.name)
        out[column.name] = value.isoformat() if hasattr(value, "isoformat") else (str(value) if column.name.endswith("id") and value is not None else value)
    return out


@router.get("/privacy/export")
async def export(user: CurrentUser, db: DbSession) -> dict[str, Any]:
    """Everything stored for this account, as JSON. Embeddings and secrets are left out."""

    async def all_of(model, *, skip: tuple[str, ...] = ()):
        rows = (await db.scalars(select(model).where(model.user_id == user.id))).all()
        return [_row(r, skip=skip + ("user_id",)) for r in rows]

    return {
        "exported_at": utcnow().isoformat(),
        "account": _row(user, skip=("password_hash",)),
        "conversations": await all_of(Conversation),
        "messages": await all_of(Message),
        "memories": await all_of(Memory, skip=("embedding",)),
        "memory_suggestions": await all_of(MemorySuggestion),
        "tasks": await all_of(Task),
        "documents": await all_of(Document),
        "devices": await all_of(Device, skip=("push_token",)),
        "agent_runs": await all_of(AgentRun),
        "tool_executions": await all_of(ToolExecution),
        "approvals": await all_of(Approval),
    }


class DeleteAccount(BaseModel):
    model_config = ConfigDict(extra="forbid")

    password: str = Field(min_length=1, max_length=128)
    confirm: bool


@router.post("/account/delete", status_code=status.HTTP_204_NO_CONTENT)
async def delete_account(body: DeleteAccount, request: Request, user: CurrentUser, db: DbSession) -> Response:
    """Permanently delete the account and all its data. Requires the password and confirm=true."""
    if not body.confirm or not verify_password(body.password, user.password_hash):
        raise unauthorized("invalid_credentials", "Password is incorrect.")
    await db.delete(user)  # every user-owned table cascades
    await db.commit()
    response = Response(status_code=status.HTTP_204_NO_CONTENT)
    if _is_web(request):
        response.delete_cookie(REFRESH_COOKIE, path=COOKIE_PATH, httponly=True, samesite="strict")
    return response
