from __future__ import annotations

import uuid

from pydantic import BaseModel

from app.schemas.chat import MessageOut


class TranscriptionOut(BaseModel):
    text: str


class VoiceTurnOut(BaseModel):
    transcript: str
    conversation_id: uuid.UUID
    user_message: MessageOut
    assistant_message: MessageOut
