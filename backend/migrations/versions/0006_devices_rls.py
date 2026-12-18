"""Phase 5: task actions (call reminders) and PostgreSQL row-level security.

Revision ID: 0006_devices_rls
Revises: 0005_phase34
Create Date: 2026-12-18
"""

from __future__ import annotations

import sqlalchemy as sa
from alembic import op

revision = "0006_devices_rls"
down_revision = "0005_phase34"
branch_labels = None
depends_on = None

# Frozen at this revision: the tables that existed when RLS was introduced.
TABLES = (
    "conversations", "messages", "memories", "memory_suggestions", "documents", "document_chunks",
    "tasks", "agent_runs", "tool_executions", "approvals", "devices",
)  # fmt: skip


def upgrade() -> None:
    # {"type": "call", "contact": "Priya"}: the reminder offers a Call button on the phone.
    op.add_column("tasks", sa.Column("action", sa.JSON(), nullable=True))
    if op.get_bind().dialect.name == "postgresql":
        from app.db.rls import setup_statements

        for statement in setup_statements(TABLES):
            op.execute(statement)


def downgrade() -> None:
    if op.get_bind().dialect.name == "postgresql":
        for table in TABLES:
            op.execute(f"DROP POLICY IF EXISTS orbit_owner ON {table}")
            op.execute(f"ALTER TABLE {table} DISABLE ROW LEVEL SECURITY")
    op.drop_column("tasks", "action")
