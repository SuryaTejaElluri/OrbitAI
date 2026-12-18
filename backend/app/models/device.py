from __future__ import annotations

import uuid
from datetime import datetime

from sqlalchemy import ForeignKey, String, UniqueConstraint, Uuid
from sqlalchemy.orm import Mapped, mapped_column

from app.core.security import utcnow
from app.db.base import Base, UTCDateTime


class Device(Base):
    """A phone, browser, laptop or watch where the user uses OrbitAI."""

    __tablename__ = "devices"
    __table_args__ = (UniqueConstraint("user_id", "installation_id", name="uq_devices_user_installation"),)

    id: Mapped[uuid.UUID] = mapped_column(Uuid, primary_key=True, default=uuid.uuid4)
    user_id: Mapped[uuid.UUID] = mapped_column(Uuid, ForeignKey("users.id", ondelete="CASCADE"), index=True)
    # Random id the app generates once per installation; lets re-registration update the same row.
    installation_id: Mapped[str] = mapped_column(String(64))
    name: Mapped[str] = mapped_column(String(100))
    platform: Mapped[str] = mapped_column(String(16))  # android | web | windows | wear
    app_version: Mapped[str | None] = mapped_column(String(32))
    # Push token (Firebase Cloud Messaging), wired up with reminders in Phase 4.
    push_token: Mapped[str | None] = mapped_column(String(512))
    last_seen_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
