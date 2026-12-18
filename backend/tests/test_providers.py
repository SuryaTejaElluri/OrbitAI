"""LLM providers and database URL handling (no network calls)."""

from __future__ import annotations

from types import SimpleNamespace

import pytest

from app.core.config import Settings, normalize_database_url
from app.llm import ChatTurn, LLMError, build_llm_provider
from app.llm.fake import UnconfiguredProvider
from app.llm.openai_provider import OpenAIProvider


class _FakeResponses:
    def __init__(self, result=None, error: Exception | None = None):
        self.result = result
        self.error = error
        self.requests: list[dict] = []

    async def create(self, **request):
        self.requests.append(request)
        if self.error:
            raise self.error
        return self.result


def _provider(responses: _FakeResponses, effort: str | None = "low") -> OpenAIProvider:
    client = SimpleNamespace(responses=responses)
    return OpenAIProvider(api_key="unused", model="test-model", timeout_seconds=5, reasoning_effort=effort, client=client)


async def test_openai_maps_turns_and_instructions():
    responses = _FakeResponses(SimpleNamespace(output_text="  Hi there  ", model="test-model-2026"))
    reply = await _provider(responses).generate(
        system_prompt="You are OrbitAI.",
        turns=[ChatTurn("user", "one"), ChatTurn("assistant", "two"), ChatTurn("user", "three")],
    )
    assert reply.text == "Hi there"
    assert reply.model == "test-model-2026"

    request = responses.requests[0]
    assert request["instructions"] == "You are OrbitAI."
    assert request["input"] == [
        {"role": "user", "content": "one"},
        {"role": "assistant", "content": "two"},
        {"role": "user", "content": "three"},
    ]
    assert request["store"] is False
    assert request["reasoning"] == {"effort": "low"}


async def test_openai_omits_reasoning_when_not_set():
    responses = _FakeResponses(SimpleNamespace(output_text="ok", model=None))
    reply = await _provider(responses, effort=None).generate(system_prompt="s", turns=[ChatTurn("user", "x")])
    assert "reasoning" not in responses.requests[0]
    assert reply.model == "test-model"


async def test_openai_errors_and_empty_output_become_llm_errors():
    with pytest.raises(LLMError):
        await _provider(_FakeResponses(error=RuntimeError("401 bad key sk-secret"))).generate(
            system_prompt="s", turns=[ChatTurn("user", "x")]
        )
    with pytest.raises(LLMError):
        await _provider(_FakeResponses(SimpleNamespace(output_text="   "))).generate(
            system_prompt="s", turns=[ChatTurn("user", "x")]
        )


def test_factory_openai(monkeypatch):
    monkeypatch.delenv("OPENAI_API_KEY", raising=False)
    missing = build_llm_provider(Settings(_env_file=None, llm_provider="openai"))
    assert isinstance(missing, UnconfiguredProvider)

    configured = build_llm_provider(Settings(_env_file=None, llm_provider="openai", openai_api_key="sk-test"))
    assert isinstance(configured, OpenAIProvider)


def test_openai_is_the_default_provider(monkeypatch):
    monkeypatch.delenv("ORBIT_LLM_PROVIDER", raising=False)
    assert Settings(_env_file=None).llm_provider == "openai"


@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        (
            "postgresql://u:p%40ss@ep-cool-1.eu-central-1.aws.neon.tech/neondb?sslmode=require&channel_binding=require",
            "postgresql+asyncpg://u:p%40ss@ep-cool-1.eu-central-1.aws.neon.tech/neondb?ssl=require",
        ),
        ("postgres://u:p@host:5432/db", "postgresql+asyncpg://u:p@host:5432/db"),
        ("  'postgresql+asyncpg://u:p@host/db?ssl=require'  ", "postgresql+asyncpg://u:p@host/db?ssl=require"),
        ("sqlite+aiosqlite:///./orbit.db", "sqlite+aiosqlite:///./orbit.db"),
    ],
)
def test_normalize_database_url(raw, expected):
    assert normalize_database_url(raw) == expected


def test_settings_normalizes_database_url():
    settings = Settings(_env_file=None, database_url="postgresql://u:p@h/db?sslmode=require")
    assert settings.database_url == "postgresql+asyncpg://u:p@h/db?ssl=require"
