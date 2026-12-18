from __future__ import annotations

import os
from collections.abc import AsyncIterator
from pathlib import Path

import httpx
import pytest
from fastapi import FastAPI

from app.core.config import Settings
from app.core.rate_limit import account_limiter, ip_limiter
from app.db.base import Base
from app.llm.fake import FakeProvider
from app.main import create_app
from app.embeddings import HashingEmbedder
from app.speech import FakeSpeechToText

PASSWORD = "correct-horse-battery"


# Set to an empty, disposable PostgreSQL database to run the suite on Postgres.
# Every table in it is dropped and recreated for each test.
POSTGRES_TEST_URL = os.environ.get("ORBIT_TEST_DATABASE_URL")


@pytest.fixture
def settings(tmp_path: Path) -> Settings:
    return Settings(
        _env_file=None,
        env="test",
        database_url=POSTGRES_TEST_URL or f"sqlite+aiosqlite:///{(tmp_path / 'test.db').as_posix()}",
        jwt_secret="test-secret-" + "x" * 40,
        llm_provider="fake",
        tts_provider="fake",
        history_messages_limit=4,
    )


@pytest.fixture
def llm() -> FakeProvider:
    return FakeProvider()


@pytest.fixture(autouse=True)
def _reset_rate_limits():
    account_limiter.reset()
    ip_limiter.reset()
    yield


@pytest.fixture
def stt() -> FakeSpeechToText:
    return FakeSpeechToText()


@pytest.fixture
async def app(settings: Settings, llm: FakeProvider, stt: FakeSpeechToText) -> AsyncIterator[FastAPI]:
    application = create_app(settings, llm=llm, stt=stt, embedder=HashingEmbedder())
    async with application.state.engine.begin() as conn:
        if POSTGRES_TEST_URL:
            await conn.exec_driver_sql("CREATE EXTENSION IF NOT EXISTS vector")
        await conn.run_sync(Base.metadata.drop_all)
        await conn.run_sync(Base.metadata.create_all)
        if POSTGRES_TEST_URL:  # the same row-level security as production (migration 0006)
            from app.db.rls import setup_statements

            for statement in setup_statements():
                await conn.exec_driver_sql(statement)
    yield application
    if POSTGRES_TEST_URL:
        async with application.state.engine.begin() as conn:
            await conn.run_sync(Base.metadata.drop_all)
    await application.state.engine.dispose()


@pytest.fixture
async def client(app: FastAPI) -> AsyncIterator[httpx.AsyncClient]:
    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test/api/v1") as c:
        yield c


async def register(client: httpx.AsyncClient, email: str = "ada@example.com", **extra) -> dict:
    response = await client.post(
        "/auth/register", json={"email": email, "password": PASSWORD, **extra}
    )
    assert response.status_code == 201, response.text
    return response.json()


def bearer(tokens: dict) -> dict[str, str]:
    return {"Authorization": f"Bearer {tokens['access_token']}"}
