"""Live voice check: WAV file -> /voice/turn -> transcript + spoken-style reply, with the real providers.

Uses a temporary SQLite database, so nothing is written to your real database.
Run from the backend folder:  python -m scripts.smoke_voice path/to/speech.wav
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


async def main(wav: Path) -> int:
    with tempfile.TemporaryDirectory() as tmp:
        settings = get_settings().model_copy(update={"database_url": f"sqlite+aiosqlite:///{Path(tmp, 'voice.db').as_posix()}"})
        application = create_app(settings)
        async with application.state.engine.begin() as conn:
            await conn.run_sync(Base.metadata.create_all)
        try:
            transport = httpx.ASGITransport(app=application)
            async with httpx.AsyncClient(transport=transport, base_url="http://smoke/api/v1", timeout=90) as client:
                r = await client.post("/auth/register", json={"email": "voice@example.com", "password": "voice-smoke-123"})
                headers = {"Authorization": f"Bearer {r.json()['access_token']}"}
                start = time.perf_counter()
                r = await client.post("/voice/turn", files={"audio": (wav.name, wav.read_bytes(), "audio/wav")}, headers=headers)
                elapsed = time.perf_counter() - start
                if r.status_code != 200:
                    print(f"FAILED: HTTP {r.status_code} {r.text[:300]}")
                    return 1
                body = r.json()
                print(f"Audio      : {wav.stat().st_size // 1024} KB")
                print(f"Heard      : {body['transcript']}")
                print(f"Reply ({elapsed:.1f}s total): {body['assistant_message']['content']}")
        finally:
            await application.state.engine.dispose()
    return 0


if __name__ == "__main__":
    sys.exit(asyncio.run(main(Path(sys.argv[1]))))
