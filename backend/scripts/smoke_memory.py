"""Live memory check with the real AI: remember -> recall in a new conversation -> semantic search.

Uses a temporary SQLite database, so nothing is written to your real database.
Run from the backend folder:  python -m scripts.smoke_memory
"""

from __future__ import annotations

import asyncio
import sys
import tempfile
import time
from pathlib import Path

import httpx

import app.models  # noqa: F401
from app.core.config import get_settings
from app.db.base import Base
from app.main import create_app


async def main() -> int:
    with tempfile.TemporaryDirectory() as tmp:
        settings = get_settings().model_copy(update={"database_url": f"sqlite+aiosqlite:///{Path(tmp, 'm.db').as_posix()}"})
        application = create_app(settings)
        async with application.state.engine.begin() as conn:
            await conn.run_sync(Base.metadata.create_all)
        try:
            transport = httpx.ASGITransport(app=application)
            async with httpx.AsyncClient(transport=transport, base_url="http://smoke/api/v1", timeout=90) as c:
                r = await c.post("/auth/register", json={"email": "mem@example.com", "password": "memory-smoke-1", "display_name": "Surya"})
                h = {"Authorization": f"Bearer {r.json()['access_token']}"}
                for text, channel in (
                    ("Remember that I need to finish my AI project tomorrow, and that my sister Priya's birthday is on 4 March.", "text"),
                    ("What did I ask you to remember?", "voice"),
                    ("When is Priya's birthday?", "voice"),
                ):
                    start = time.perf_counter()
                    r = await c.post("/chat", json={"message": text, "channel": channel}, headers=h)  # new conversation each time
                    if r.status_code != 200:
                        print(f"FAILED {r.status_code}: {r.text[:300]}")
                        return 1
                    body = r.json()
                    print(f"\nYou: {text}")
                    for m in body["saved_memories"]:
                        print(f"  [saved {m['kind']}] {m['content']}")
                    print(f"OrbitAI ({time.perf_counter() - start:.1f}s): {body['assistant_message']['content']}")
                found = (await c.get("/memories", params={"query": "family birthdays"}, headers=h)).json()
                print("\nSearch 'family birthdays':", [(m["content"], m["score"]) for m in found["items"]])
        finally:
            await application.state.engine.dispose()
    return 0


if __name__ == "__main__":
    sys.exit(asyncio.run(main()))
