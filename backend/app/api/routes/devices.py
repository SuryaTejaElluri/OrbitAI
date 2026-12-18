"""Device registration: each app installation registers itself after sign-in."""

from __future__ import annotations

import uuid
from datetime import datetime
from typing import Literal

from fastapi import APIRouter, Request, Response, status
from pydantic import BaseModel, ConfigDict, Field
from sqlalchemy import select

from app.api.deps import CurrentUser, DbSession
from app.core.errors import not_found
from app.core.security import utcnow
from app.models import Device


class DeviceIn(BaseModel):
    model_config = ConfigDict(extra="forbid")

    installation_id: str = Field(min_length=8, max_length=64, pattern=r"^[A-Za-z0-9_-]+$")
    name: str = Field(min_length=1, max_length=100)
    platform: Literal["android", "web", "windows", "wear"]
    app_version: str | None = Field(default=None, max_length=32)
    push_token: str | None = Field(default=None, max_length=512)


class DeviceOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: uuid.UUID
    name: str
    platform: str
    app_version: str | None
    has_push: bool
    online: bool = False  # connected for live sync right now
    last_seen_at: datetime
    created_at: datetime


def _out(device: Device, online: set[str] | None = None) -> DeviceOut:
    return DeviceOut(
        online=device.installation_id in (online or set()),
        id=device.id,
        name=device.name,
        platform=device.platform,
        app_version=device.app_version,
        has_push=bool(device.push_token),
        last_seen_at=device.last_seen_at,
        created_at=device.created_at,
    )


router = APIRouter(prefix="/devices", tags=["devices"])


@router.post("", response_model=DeviceOut)
async def register_device(body: DeviceIn, user: CurrentUser, db: DbSession) -> DeviceOut:
    """Create or update this installation's device (idempotent)."""
    device = await db.scalar(
        select(Device).where(Device.user_id == user.id, Device.installation_id == body.installation_id)
    )
    if device is None:
        device = Device(user_id=user.id, installation_id=body.installation_id)
        db.add(device)
    device.name = body.name.strip()
    device.platform = body.platform
    device.app_version = body.app_version
    if body.push_token is not None:
        device.push_token = body.push_token or None
    device.last_seen_at = utcnow()
    await db.commit()
    return _out(device)


@router.get("", response_model=list[DeviceOut])
async def list_devices(user: CurrentUser, db: DbSession, request: Request) -> list[DeviceOut]:
    devices = await db.scalars(select(Device).where(Device.user_id == user.id).order_by(Device.last_seen_at.desc()))
    online = request.app.state.hub.online(user.id)
    return [_out(d, online) for d in devices.all()]


@router.delete("/{device_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_device(device_id: uuid.UUID, user: CurrentUser, db: DbSession) -> Response:
    device = await db.scalar(select(Device).where(Device.id == device_id, Device.user_id == user.id))
    if device is None:
        raise not_found("Device")
    await db.delete(device)
    await db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)
