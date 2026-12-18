"""Application settings, read from environment variables (and an optional .env file)."""

from __future__ import annotations

import secrets
from functools import lru_cache
from typing import Literal

from pydantic import AliasChoices, Field, SecretStr, field_validator, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict
from sqlalchemy.engine import make_url

MIN_JWT_SECRET_LENGTH = 32

# libpq options that asyncpg does not understand as URL parameters.
_ASYNCPG_DROPPED_PARAMS = ("channel_binding", "connect_timeout", "options", "target_session_attrs")


def normalize_database_url(raw: str) -> str:
    """Turn a provider URL (Neon, Supabase, ...) into one SQLAlchemy + asyncpg accept.

    - postgres:// and postgresql:// get the asyncpg driver
    - sslmode=... becomes asyncpg's ssl=...
    - libpq-only parameters such as channel_binding are dropped
    """
    value = raw.strip().strip("'\"")
    url = make_url(value)
    if url.drivername in ("postgres", "postgresql"):
        url = url.set(drivername="postgresql+asyncpg")
    if url.drivername != "postgresql+asyncpg":
        return value

    query = dict(url.query)
    sslmode = query.pop("sslmode", None)
    if sslmode and "ssl" not in query:
        query["ssl"] = sslmode
    for name in _ASYNCPG_DROPPED_PARAMS:
        query.pop(name, None)
    return url.set(query=query).render_as_string(hide_password=False)


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_prefix="ORBIT_",
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
        populate_by_name=True,
    )

    env: Literal["development", "test", "production"] = "development"
    # Accepts provider strings as copied (e.g. Neon's postgresql://...?sslmode=require).
    database_url: str = "sqlite+aiosqlite:///./orbit.db"

    jwt_secret: SecretStr | None = None
    access_token_minutes: int = Field(default=15, ge=1, le=24 * 60)
    refresh_token_days: int = Field(default=30, ge=1, le=365)
    # A just-rotated refresh token reused within this window gets 409 "retry" instead of
    # triggering theft detection (covers two browser tabs refreshing at once).
    refresh_reuse_grace_seconds: int = Field(default=10, ge=0, le=60)

    cors_origins: str = "http://localhost:5173"

    # Folder with the built web dashboard (web/dist). When set, the backend serves it at "/".
    web_dist_dir: str | None = None

    llm_provider: Literal["openai", "gemini", "fake"] = "openai"

    openai_api_key: SecretStr | None = Field(
        default=None,
        validation_alias=AliasChoices("OPENAI_API_KEY", "ORBIT_OPENAI_API_KEY", "openai_api_key"),
    )
    openai_model: str = "gpt-5.4-mini"
    # Sent only when set; leave empty for models without reasoning controls.
    openai_reasoning_effort: str | None = "low"

    # Embeddings for semantic memory search (uses OPENAI_API_KEY).
    embedding_provider: Literal["openai", "fake"] = "openai"
    openai_embedding_model: str = "text-embedding-3-small"

    # Speech-to-text for voice turns (uses OPENAI_API_KEY).
    stt_provider: Literal["openai", "fake"] = "openai"
    openai_transcribe_model: str = "gpt-4o-mini-transcribe"
    voice_max_bytes: int = Field(default=10 * 1024 * 1024, ge=1024, le=25 * 1024 * 1024)

    # Natural spoken replies (uses OPENAI_API_KEY). Clients can fall back to their own voice.
    tts_provider: Literal["openai", "fake"] = "openai"
    openai_tts_model: str = "gpt-4o-mini-tts"
    openai_tts_voice: str = "coral"

    gemini_api_key: SecretStr | None = Field(
        default=None,
        validation_alias=AliasChoices("GEMINI_API_KEY", "ORBIT_GEMINI_API_KEY", "gemini_api_key"),
    )
    gemini_model: str = "gemini-flash-latest"
    llm_timeout_seconds: float = Field(default=30, gt=0, le=300)

    # How many previous messages of a conversation are sent to the LLM as context.
    history_messages_limit: int = Field(default=20, ge=0, le=200)

    # Set when no JWT secret was configured outside production (tokens then expire on restart).
    jwt_secret_generated: bool = False

    @field_validator("database_url", mode="after")
    @classmethod
    def _normalize_database_url(cls, value: str) -> str:
        return normalize_database_url(value)

    @field_validator("openai_reasoning_effort", mode="after")
    @classmethod
    def _empty_to_none(cls, value: str | None) -> str | None:
        return value.strip() or None if value is not None else None

    @model_validator(mode="after")
    def _check_secrets(self) -> "Settings":
        secret = self.jwt_secret.get_secret_value() if self.jwt_secret else ""
        if not secret:
            if self.env == "production":
                raise ValueError("ORBIT_JWT_SECRET must be set in production.")
            self.jwt_secret = SecretStr(secrets.token_urlsafe(48))
            self.jwt_secret_generated = True
        elif len(secret) < MIN_JWT_SECRET_LENGTH:
            raise ValueError(
                f"ORBIT_JWT_SECRET must be at least {MIN_JWT_SECRET_LENGTH} characters long."
            )
        return self

    @property
    def cors_origin_list(self) -> list[str]:
        return [origin.strip() for origin in self.cors_origins.split(",") if origin.strip()]

    @property
    def is_production(self) -> bool:
        return self.env == "production"

    def jwt_secret_value(self) -> str:
        assert self.jwt_secret is not None  # guaranteed by _check_secrets
        return self.jwt_secret.get_secret_value()


@lru_cache
def get_settings() -> Settings:
    return Settings()
