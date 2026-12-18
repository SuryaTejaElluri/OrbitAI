from __future__ import annotations

import uuid

from pydantic import BaseModel

from app.schemas.chat import ActionOut, ApprovalOut, DeviceActionOut, MessageOut
from app.schemas.memory import MemoryOut


class TranscriptionOut(BaseModel):
    text: str


class VoiceTurnOut(BaseModel):
    transcript: str
    conversation_id: uuid.UUID
    user_message: MessageOut
    assistant_message: MessageOut
    saved_memories: list[MemoryOut] = []
    actions: list[ActionOut] = []
    pending_approvals: list[ApprovalOut] = []
    device_actions: list[DeviceActionOut] = []
    agent_run_id: uuid.UUID | None = None
