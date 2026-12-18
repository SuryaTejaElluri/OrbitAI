"""Row-level security: a second safeguard so one user's rows can never reach another user.

Every query in the app already filters by user_id. On PostgreSQL the database enforces it as well:
- user-data tables get a policy "user_id = the current request's user";
- each transaction of an authenticated request runs `SET LOCAL ROLE orbit_app` (a role without
  BYPASSRLS; Neon's owner role bypasses RLS, so policies alone would be skipped) and sets
  `orbit.user_id`. Without a user set, the policies match nothing (fail closed).

Auth tables (users, refresh_tokens) are not covered: sign-in must look users up before knowing who
they are. Migrations and maintenance scripts run as the owner and are unaffected.
"""

from __future__ import annotations

import uuid

from sqlalchemy import event, text
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm import Session

APP_ROLE = "orbit_app"
USER_SETTING = "orbit.user_id"
INFO_KEY = "orbit_user_id"

# Tables holding one user's data (all have a user_id column).
RLS_TABLES = (
    "conversations", "messages", "memories", "memory_suggestions", "documents", "document_chunks",
    "tasks", "agent_runs", "tool_executions", "approvals", "devices",
)  # fmt: skip


def setup_statements(tables: tuple[str, ...] = RLS_TABLES) -> list[str]:
    """Idempotent DDL that creates the role, grants and policies (PostgreSQL only)."""
    statements = [
        f"""DO $$ BEGIN
              IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '{APP_ROLE}') THEN
                CREATE ROLE {APP_ROLE} NOLOGIN NOBYPASSRLS;
              END IF;
            END $$""",
        f"GRANT {APP_ROLE} TO CURRENT_USER WITH SET TRUE",
        f"GRANT USAGE ON SCHEMA public TO {APP_ROLE}",
        f"GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO {APP_ROLE}",
        f"ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO {APP_ROLE}",
        # STABLE: evaluated once per statement, so indexes on user_id are still used.
        f"""CREATE OR REPLACE FUNCTION orbit_current_user() RETURNS uuid LANGUAGE sql STABLE AS $$
              SELECT CASE WHEN current_setting('{USER_SETTING}', true) ~ '^[0-9a-f-]{{36}}$'
                          THEN current_setting('{USER_SETTING}', true)::uuid END
            $$""",
    ]
    for table in tables:
        statements += [
            f"ALTER TABLE {table} ENABLE ROW LEVEL SECURITY",
            f"DROP POLICY IF EXISTS orbit_owner ON {table}",
            f"CREATE POLICY orbit_owner ON {table} USING (user_id = orbit_current_user()) WITH CHECK (user_id = orbit_current_user())",
        ]
    return statements


async def bind_user(db: AsyncSession, user_id: uuid.UUID) -> None:
    """Scope this session to one user: now and for every later transaction of the request."""
    db.info[INFO_KEY] = str(user_id)
    if db.bind.dialect.name == "postgresql":
        await db.execute(text(f"SET LOCAL ROLE {APP_ROLE}"))
        await db.execute(text(f"SELECT set_config('{USER_SETTING}', :uid, true)"), {"uid": str(user_id)})


@event.listens_for(Session, "after_begin")
def _scope_transaction(session: Session, transaction, connection) -> None:
    user_id = session.info.get(INFO_KEY)
    if user_id and connection.dialect.name == "postgresql":
        connection.execute(text(f"SET LOCAL ROLE {APP_ROLE}"))
        connection.execute(text(f"SELECT set_config('{USER_SETTING}', :uid, true)"), {"uid": user_id})
