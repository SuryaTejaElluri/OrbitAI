"""OpenAI speech-to-text. Audio is sent for transcription only; nothing is stored at OpenAI by us."""

from __future__ import annotations

import logging
from typing import Any

from openai import AsyncOpenAI

from app.speech import SpeechError

logger = logging.getLogger("orbit.speech.openai")

# Biases recognition toward the product's vocabulary without changing what was said.
PROMPT = "OrbitAI is a personal assistant. The user speaks short requests about tasks, reminders and plans."


class OpenAISpeechToText:
    name = "openai"

    def __init__(self, *, api_key: str, model: str, timeout_seconds: float, client: Any | None = None) -> None:
        self._client = client or AsyncOpenAI(api_key=api_key, timeout=timeout_seconds, max_retries=1)
        self._model = model

    async def transcribe(self, audio: bytes, *, filename: str, content_type: str) -> str:
        try:
            result = await self._client.audio.transcriptions.create(
                model=self._model,
                file=(filename, audio, content_type),
                prompt=PROMPT,
                response_format="text",
            )
        except Exception as exc:
            logger.warning("OpenAI transcription failed: %s", type(exc).__name__)
            raise SpeechError("Transcription failed.") from exc
        text = result if isinstance(result, str) else getattr(result, "text", "")
        return (text or "").strip()
