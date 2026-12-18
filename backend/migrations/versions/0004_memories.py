"""Personal memory: memories table with a 768-dim embedding (pgvector on PostgreSQL).

Revision ID: 0004_memories
Revises: 0003_devices
Create Date: 2026-12-18
"""

from __future__ import annotations

import sqlalchemy as sa
from alembic import op

revision = "0004_memories"
down_revision = "0003_devices"
branch_labels = None
depends_on = None

TZ = sa.DateTime(timezone=True)
DIM = 768


def upgrade() -> None:
    bind = op.get_bind()
    postgres = bind.dialect.name == "postgresql"
    if postgres:
        op.execute("CREATE EXTENSION IF NOT EXISTS vector")
        from pgvector.sqlalchemy import Vector

        embedding_type: sa.types.TypeEngine = Vector(DIM)
    else:
        embedding_type = sa.JSON()

    op.create_table(
        "memories",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("user_id", sa.Uuid(), nullable=False),
        sa.Column("content", sa.Text(), nullable=False),
        sa.Column("kind", sa.String(16), nullable=False),
        sa.Column("importance", sa.SmallInteger(), nullable=False),
        sa.Column("source", sa.String(16), nullable=False),
        sa.Column("pinned", sa.Boolean(), nullable=False),
        sa.Column("embedding", embedding_type, nullable=True),
        sa.Column("source_message_id", sa.Uuid(), nullable=True),
        sa.Column("created_at", TZ, nullable=False),
        sa.Column("updated_at", TZ, nullable=False),
        sa.ForeignKeyConstraint(["user_id"], ["users.id"], name="fk_memories_user_id_users", ondelete="CASCADE"),
        sa.PrimaryKeyConstraint("id", name="pk_memories"),
    )
    op.create_index("ix_memories_user_created", "memories", ["user_id", "created_at"])
    if postgres:
        # Approximate nearest-neighbour search by cosine distance.
        op.execute("CREATE INDEX ix_memories_embedding_hnsw ON memories USING hnsw (embedding vector_cosine_ops)")


def downgrade() -> None:
    op.drop_table("memories")
