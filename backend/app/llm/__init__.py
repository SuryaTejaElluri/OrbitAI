"""LLM providers."""

from __future__ import annotations

from app.core.config import Settings
from app.llm.base import ChatTurn, LLMError, LLMNotConfiguredError, LLMProvider, LLMResponse, ToolCall, ToolStep
from app.llm.fake import FakeProvider, UnconfiguredProvider

__all__ = [
    "ChatTurn",
    "LLMError",
    "LLMNotConfiguredError",
    "LLMProvider",
    "LLMResponse",
    "ToolCall",
    "ToolStep",
    "build_llm_provider",
]


def build_llm_provider(settings: Settings) -> LLMProvider:
    if settings.llm_provider == "fake":
        return FakeProvider()

    if settings.llm_provider == "openai":
        openai_key = settings.openai_api_key.get_secret_value() if settings.openai_api_key else ""
        if not openai_key:
            return UnconfiguredProvider("openai", "OPENAI_API_KEY is not set.")

        from app.llm.openai_provider import OpenAIProvider

        return OpenAIProvider(
            api_key=openai_key,
            model=settings.openai_model,
            timeout_seconds=settings.llm_timeout_seconds,
            reasoning_effort=settings.openai_reasoning_effort,
        )

    api_key = settings.gemini_api_key.get_secret_value() if settings.gemini_api_key else ""
    if not api_key:
        return UnconfiguredProvider("gemini", "GEMINI_API_KEY is not set.")

    from app.llm.gemini import GeminiProvider  # imported lazily: heavy SDK

    return GeminiProvider(
        api_key=api_key, model=settings.gemini_model, timeout_seconds=settings.llm_timeout_seconds
    )
