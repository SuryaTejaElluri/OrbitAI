"""Health, error format, request ids, configuration and migrations."""

from __future__ import annotations

from pathlib import Path

import httpx
import pytest
from alembic import command
from alembic.autogenerate import compare_metadata
from alembic.config import Config
from alembic.migration import MigrationContext
from sqlalchemy import create_engine

import app.models  # noqa: F401
from app.core.config import Settings
from app.db.base import Base
from app.llm import build_llm_provider
from app.llm.fake import FakeProvider, UnconfiguredProvider

BACKEND = Path(__file__).resolve().parents[1]


async def test_health(client):
    response = await client.get("/health")
    assert response.status_code == 200
    assert response.json()["status"] == "ok"


async def test_request_id_is_returned_and_safe(client):
    echoed = await client.get("/health", headers={"X-Request-ID": "abc-123"})
    assert echoed.headers["X-Request-ID"] == "abc-123"

    unsafe = await client.get("/health", headers={"X-Request-ID": "<script>"})
    assert unsafe.headers["X-Request-ID"] != "<script>"


async def test_unknown_route_uses_error_format(client):
    response = await client.get("/does-not-exist")
    assert response.status_code == 404
    error = response.json()["error"]
    assert error["code"] == "not_found"
    assert error["request_id"] == response.headers["X-Request-ID"]


async def test_unhandled_errors_do_not_leak_details(app):
    @app.get("/api/v1/boom")
    async def boom():
        raise RuntimeError("database password is hunter2")

    transport = httpx.ASGITransport(app=app, raise_app_exceptions=False)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as c:
        response = await c.get("/api/v1/boom")
    assert response.status_code == 500
    assert response.json()["error"]["code"] == "internal_error"
    assert "hunter2" not in response.text


def test_production_requires_strong_jwt_secret():
    with pytest.raises(ValueError):
        Settings(_env_file=None, env="production", jwt_secret=None)
    with pytest.raises(ValueError):
        Settings(_env_file=None, env="production", jwt_secret="too-short")
    ok = Settings(_env_file=None, env="production", jwt_secret="y" * 40)
    assert not ok.jwt_secret_generated


def test_development_generates_temporary_secret():
    settings = Settings(_env_file=None, env="development", jwt_secret=None)
    assert settings.jwt_secret_generated
    assert len(settings.jwt_secret_value()) >= 32


def test_provider_factory(monkeypatch):
    monkeypatch.delenv("GEMINI_API_KEY", raising=False)
    fake = build_llm_provider(Settings(_env_file=None, llm_provider="fake"))
    assert isinstance(fake, FakeProvider)
    missing_key = build_llm_provider(Settings(_env_file=None, llm_provider="gemini"))
    assert isinstance(missing_key, UnconfiguredProvider)


def test_migrations_match_models(tmp_path):
    db_file = (tmp_path / "migrate.db").as_posix()
    config = Config(str(BACKEND / "alembic.ini"))
    config.set_main_option("script_location", str(BACKEND / "migrations"))
    config.set_main_option("sqlalchemy.url", f"sqlite+aiosqlite:///{db_file}")
    config.attributes["configure_logger"] = False

    command.upgrade(config, "head")

    engine = create_engine(f"sqlite:///{db_file}")
    with engine.connect() as connection:
        context = MigrationContext.configure(connection, opts={"compare_type": False})
        diff = compare_metadata(context, Base.metadata)
    engine.dispose()
    assert diff == [], diff

    command.downgrade(config, "base")
