"""Phone agent steps: the phone sends the screen, gets one action back. Every step is audited."""

from __future__ import annotations

import uuid

from fastapi import APIRouter
from pydantic import BaseModel, ConfigDict, Field
from sqlalchemy import select

from app.agents import phone_agent
from app.api.deps import CurrentUser, DbSession, LLMDep
from app.core.errors import AppError, not_found
from app.core.security import utcnow
from app.llm import LLMError
from app.models import AgentRun, ToolExecution

router = APIRouter(prefix="/phone-agent", tags=["phone agent"])


class ElementIn(BaseModel):
    model_config = ConfigDict(extra="forbid")

    id: int = Field(ge=0, le=10_000)
    role: str = Field(max_length=40)
    label: str = Field(default="", max_length=300)
    flags: list[str] = Field(default_factory=list, max_length=8)


class StepIn(BaseModel):
    model_config = ConfigDict(extra="forbid")

    goal: str = Field(min_length=1, max_length=500)
    run_id: uuid.UUID | None = None
    package: str = Field(default="", max_length=200)
    screen: list[ElementIn] = Field(default_factory=list, max_length=300)
    history: list[str] = Field(default_factory=list, max_length=40)
    approved: str | None = Field(default=None, max_length=300)  # the confirm question the user said yes to
    outcome: str | None = Field(default=None, pattern="^(done|failed|stopped)$")  # final report, no next action


class StepOut(BaseModel):
    run_id: uuid.UUID
    action: str
    element: int | None = None
    text: str | None = None
    direction: str | None = None
    message: str = ""


@router.post("/step", response_model=StepOut)
async def step(body: StepIn, user: CurrentUser, db: DbSession, llm: LLMDep) -> StepOut:
    user_id, name = user.id, user.display_name or "the user"
    if body.run_id is None:
        run = AgentRun(user_id=user_id, request=f"On the phone: {body.goal}"[:2000], agents=["device"], status="running", steps=0)
        db.add(run)
        await db.flush()
    else:
        run = await db.scalar(select(AgentRun).where(AgentRun.id == body.run_id, AgentRun.user_id == user_id))
        if run is None:
            raise not_found("Run")
    run_id = run.id

    if body.outcome:  # the phone reports how it ended (done, failed, or the user tapped Stop)
        run.status = "completed" if body.outcome == "done" else body.outcome
        run.finished_at = utcnow()
        await db.commit()
        return StepOut(run_id=run_id, action="done" if body.outcome == "done" else "fail")
    if run.steps >= phone_agent.MAX_STEPS:
        result = {"action": "fail", "element": None, "text": None, "direction": None, "message": "That took too many steps, so I stopped. Try a simpler request."}
    else:
        await db.commit()  # don't hold a transaction open during the model call
        elements = [phone_agent.Element(e.id, e.role, " ".join(e.label.split())[:300], e.flags) for e in body.screen]
        try:
            result = await phone_agent.next_action(
                llm, user_name=name, goal=body.goal, package=body.package, elements=elements, history=body.history, approved=body.approved
            )
        except LLMError as exc:
            raise AppError(502, "llm_unavailable", "The AI provider is unavailable. Try again.") from exc
        run = await db.get(AgentRun, run_id)

    run.steps = (run.steps or 0) + 1
    target = next((e.label for e in body.screen if e.id == result.get("element")), None)
    db.add(
        ToolExecution(
            user_id=user_id, agent_run_id=run_id, agent="device", tool_name=f"phone_{result['action']}",
            risk="device" if result["action"] == "confirm" else "low",
            arguments={"app": body.package, "element": target, "text": result.get("text")},
            result_summary=result.get("message", "")[:1000],
            status="awaiting_approval" if result["action"] == "confirm" else "failed" if result["action"] == "fail" else "success",
        )
    )  # fmt: skip
    if result["action"] in ("done", "fail"):
        run.status = "completed" if result["action"] == "done" else "failed"
        run.finished_at = utcnow()
    await db.commit()
    return StepOut(run_id=run_id, **result)
