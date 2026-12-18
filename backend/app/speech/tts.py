"""Text-to-speech: natural OpenAI voices, streamed as raw PCM so playback starts immediately."""

from __future__ import annotations

import logging
from collections.abc import AsyncIterator
from typing import Any, Protocol

from app.core.config import Settings

logger = logging.getLogger("orbit.speech.tts")

# 24 kHz, 16-bit, mono little-endian PCM: what OpenAI streams with response_format="pcm".
PCM_SAMPLE_RATE = 24_000
VOICES = ("coral", "nova", "sage", "alloy", "ash", "ballad", "echo", "fable", "onyx", "shimmer", "verse")
STYLE = "Speak warmly and naturally, like a calm, friendly personal assistant. Clear, moderate pace."


class TtsError(Exception):
    pass


class TextToSpeech(Protocol):
    name: str

    def stream(self, text: str, voice: str) -> AsyncIterator[bytes]: ...


class OpenAITextToSpeech:
    name = "openai"

    def __init__(self, *, api_key: str, model: str, timeout_seconds: float, client: Any | None = None) -> None:
        from openai import AsyncOpenAI

        self._client = client or AsyncOpenAI(api_key=api_key, timeout=timeout_seconds, max_retries=1)
        self._model = model

    async def stream(self, text: str, voice: str) -> AsyncIterator[bytes]:
        try:
            async with self._client.audio.speech.with_streaming_response.create(
                model=self._model, voice=voice, input=text, instructions=STYLE, response_format="pcm"
            ) as response:
                async for chunk in response.iter_bytes(4096):
                    yield chunk
        except Exception as exc:
            logger.warning("Speech synthesis failed: %s", type(exc).__name__)
            raise TtsError("Speech synthesis failed.") from exc


class FakeTextToSpeech:
    """Tests: a short burst of silence per call."""

    name = "fake"

    def __init__(self) -> None:
        self.calls: list[tuple[str, str]] = []

    async def stream(self, text: str, voice: str) -> AsyncIterator[bytes]:
        self.calls.append((text, voice))
        for _ in range(3):
            yield b"\x00\x00" * 480  # 20 ms of 24 kHz silence


class UnconfiguredTextToSpeech:
    name = "unconfigured"

    async def stream(self, text: str, voice: str) -> AsyncIterator[bytes]:
        raise TtsError("No text-to-speech provider is configured.")
        yield b""  # pragma: no cover  (makes this an async generator)


def build_text_to_speech(settings: Settings) -> TextToSpeech:
    if settings.tts_provider == "fake":
        return FakeTextToSpeech()
    key = settings.openai_api_key.get_secret_value() if settings.openai_api_key else ""
    if not key:
        return UnconfiguredTextToSpeech()
    return OpenAITextToSpeech(api_key=key, model=settings.openai_tts_model, timeout_seconds=settings.llm_timeout_seconds)
