"""OpenAI provider (Responses API). The API key stays on the server."""

from __future__ import annotations

import asyncio
import base64
import logging
from collections.abc import Sequence
from typing import Any

from openai import AsyncOpenAI

from app.llm.base import ChatTurn, LLMError, LLMResponse, ToolCall, ToolStep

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

    async def tool_step(self, *, instructions: str, items: list[dict], tools: list[dict]) -> ToolStep:
        """One step of a tool-using agent (Responses API, function tools, nothing stored at OpenAI).

        `items` is the running transcript: messages, then the model's previous output items and our
        function_call_output items. Reasoning items come back encrypted so they can be replayed.
        """
        request: dict[str, Any] = {
            "model": self._model,
            "instructions": instructions,
            "input": items,
            "tools": tools,
            "store": False,
            "include": ["reasoning.encrypted_content"],
        }
        if self._reasoning_effort:
            request["reasoning"] = {"effort": self._reasoning_effort}
        try:
            response = await self._client.responses.create(**request)
        except Exception as exc:
            logger.warning("OpenAI tool step failed: %s", type(exc).__name__)
            raise LLMError("OpenAI request failed.") from exc

        out_items: list[dict] = []
        calls: list[ToolCall] = []
        for item in response.output or []:
            data = item.model_dump(exclude_none=True) if hasattr(item, "model_dump") else dict(item)
            out_items.append(data)
            if data.get("type") == "function_call":
                calls.append(ToolCall(call_id=data["call_id"], name=data["name"], arguments=data.get("arguments") or "{}"))
        text = (getattr(response, "output_text", "") or "").strip()
        return ToolStep(text=text, tool_calls=calls, items=out_items, model=getattr(response, "model", None) or self._model)

    async def read_images(self, images: list[bytes]) -> str:
        """OCR for scanned documents: each page picture (JPEG) -> its text, in page order."""
        limit = asyncio.Semaphore(4)

        async def read(page: bytes) -> str:
            content = [
                {"type": "input_text", "text": "Transcribe all text on this scanned page exactly, in reading order. "
                 "Keep headings and paragraphs; render tables as plain rows. Output only the page's text."},
                {"type": "input_image", "image_url": "data:image/jpeg;base64," + base64.b64encode(page).decode(), "detail": "high"},
            ]
            request: dict[str, Any] = {"model": self._model, "input": [{"role": "user", "content": content}], "store": False}
            if self._reasoning_effort:
                request["reasoning"] = {"effort": "low"}
            async with limit:
                try:
                    response = await self._client.responses.create(**request)
                except Exception as exc:
                    logger.warning("OpenAI OCR failed: %s", type(exc).__name__)
                    raise LLMError("OpenAI request failed.") from exc
            return (getattr(response, "output_text", "") or "").strip()

        pages = await asyncio.gather(*(read(page) for page in images))
        return "\n\n".join(p for p in pages if p)

    async def structured(self, *, instructions: str, input_text: str, name: str, schema: dict) -> dict:
        """One reply that must match a JSON schema (strict structured output)."""
        request: dict[str, Any] = {
            "model": self._model,
            "instructions": instructions,
            "input": [{"role": "user", "content": input_text}],
            "store": False,
            "text": {"format": {"type": "json_schema", "name": name, "schema": schema, "strict": True}},
        }
        if self._reasoning_effort:
            request["reasoning"] = {"effort": "low"}
        try:
            response = await self._client.responses.create(**request)
        except Exception as exc:
            logger.warning("OpenAI structured request failed: %s", type(exc).__name__)
            raise LLMError("OpenAI request failed.") from exc
        import json

        try:
            value = json.loads(getattr(response, "output_text", "") or "{}")
        except ValueError as exc:
            raise LLMError("OpenAI returned malformed JSON.") from exc
        return value if isinstance(value, dict) else {}
