from __future__ import annotations

import uuid
from datetime import datetime

from pydantic import BaseModel, ConfigDict, EmailStr, Field, field_validator


def _clean_optional(value: str | None) -> str | None:
    if value is None:
        return None
    value = value.strip()
    return value or None


class RegisterRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    email: EmailStr
    password: str = Field(min_length=8, max_length=128)
    display_name: str | None = Field(default=None, max_length=100)
    device_name: str | None = Field(default=None, max_length=100)

    _clean = field_validator("display_name", "device_name")(_clean_optional)


class LoginRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    email: EmailStr
    password: str = Field(min_length=1, max_length=128)
    device_name: str | None = Field(default=None, max_length=100)

    _clean = field_validator("device_name")(_clean_optional)


class RefreshRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    # Optional: browser clients send it as an httpOnly cookie instead (see api/routes/auth.py).
    refresh_token: str | None = Field(default=None, min_length=16, max_length=256)


class TokenPair(BaseModel):
    access_token: str
    # None for browser clients: their refresh token is set as an httpOnly cookie.
    refresh_token: str | None
    token_type: str = "bearer"
    expires_in: int


class UserOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: uuid.UUID
    email: str
    display_name: str | None
    created_at: datetime
