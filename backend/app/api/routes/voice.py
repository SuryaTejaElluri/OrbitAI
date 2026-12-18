"""Voice: audio in, text (and an AI reply) out. Replies are spoken on the device."""

from __future__ import annotations

import uuid
from typing import Annotated

from fastapi import APIRouter, File, Form, Request, UploadFile
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, ConfigDict, Field

from app.speech.tts import PCM_SAMPLE_RATE, VOICES, TextToSpeech, TtsError

from app.api.deps import ClientDep, CurrentUser, DbSession, EmbedderDep, LLMDep, SettingsDep
from app.api.routes.chat import TimezoneHeader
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


class SpeakRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    text: str = Field(min_length=1, max_length=4000)
    voice: str | None = Field(default=None, max_length=16)


@router.post("/speak", response_class=StreamingResponse)
async def speak(body: SpeakRequest, user: CurrentUser, request: Request, settings: SettingsDep) -> StreamingResponse:
    """Natural voice for a reply, streamed as raw PCM (24 kHz, 16-bit, mono) so playback starts at once."""
    text = " ".join(body.text.split())
    if not text:
        raise AppError(422, "validation_error", "Text must not be blank.")
    voice = (body.voice or settings.openai_tts_voice).lower()
    if voice not in VOICES:
        raise AppError(422, "unknown_voice", f"Choose one of: {', '.join(VOICES)}.")
    tts: TextToSpeech = request.app.state.tts
    chunks = tts.stream(text, voice)
    try:
        first = await anext(chunks)  # fail cleanly (JSON error) before the stream starts
    except StopAsyncIteration:
        first = b""
    except TtsError as exc:
        raise AppError(502, "tts_unavailable", "The natural voice is unavailable right now.") from exc

    async def body_stream():
        yield first
        try:
            async for chunk in chunks:
                yield chunk
        except TtsError:
            return  # the client already has audio; it simply ends early

    return StreamingResponse(
        body_stream(),
        media_type="audio/pcm",
        headers={"X-Audio-Sample-Rate": str(PCM_SAMPLE_RATE), "X-Audio-Channels": "1", "Cache-Control": "no-store"},
    )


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
    device: ClientDep,
    audio: Annotated[UploadFile, File(description="Recorded speech")],
    conversation_id: Annotated[uuid.UUID | None, Form()] = None,
    timezone: TimezoneHeader = None,
) -> VoiceTurnOut:
    """One round trip for a spoken request: transcribe, then answer in the short spoken style."""
    data, filename, content_type = await _read_audio(audio, settings)
    transcript = await _transcribe(get_stt(request), data, filename, content_type)
    reply = await chat_service.send_message(
        db, llm, settings, user, message=transcript, conversation_id=conversation_id, channel="voice", embedder=embedder, tz=timezone,
        client=device.client, capabilities=device.capabilities, hub=device.hub,
    )
    return VoiceTurnOut(transcript=transcript, **reply.model_dump())
