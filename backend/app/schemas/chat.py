from __future__ import annotations

import uuid
from datetime import datetime
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator

from app.schemas.memory import MemoryOut

MAX_MESSAGE_LENGTH = 8000


class ChatRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    message: str = Field(min_length=1, max_length=MAX_MESSAGE_LENGTH)
    conversation_id: uuid.UUID | None = None
    channel: Literal["text", "voice"] = "text"

    @field_validator("message")
    @classmethod
    def _not_blank(cls, value: str) -> str:
        value = value.strip()
        if not value:
            raise ValueError("Message must not be blank.")
        return value


class MessageOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: uuid.UUID
    role: str
    content: str
    channel: str
    created_at: datetime


class ActionOut(BaseModel):
    """Something an agent did (or proposed) while answering: shown as a chip under the reply."""

    tool: str
    agent: str
    status: str  # success | failed | awaiting_approval | suggested
    summary: str


class ApprovalOut(BaseModel):
    id: uuid.UUID
    tool: str
    agent: str
    summary: str
    risk: str


class DeviceActionOut(BaseModel):
    """Something the asking device should do itself: open an app, or call a contact (looked up locally)."""

    type: Literal["open_app", "call"]
    target: str


class ChatResponse(BaseModel):
    conversation_id: uuid.UUID
    user_message: MessageOut
    assistant_message: MessageOut
    # Memories created by this message (only when the user explicitly asked to remember something).
    saved_memories: list[MemoryOut] = []
    actions: list[ActionOut] = []
    pending_approvals: list[ApprovalOut] = []
    device_actions: list[DeviceActionOut] = []
    agent_run_id: uuid.UUID | None = None


class ConversationOut(BaseModel):
    id: uuid.UUID
    title: str
    created_at: datetime
    updated_at: datetime
    message_count: int


class ConversationDetail(ConversationOut):
    messages: list[MessageOut]


class ConversationList(BaseModel):
    items: list[ConversationOut]
    total: int


class RenameConversationRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    title: str = Field(min_length=1, max_length=200)

    @field_validator("title")
    @classmethod
    def _not_blank(cls, value: str) -> str:
        value = " ".join(value.split())
        if not value:
            raise ValueError("Title must not be blank.")
        return value
