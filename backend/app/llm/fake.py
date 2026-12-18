"""Offline provider for tests and local development without an API key."""

from __future__ import annotations

from collections.abc import Sequence
from dataclasses import dataclass, field

from app.llm.base import ChatTurn, LLMError, LLMNotConfiguredError, LLMResponse


@dataclass
class FakeProvider:
    name: str = "fake"
    model: str = "fake-echo"
    fail: bool = False
    calls: list[tuple[str, list[ChatTurn]]] = field(default_factory=list)

    async def generate(self, *, system_prompt: str, turns: Sequence[ChatTurn]) -> LLMResponse:
        self.calls.append((system_prompt, list(turns)))
        if self.fail:
            raise LLMError("Fake provider configured to fail.")
        return LLMResponse(text=f"Echo: {turns[-1].content}", model=self.model)


class UnconfiguredProvider:
    """Used when the selected provider has no credentials; every call fails clearly."""

    def __init__(self, name: str, reason: str) -> None:
        self.name = name
        self._reason = reason

    async def generate(self, *, system_prompt: str, turns: Sequence[ChatTurn]) -> LLMResponse:
        raise LLMNotConfiguredError(self._reason)
