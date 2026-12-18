"""Shared FastAPI dependencies."""

from __future__ import annotations

from collections.abc import AsyncIterator
from dataclasses import dataclass
from typing import Annotated, Any

from fastapi import Depends, Header, Request
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings
from app.core.errors import unauthorized
from app.core.security import decode_access_token
from app.db.rls import bind_user
from app.embeddings import Embedder
from app.llm import LLMProvider
from app.models import User

_bearer = HTTPBearer(auto_error=False)


def get_settings_dep(request: Request) -> Settings:
    return request.app.state.settings


def get_llm(request: Request) -> LLMProvider:
    return request.app.state.llm


async def get_db(request: Request) -> AsyncIterator[AsyncSession]:
    async with request.app.state.sessionmaker() as session:
        yield session


def get_embedder(request: Request) -> Embedder:
    return request.app.state.embedder


EmbedderDep = Annotated[Embedder, Depends(get_embedder)]
SettingsDep = Annotated[Settings, Depends(get_settings_dep)]
DbSession = Annotated[AsyncSession, Depends(get_db)]
LLMDep = Annotated[LLMProvider, Depends(get_llm)]


async def get_current_user(
    request: Request,
    db: DbSession,
    settings: SettingsDep,
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
) -> User:
    if credentials is None:
        raise unauthorized("not_authenticated", "Authentication required.")
    user_id = decode_access_token(credentials.credentials, settings)
    user = await db.get(User, user_id)
    if user is None or not user.is_active:
        raise unauthorized("invalid_token", "Access token is invalid.")
    await bind_user(db, user.id)  # database-level isolation (row-level security on PostgreSQL)
    request.state.user_id = user.id  # lets the change-events middleware notify this user's devices
    return user


CurrentUser = Annotated[User, Depends(get_current_user)]

KNOWN_CLIENTS = {"android", "web", "windows", "wear"}
KNOWN_CAPABILITIES = {"open_app", "phone_call", "messaging", "media", "phone_agent"}


@dataclass(frozen=True)
class ClientInfo:
    """Which app is asking and what it can do on its own device (open apps, place calls)."""

    client: str | None
    capabilities: frozenset[str]
    hub: Any


def get_client_info(
    request: Request,
    client: Annotated[str | None, Header(alias="X-Orbit-Client", max_length=16)] = None,
    capabilities: Annotated[str | None, Header(alias="X-Orbit-Capabilities", max_length=200)] = None,
) -> ClientInfo:
    name = (client or "").strip().lower()
    caps = {c.strip().lower() for c in (capabilities or "").split(",")} & KNOWN_CAPABILITIES
    return ClientInfo(name if name in KNOWN_CLIENTS else None, frozenset(caps), getattr(request.app.state, "hub", None))


ClientDep = Annotated[ClientInfo, Depends(get_client_info)]
