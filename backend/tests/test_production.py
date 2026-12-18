"""Production behaviour: sign-in rate limits, security headers, serving the web dashboard."""

from __future__ import annotations

from pathlib import Path

import httpx
import pytest

from app.core.config import Settings
from app.core.rate_limit import SlidingWindowLimiter
from app.db.base import Base
from app.llm.fake import FakeProvider
from app.main import create_app
from tests.conftest import PASSWORD, register


async def test_login_is_rate_limited_per_account(client):
    await register(client)
    for _ in range(6):  # register counted once; 7 failures more reach the limit of 8
        await client.post("/auth/login", json={"email": "ada@example.com", "password": "wrong-password"})
    blocked = None
    for _ in range(3):
        blocked = await client.post("/auth/login", json={"email": "ada@example.com", "password": PASSWORD})
    assert blocked.status_code == 429
    assert blocked.json()["error"]["code"] == "rate_limited"
    assert int(blocked.headers["Retry-After"]) > 0

    # Other accounts aren't affected.
    other = await client.post("/auth/register", json={"email": "bob@example.com", "password": PASSWORD})
    assert other.status_code == 201


def test_sliding_window_expires():
    limiter = SlidingWindowLimiter(limit=2, window_seconds=60)
    assert limiter.hit("k", now=0) is None
    assert limiter.hit("k", now=1) is None
    assert limiter.hit("k", now=2) == pytest.approx(58)
    assert limiter.hit("k", now=61) is None  # first hit expired


async def test_security_headers_on_every_response(client):
    response = await client.get("/health")
    assert response.headers["X-Content-Type-Options"] == "nosniff"
    assert response.headers["X-Frame-Options"] == "DENY"
    assert "Content-Security-Policy" not in response.headers  # development: /docs needs its CDN


@pytest.fixture
def dist(tmp_path: Path) -> Path:
    (tmp_path / "assets").mkdir()
    (tmp_path / "index.html").write_text("<!doctype html><title>OrbitAI</title>")
    (tmp_path / "assets" / "index-abc.js").write_text("console.log('orbit')")
    (tmp_path / "favicon.svg").write_text("<svg/>")
    return tmp_path


async def test_production_serves_dashboard_with_strict_headers(tmp_path, dist):
    settings = Settings(
        _env_file=None,
        env="production",
        jwt_secret="p" * 40,
        database_url=f"sqlite+aiosqlite:///{(tmp_path / 'p.db').as_posix()}",
        llm_provider="fake",
        stt_provider="fake",
        web_dist_dir=str(dist),
    )
    app = create_app(settings, llm=FakeProvider())
    async with app.state.engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as c:
        home = await c.get("/")
        assert home.status_code == 200 and "OrbitAI" in home.text
        assert "frame-ancestors 'none'" in home.headers["Content-Security-Policy"]
        assert "max-age" in home.headers["Strict-Transport-Security"]

        deep_link = await c.get("/assistant/some-conversation")  # client-side route
        assert deep_link.status_code == 200 and "OrbitAI" in deep_link.text

        asset = await c.get("/assets/index-abc.js")
        assert asset.status_code == 200 and "orbit" in asset.text
        assert (await c.get("/favicon.svg")).status_code == 200

        assert (await c.get("/api/v1/health")).json()["status"] == "ok"
        missing_api = await c.get("/api/v1/nope")
        assert missing_api.status_code == 404 and missing_api.json()["error"]["code"] == "not_found"

        traversal = await c.get("/..%2F..%2Fp.db")
        assert "OrbitAI" in traversal.text  # never a file outside dist

        assert (await c.get("/docs")).status_code == 200  # SPA fallback; API docs are off in production
        assert "swagger" not in (await c.get("/docs")).text.lower()
    await app.state.engine.dispose()
