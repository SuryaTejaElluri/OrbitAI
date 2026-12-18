"""Check the configured database: connection, server version, pgvector, migration state.

Run from the backend folder:  python -m scripts.check_db
Never prints passwords.
"""

from __future__ import annotations

import asyncio
import sys
import time

from sqlalchemy import text
from sqlalchemy.engine import make_url

from app.core.config import get_settings
from app.db.session import create_engine


async def main() -> int:
    settings = get_settings()
    url = make_url(settings.database_url)
    print(f"Database : {url.render_as_string(hide_password=True)}")

    engine = create_engine(settings.database_url)
    try:
        start = time.perf_counter()
        async with engine.connect() as conn:
            await conn.execute(text("SELECT 1"))
            print(f"Connect  : OK ({(time.perf_counter() - start) * 1000:.0f} ms incl. connection setup)")

            start = time.perf_counter()
            await conn.execute(text("SELECT 1"))
            print(f"Round trip: {(time.perf_counter() - start) * 1000:.0f} ms")

            if engine.dialect.name == "postgresql":
                version = await conn.scalar(text("SHOW server_version"))
                print(f"Postgres : {version}")
                available = await conn.scalar(
                    text("SELECT default_version FROM pg_available_extensions WHERE name = 'vector'")
                )
                installed = await conn.scalar(
                    text("SELECT extversion FROM pg_extension WHERE extname = 'vector'")
                )
                print(
                    f"pgvector : available={available or 'NO'}, "
                    f"enabled={'yes (' + installed + ')' if installed else 'not yet (Phase 3 migration enables it)'}"
                )
                # Check this client's own connection (server-side views can't see
                # through a connection pooler such as Neon's).
                raw = await conn.get_raw_connection()
                transport = getattr(raw.driver_connection, "_transport", None)
                encrypted = transport is not None and transport.get_extra_info("ssl_object") is not None
                print(f"Encrypted: {'yes (TLS)' if encrypted else 'NO - add ?sslmode=require'}")
                tables = (
                    await conn.scalars(
                        text("SELECT tablename FROM pg_tables WHERE schemaname = 'public' ORDER BY 1")
                    )
                ).all()
            else:
                tables = (
                    await conn.scalars(text("SELECT name FROM sqlite_master WHERE type='table' ORDER BY 1"))
                ).all()

            print(f"Tables   : {', '.join(tables) if tables else '(none yet — run: alembic upgrade head)'}")
            if "alembic_version" in tables:
                revision = await conn.scalar(text("SELECT version_num FROM alembic_version"))
                print(f"Migration: {revision}")
    except Exception as exc:  # report without leaking the connection string
        print(f"FAILED   : {type(exc).__name__}: {str(exc).splitlines()[0][:200]}")
        return 1
    finally:
        await engine.dispose()
    return 0


if __name__ == "__main__":
    sys.exit(asyncio.run(main()))
