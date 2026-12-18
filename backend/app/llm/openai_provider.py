"""OpenAI provider (Responses API). The API key stays on the server."""

from __future__ import annotations

import logging
from collections.abc import Sequence
from typing import Any

from openai import AsyncOpenAI

from app.llm.base import ChatTurn, LLMError, LLMResponse

logger = logging.getLogger("orbit.llm.openai")


class OpenAIProvider:
    name = "openai"

    def __init__(
        self,
        *,
        api_key: str,
        model: str,
        timeout_seconds: float,
        reasoning_effort: str | None = None,
        client: Any | None = None,
    ) -> None:
        self._client = client or AsyncOpenAI(api_key=api_key, timeout=timeout_seconds, max_retries=2)
        self._model = model
        self._reasoning_effort = reasoning_effort

    async def generate(self, *, system_prompt: str, turns: Sequence[ChatTurn]) -> LLMResponse:
        request: dict[str, Any] = {
            "model": self._model,
            "instructions": system_prompt,
            "input": [{"role": turn.role, "content": turn.content} for turn in turns],
            "store": False,  # conversations are kept in our own database, not at OpenAI
        }
        if self._reasoning_effort:
            request["reasoning"] = {"effort": self._reasoning_effort}

        try:
            response = await self._client.responses.create(**request)
        except Exception as exc:  # timeouts, auth, rate limits, network; details stay in logs
            logger.warning("OpenAI request failed: %s", type(exc).__name__)
            raise LLMError("OpenAI request failed.") from exc

        text = (getattr(response, "output_text", "") or "").strip()
        if not text:
            raise LLMError("OpenAI returned an empty response.")
        return LLMResponse(text=text, model=getattr(response, "model", None) or self._model)
