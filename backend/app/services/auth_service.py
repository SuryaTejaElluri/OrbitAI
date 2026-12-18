"""Registration, login and refresh-token rotation."""

from __future__ import annotations

import uuid
from datetime import timedelta

from sqlalchemy import select, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings
from app.core.errors import AppError, unauthorized
from app.core.security import (
    burn_password_check,
    create_access_token,
    hash_password,
    hash_refresh_token,
    new_refresh_token,
    password_needs_rehash,
    utcnow,
    verify_password,
)
from app.models import RefreshToken, User
from app.schemas.auth import TokenPair


def normalize_email(email: str) -> str:
    return email.strip().lower()


async def _issue_tokens(
    db: AsyncSession, user_id: uuid.UUID, settings: Settings, device_name: str | None
) -> TokenPair:
    access_token, expires_in = create_access_token(user_id, settings)
    raw_refresh = new_refresh_token()
    db.add(
        RefreshToken(
            user_id=user_id,
            token_hash=hash_refresh_token(raw_refresh),
            device_name=device_name,
            expires_at=utcnow() + timedelta(days=settings.refresh_token_days),
        )
    )
    return TokenPair(access_token=access_token, refresh_token=raw_refresh, expires_in=expires_in)


async def register(
    db: AsyncSession,
    settings: Settings,
    *,
    email: str,
    password: str,
    display_name: str | None,
    device_name: str | None,
) -> TokenPair:
    email = normalize_email(email)
    taken = AppError(409, "email_taken", "An account with this email already exists.")

    if await db.scalar(select(User.id).where(User.email == email)):
        raise taken

    user = User(email=email, password_hash=hash_password(password), display_name=display_name)
    db.add(user)
    try:
        await db.flush()
    except IntegrityError as exc:  # concurrent registration with the same email
        await db.rollback()
        raise taken from exc

    tokens = await _issue_tokens(db, user.id, settings, device_name)
    await db.commit()
    return tokens


async def login(
    db: AsyncSession, settings: Settings, *, email: str, password: str, device_name: str | None
) -> TokenPair:
    invalid = unauthorized("invalid_credentials", "Email or password is incorrect.")
    user = await db.scalar(select(User).where(User.email == normalize_email(email)))

    if user is None:
        burn_password_check(password)
        raise invalid
    if not verify_password(password, user.password_hash) or not user.is_active:
        raise invalid

    if password_needs_rehash(user.password_hash):
        user.password_hash = hash_password(password)

    tokens = await _issue_tokens(db, user.id, settings, device_name)
    await db.commit()
    return tokens


async def refresh(db: AsyncSession, settings: Settings, *, refresh_token: str) -> TokenPair:
    invalid = unauthorized("invalid_token", "Refresh token is invalid or expired.")
    record = await db.scalar(
        select(RefreshToken).where(RefreshToken.token_hash == hash_refresh_token(refresh_token))
    )
    if record is None:
        raise invalid

    now = utcnow()
    if record.revoked_at is not None:
        if record.revoke_reason != "rotated":
            raise invalid  # signed out, or already revoked by theft detection
        # Two tabs/requests refreshing at the same moment send the same token; the loser of that race
        # arrives just after rotation. Inside the grace window, ask the client to retry (it will then
        # carry the new token) instead of treating it as theft.
        grace = timedelta(seconds=settings.refresh_reuse_grace_seconds)
        if now - record.revoked_at <= grace:
            raise AppError(409, "refresh_conflict", "Session was just refreshed elsewhere. Retry.")
        # A rotated token was used again later: it may have been stolen. Sign out every device.
        await db.execute(
            update(RefreshToken)
            .where(RefreshToken.user_id == record.user_id, RefreshToken.revoked_at.is_(None))
            .values(revoked_at=now, revoke_reason="reuse")
        )
        await db.commit()
        raise invalid
    if record.expires_at <= now:
        raise invalid

    user = await db.get(User, record.user_id)
    if user is None or not user.is_active:
        raise invalid

    record.revoked_at = now
    record.revoke_reason = "rotated"
    tokens = await _issue_tokens(db, user.id, settings, record.device_name)
    await db.commit()
    return tokens


async def logout(db: AsyncSession, *, refresh_token: str) -> None:
    """Revoke one refresh token. Idempotent: unknown tokens are ignored."""
    record = await db.scalar(
        select(RefreshToken).where(RefreshToken.token_hash == hash_refresh_token(refresh_token))
    )
    if record is not None and record.revoked_at is None:
        record.revoked_at = utcnow()
        record.revoke_reason = "logout"
        await db.commit()
