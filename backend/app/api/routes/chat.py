from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Header

from app.api.deps import ClientDep, CurrentUser, DbSession, EmbedderDep, LLMDep, SettingsDep
from app.schemas.chat import ChatRequest, ChatResponse
from app.services import chat_service

router = APIRouter(tags=["chat"])

# Clients send their IANA time zone (e.g. "Asia/Kolkata") so "tomorrow at 5" means the user's 5 pm.
TimezoneHeader = Annotated[str | None, Header(alias="X-Orbit-Timezone", max_length=64)]


@router.post("/chat", response_model=ChatResponse)
async def chat(
    body: ChatRequest,
    user: CurrentUser,
    db: DbSession,
    llm: LLMDep,
    settings: SettingsDep,
    embedder: EmbedderDep,
    device: ClientDep,
    timezone: TimezoneHeader = None,
) -> ChatResponse:
    return await chat_service.send_message(
        db,
        llm,
        settings,
        user,
        message=body.message,
        conversation_id=body.conversation_id,
        channel=body.channel,
        embedder=embedder,
        tz=timezone,
        client=device.client,
        capabilities=device.capabilities,
        hub=device.hub,
    )
