"""Provider-neutral LLM interface. Add new providers by implementing LLMProvider."""

from __future__ import annotations

from collections.abc import Sequence
from dataclasses import dataclass
from typing import Literal, Protocol


@dataclass(frozen=True)
class ChatTurn:
    role: Literal["user", "assistant"]
    content: str


@dataclass(frozen=True)
class LLMResponse:
    text: str
    model: str


class LLMError(Exception):
    """The provider failed (network, quota, timeout, blocked or empty output)."""


class LLMNotConfiguredError(LLMError):
    """The provider is missing configuration such as an API key."""


@dataclass(frozen=True)
class ToolCall:
    call_id: str
    name: str
    arguments: str  # JSON text as produced by the model


@dataclass
class ToolStep:
    """One model step in an agent loop: final text, or tool calls to run (then call again)."""

    text: str
    tool_calls: list[ToolCall]
    items: list[dict]  # provider items to append to the transcript (reasoning, function calls)
    model: str


class LLMProvider(Protocol):
    name: str

    async def generate(self, *, system_prompt: str, turns: Sequence[ChatTurn]) -> LLMResponse:
        """Return the assistant's reply to the conversation in `turns` (last turn is the user's)."""
        ...
