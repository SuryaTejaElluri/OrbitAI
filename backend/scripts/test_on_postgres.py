"""Run the test suite against a disposable `orbit_test` database on the configured Postgres server.

Run from the backend folder:  python -m scripts.test_on_postgres [extra pytest args]
Your real database is never touched: tests use a separate database on the same server.
"""

from __future__ import annotations

import asyncio
import os
import subprocess
import sys

import asyncpg
from sqlalchemy.engine import make_url

from app.core.config import get_settings

TEST_DB = "orbit_test"


async def ensure_test_database(url) -> None:
    conn = await asyncpg.connect(
        host=url.host, port=url.port or 5432, user=url.username, password=url.password,
        database=url.database, ssl="require",
    )
    try:
        if not await conn.fetchval("SELECT 1 FROM pg_database WHERE datname = $1", TEST_DB):
            await conn.execute(f'CREATE DATABASE "{TEST_DB}"')
            print(f"Created database {TEST_DB}")
    finally:
        await conn.close()


def main() -> int:
    url = make_url(get_settings().database_url)
    if url.get_backend_name() != "postgresql":
        print("ORBIT_DATABASE_URL is not PostgreSQL; nothing to do.")
        return 1
    if url.database == TEST_DB:
        print("ORBIT_DATABASE_URL already points at the test database; refusing.")
        return 1

    asyncio.run(ensure_test_database(url))
    test_url = url.set(database=TEST_DB).render_as_string(hide_password=False)
    print(f"Running tests on {url.set(database=TEST_DB).render_as_string(hide_password=True)}")
    env = {**os.environ, "ORBIT_TEST_DATABASE_URL": test_url}
    return subprocess.call([sys.executable, "-m", "pytest", *sys.argv[1:]], env=env)


if __name__ == "__main__":
    sys.exit(main())
