"""End-to-end check with the real AI provider: register -> chat -> follow-up -> history.

Uses the disposable `orbit_test` database on your Postgres server (tables are dropped afterwards),
so no test account is left in your real database.
Run from the backend folder:  python -m scripts.smoke_chat
"""

from __future__ import annotations

import asyncio
import sys
import time

import httpx
from sqlalchemy.engine import make_url

import app.models  # noqa: F401
from app.core.config import get_settings
from app.db.base import Base
from app.llm import ChatTurn, build_llm_provider
from app.main import create_app
from scripts.test_on_postgres import TEST_DB, ensure_test_database


async def main() -> int:
    base = get_settings()
    url = make_url(base.database_url)
    if url.get_backend_name() != "postgresql":
        print("Needs a PostgreSQL ORBIT_DATABASE_URL.")
        return 1
    await ensure_test_database(url)
    settings = base.model_copy(
        update={"database_url": url.set(database=TEST_DB).render_as_string(hide_password=False)}
    )

    # 1. Provider alone, so a configuration problem shows a clear error.
    llm = build_llm_provider(settings)
    print(f"Provider : {llm.name} / model {getattr(settings, settings.llm_provider + '_model', '?')}")
    start = time.perf_counter()
    try:
        reply = await llm.generate(system_prompt="Reply with one short sentence.", turns=[ChatTurn("user", "Say hello.")])
    except Exception as exc:
        cause = exc.__cause__ or exc
        print(f"FAILED   : {type(cause).__name__}: {str(cause)[:300]}")
        return 1
    print(f"Direct   : {(time.perf_counter() - start):.1f}s  model={reply.model}  -> {reply.text}")

    # 2. Whole backend: API -> auth -> chat service -> OpenAI -> Postgres.
    application = create_app(settings, llm=llm)
    engine = application.state.engine
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.drop_all)
        await conn.run_sync(Base.metadata.create_all)
    try:
        transport = httpx.ASGITransport(app=application)
        async with httpx.AsyncClient(transport=transport, base_url="http://smoke/api/v1", timeout=90) as client:
            r = await client.post("/auth/register", json={"email": "smoke@example.com", "password": "smoke-test-password", "display_name": "Smoke Test"})
            r.raise_for_status()
            headers = {"Authorization": f"Bearer {r.json()['access_token']}"}

            cid = None
            for text, channel in (
                ("Remember that I need to finish my AI project tomorrow.", "voice"),
                ("What did I ask you to remember?", "voice"),
                ("Give me a 3-step plan to finish it.", "text"),
            ):
                start = time.perf_counter()
                r = await client.post("/chat", json={"message": text, "conversation_id": cid, "channel": channel}, headers=headers)
                elapsed = time.perf_counter() - start
                if r.status_code != 200:
                    print(f"FAILED   : HTTP {r.status_code} {r.text[:300]}")
                    return 1
                body = r.json()
                cid = body["conversation_id"]
                print(f"\nYou ({channel}) : {text}\nOrbitAI ({elapsed:.1f}s): {body['assistant_message']['content']}")

            detail = (await client.get(f"/conversations/{cid}", headers=headers)).json()
            print(f"\nStored   : conversation '{detail['title']}' with {detail['message_count']} messages")
    finally:
        async with engine.begin() as conn:
            await conn.run_sync(Base.metadata.drop_all)
        await engine.dispose()
    return 0


if __name__ == "__main__":
    sys.exit(asyncio.run(main()))
