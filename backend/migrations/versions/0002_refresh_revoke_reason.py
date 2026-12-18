"""Record why a refresh token was revoked (rotated / logout / reuse).

Lets a just-rotated token reused by a parallel browser tab get a "retry" answer, while tokens
revoked by sign-out stay plainly invalid.

Revision ID: 0002_refresh_revoke_reason
Revises: 0001_initial
Create Date: 2026-12-18
"""

from __future__ import annotations

import sqlalchemy as sa
from alembic import op

revision = "0002_refresh_revoke_reason"
down_revision = "0001_initial"
branch_labels = None
depends_on = None


def upgrade() -> None:
    with op.batch_alter_table("refresh_tokens") as batch:
        batch.add_column(sa.Column("revoke_reason", sa.String(16), nullable=True))
    # Existing revoked tokens predate the column: treat them as rotated (the strictest safe choice).
    op.execute("UPDATE refresh_tokens SET revoke_reason = 'rotated' WHERE revoked_at IS NOT NULL")


def downgrade() -> None:
    with op.batch_alter_table("refresh_tokens") as batch:
        batch.drop_column("revoke_reason")
