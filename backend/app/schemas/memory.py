from __future__ import annotations

import uuid
from datetime import datetime
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator

Kind = Literal["fact", "preference", "goal", "event", "note"]


class MemoryOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: uuid.UUID
    content: str
    kind: str
    importance: int
    pinned: bool
    source: str
    created_at: datetime
    updated_at: datetime
    score: float | None = None  # similarity, only for searches


class MemoryList(BaseModel):
    items: list[MemoryOut]
    total: int


def _clean(value: str | None) -> str | None:
    if value is None:
        return None
    value = " ".join(value.split())
    if not value:
        raise ValueError("Content must not be blank.")
    return value


class MemoryCreate(BaseModel):
    model_config = ConfigDict(extra="forbid")

    content: str = Field(min_length=1, max_length=2000)
    kind: Kind = "note"
    importance: int = Field(default=3, ge=1, le=5)

    _clean = field_validator("content")(_clean)


class MemoryUpdate(BaseModel):
    model_config = ConfigDict(extra="forbid")

    content: str | None = Field(default=None, min_length=1, max_length=2000)
    kind: Kind | None = None
    importance: int | None = Field(default=None, ge=1, le=5)
    pinned: bool | None = None

    _clean = field_validator("content")(_clean)
