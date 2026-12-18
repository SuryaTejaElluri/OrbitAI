"""Voice: audio in, text (and an AI reply) out. Replies are spoken on the device."""

from __future__ import annotations

import uuid
from typing import Annotated

from fastapi import APIRouter, File, Form, Request, UploadFile

from app.api.deps import CurrentUser, DbSession, EmbedderDep, LLMDep, SettingsDep
from app.core.config import Settings
from app.core.errors import AppError
from app.schemas.chat import MAX_MESSAGE_LENGTH
from app.schemas.voice import TranscriptionOut, VoiceTurnOut
from app.services import chat_service
from app.speech import SpeechError, SpeechNotConfiguredError, SpeechToText

router = APIRouter(prefix="/voice", tags=["voice"])

ALLOWED_TYPES = {
    "audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave",
    "audio/mpeg", "audio/mp3", "audio/mp4", "audio/m4a", "audio/x-m4a", "audio/aac",
    "audio/webm", "audio/ogg", "audio/flac",
}  # fmt: skip
EXTENSIONS = {"audio/mpeg": "mp3", "audio/mp3": "mp3", "audio/mp4": "m4a", "audio/m4a": "m4a", "audio/x-m4a": "m4a", "audio/aac": "m4a", "audio/webm": "webm", "audio/ogg": "ogg", "audio/flac": "flac"}


def get_stt(request: Request) -> SpeechToText:
    return request.app.state.stt


async def _read_audio(audio: UploadFile, settings: Settings) -> tuple[bytes, str, str]:
    content_type = (audio.content_type or "").split(";")[0].strip().lower()
    if content_type not in ALLOWED_TYPES:
        raise AppError(415, "unsupported_audio", "Send audio as WAV, M4A, MP3, WebM, OGG or FLAC.")
    data = await audio.read(settings.voice_max_bytes + 1)
    if len(data) > settings.voice_max_bytes:
        raise AppError(413, "audio_too_large", f"Audio must be at most {settings.voice_max_bytes // (1024 * 1024)} MB.")
    if len(data) < 64:
        raise AppError(422, "no_speech", "I didn't catch that. Try again.")
    return data, f"speech.{EXTENSIONS.get(content_type, 'wav')}", content_type


async def _transcribe(stt: SpeechToText, data: bytes, filename: str, content_type: str) -> str:
    try:
        text = await stt.transcribe(data, filename=filename, content_type=content_type)
    except SpeechNotConfiguredError as exc:
        raise AppError(503, "stt_not_configured", "Speech recognition is not configured on the server.") from exc
    except SpeechError as exc:
        raise AppError(502, "stt_unavailable", "Speech recognition is unavailable. Try again.") from exc
    text = " ".join(text.split())
    if not text:
        raise AppError(422, "no_speech", "I didn't catch that. Try again.")
    return text[:MAX_MESSAGE_LENGTH]


@router.post("/transcribe", response_model=TranscriptionOut)
async def transcribe(
    user: CurrentUser,
    request: Request,
    settings: SettingsDep,
    audio: Annotated[UploadFile, File(description="Recorded speech")],
) -> TranscriptionOut:
    data, filename, content_type = await _read_audio(audio, settings)
    return TranscriptionOut(text=await _transcribe(get_stt(request), data, filename, content_type))


@router.post("/turn", response_model=VoiceTurnOut)
async def voice_turn(
    user: CurrentUser,
    request: Request,
    db: DbSession,
    llm: LLMDep,
    settings: SettingsDep,
    embedder: EmbedderDep,
    audio: Annotated[UploadFile, File(description="Recorded speech")],
    conversation_id: Annotated[uuid.UUID | None, Form()] = None,
) -> VoiceTurnOut:
    """One round trip for a spoken request: transcribe, then answer in the short spoken style."""
    data, filename, content_type = await _read_audio(audio, settings)
    transcript = await _transcribe(get_stt(request), data, filename, content_type)
    reply = await chat_service.send_message(
        db, llm, settings, user, message=transcript, conversation_id=conversation_id, channel="voice", embedder=embedder
    )
    return VoiceTurnOut(transcript=transcript, **reply.model_dump())
