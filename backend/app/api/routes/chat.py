from __future__ import annotations

from fastapi import APIRouter

from app.api.deps import CurrentUser, DbSession, EmbedderDep, LLMDep, SettingsDep
from app.schemas.chat import ChatRequest, ChatResponse
from app.services import chat_service

router = APIRouter(tags=["chat"])


@router.post("/chat", response_model=ChatResponse)
async def chat(
    body: ChatRequest, user: CurrentUser, db: DbSession, llm: LLMDep, settings: SettingsDep, embedder: EmbedderDep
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
    )
