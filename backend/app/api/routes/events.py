"""WebSocket for cross-device sync. The access token is sent in the first message, never in the URL.

    client -> {"type": "auth", "token": "<access token>", "platform": "android", "installation_id": "..."}
    server -> {"type": "ready"}
    server -> {"type": "changed", "topics": ["tasks"], "source": "<installation id or null>"}
    server -> {"type": "command", "id": "...", "action": "open_app", "target": "Notepad"}   (companion only)
    client -> {"type": "ping"}  /  server -> {"type": "pong"}
"""

from __future__ import annotations

import asyncio
import contextlib
import json

from fastapi import APIRouter, WebSocket, WebSocketDisconnect

from app.core.errors import AppError
from app.core.security import decode_access_token
from app.models import User

router = APIRouter(tags=["events"])

AUTH_TIMEOUT_SECONDS = 10
PLATFORMS = {"android", "web", "windows", "wear"}


@router.websocket("/events")
async def events(websocket: WebSocket) -> None:
    await websocket.accept()
    app = websocket.app
    try:
        first = json.loads(await asyncio.wait_for(websocket.receive_text(), AUTH_TIMEOUT_SECONDS))
        user_id = decode_access_token(str(first.get("token", "")), app.state.settings)
    except (TimeoutError, ValueError, AppError, AttributeError, WebSocketDisconnect):
        with contextlib.suppress(Exception):
            await websocket.close(code=4401, reason="Authentication required")
        return
    async with app.state.sessionmaker() as db:
        user = await db.get(User, user_id)
        active = user is not None and user.is_active
    if not active:
        await websocket.close(code=4401, reason="Authentication required")
        return

    platform = str(first.get("platform") or "web")
    platform = platform if platform in PLATFORMS else "web"
    installation = str(first.get("installation_id") or "")[:64] or None
    hub = app.state.hub
    conn = hub.connect(user_id, platform, installation)
    hub.publish(user_id, ["devices"], source=installation)  # others see this device come online
    await websocket.send_json({"type": "ready"})

    async def pump() -> None:
        while True:
            await websocket.send_json(await conn.queue.get())

    sender = asyncio.create_task(pump())
    try:
        while True:
            message = await websocket.receive_text()
            with contextlib.suppress(ValueError, AttributeError):
                if message == "ping" or json.loads(message).get("type") == "ping":
                    conn.offer({"type": "pong"})  # through the queue: one writer per socket
    except (WebSocketDisconnect, RuntimeError):
        pass
    finally:
        sender.cancel()
        hub.disconnect(conn)
        hub.publish(user_id, ["devices"], source=installation)
