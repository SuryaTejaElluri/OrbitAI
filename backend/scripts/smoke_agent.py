"""Live agent check with the real AI (tool calling): memory + task, daily plan, approval.

Temporary SQLite database; nothing touches your real data. Run from backend/:  python -m scripts.smoke_agent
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
        settings = get_settings().model_copy(update={"database_url": f"sqlite+aiosqlite:///{Path(tmp, 'a.db').as_posix()}"})
        application = create_app(settings)
        async with application.state.engine.begin() as conn:
            await conn.run_sync(Base.metadata.create_all)
        try:
            async with httpx.AsyncClient(transport=httpx.ASGITransport(app=application), base_url="http://smoke/api/v1", timeout=120) as c:
                r = await c.post("/auth/register", json={"email": "agent@example.com", "password": "agent-smoke-123", "display_name": "Surya"})
                h = {"Authorization": f"Bearer {r.json()['access_token']}", "X-Orbit-Timezone": "Asia/Kolkata"}
                cid = None
                for text in (
                    "Remember that I need to finish my AI project tomorrow, and remind me to call Priya tomorrow at 5 pm.",
                    "Plan my day for tomorrow.",
                    "Actually delete the Priya call task.",
                ):
                    start = time.perf_counter()
                    r = await c.post("/chat", json={"message": text, "conversation_id": cid}, headers=h)
                    if r.status_code != 200:
                        print(f"FAILED {r.status_code}: {r.text[:400]}")
                        return 1
                    b = r.json()
                    cid = b["conversation_id"]
                    print(f"\nYou: {text}")
                    for a in b["actions"]:
                        print(f"  [{a['agent']}] {a['tool']} -> {a['status']}: {a['summary']}")
                    for m in b["saved_memories"]:
                        print(f"  [memory saved] {m['content']}")
                    for ap in b["pending_approvals"]:
                        print(f"  [needs approval] {ap['summary']}")
                    print(f"OrbitAI ({time.perf_counter() - start:.1f}s): {b['assistant_message']['content']}")
                tasks = (await c.get("/tasks", headers=h)).json()
                print("\nTasks:", [(t["title"], t["due_at"], t["remind_at"]) for t in tasks])
                pending = (await c.get("/approvals", headers=h)).json()
                if pending:
                    done = (await c.post(f"/approvals/{pending[0]['id']}/approve", headers=h)).json()
                    print("Approved:", done["result_summary"])
                    print("Tasks after approval:", [t["title"] for t in (await c.get("/tasks", headers=h)).json()])
        finally:
            await application.state.engine.dispose()
    return 0


if __name__ == "__main__":
    sys.exit(asyncio.run(main()))
