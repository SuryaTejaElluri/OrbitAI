"""Gemini provider (google-genai SDK). The API key stays on the server."""

from __future__ import annotations

import asyncio
import logging
from collections.abc import Sequence

from google import genai
from google.genai import types

from app.llm.base import ChatTurn, LLMError, LLMResponse

logger = logging.getLogger("orbit.llm.gemini")


class GeminiProvider:
    name = "gemini"

    def __init__(self, *, api_key: str, model: str, timeout_seconds: float) -> None:
        self._client = genai.Client(api_key=api_key)
        self._model = model
        self._timeout = timeout_seconds

    async def generate(self, *, system_prompt: str, turns: Sequence[ChatTurn]) -> LLMResponse:
        contents = [
            types.Content(
                role="user" if turn.role == "user" else "model",
                parts=[types.Part.from_text(text=turn.content)],
            )
            for turn in turns
        ]
        config = types.GenerateContentConfig(system_instruction=system_prompt, temperature=0.7)

        try:
            response = await asyncio.wait_for(
                self._client.aio.models.generate_content(
                    model=self._model, contents=contents, config=config
                ),
                timeout=self._timeout,
            )
        except TimeoutError as exc:
            raise LLMError("Gemini request timed out.") from exc
        except Exception as exc:  # SDK raises several error types; never leak details to clients
            logger.warning("Gemini request failed: %s", type(exc).__name__)
            raise LLMError("Gemini request failed.") from exc

        text = (response.text or "").strip()
        if not text:
            raise LLMError("Gemini returned an empty response.")
        return LLMResponse(text=text, model=self._model)
