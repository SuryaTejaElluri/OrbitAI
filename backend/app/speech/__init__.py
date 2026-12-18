"""Speech-to-text providers. Add new ones by implementing SpeechToText."""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Protocol

from app.core.config import Settings


class SpeechError(Exception):
    """Transcription failed (network, quota, unsupported audio)."""


class SpeechNotConfiguredError(SpeechError):
    """The provider has no credentials."""


class SpeechToText(Protocol):
    name: str

    async def transcribe(self, audio: bytes, *, filename: str, content_type: str) -> str: ...


@dataclass
class FakeSpeechToText:
    """Tests/offline: returns a fixed transcript (or fails)."""

    text: str = "Remember that I need to finish my AI project tomorrow."
    fail: bool = False
    name: str = "fake"
    calls: list[tuple[int, str, str]] = field(default_factory=list)

    async def transcribe(self, audio: bytes, *, filename: str, content_type: str) -> str:
        self.calls.append((len(audio), filename, content_type))
        if self.fail:
            raise SpeechError("Fake transcription failure.")
        return self.text


class UnconfiguredSpeechToText:
    name = "unconfigured"

    async def transcribe(self, audio: bytes, *, filename: str, content_type: str) -> str:
        raise SpeechNotConfiguredError("No speech-to-text provider is configured.")


def build_speech_to_text(settings: Settings) -> SpeechToText:
    if settings.stt_provider == "fake":
        return FakeSpeechToText()
    key = settings.openai_api_key.get_secret_value() if settings.openai_api_key else ""
    if not key:
        return UnconfiguredSpeechToText()
    from app.speech.openai_stt import OpenAISpeechToText

    return OpenAISpeechToText(api_key=key, model=settings.openai_transcribe_model, timeout_seconds=settings.llm_timeout_seconds)
