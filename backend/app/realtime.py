"""Cross-device sync: a WebSocket hub that tells a user's other devices when something changed.

Events are small hints, never data: {"type": "changed", "topics": ["tasks"]} -> the client refetches
what it shows. Commands ({"type": "command", ...}) go to one kind of device, e.g. "open Notepad" to
the Windows companion.

The hub lives in the server process (Railway runs one instance). Running several instances would need
a shared channel such as Postgres LISTEN/NOTIFY; the interface here stays the same.
"""

from __future__ import annotations

import asyncio
import logging
import uuid
from dataclasses import dataclass, field

from starlette.types import ASGIApp, Message, Receive, Scope, Send

logger = logging.getLogger("orbit.realtime")


@dataclass(eq=False)
class Connection:
    user_id: uuid.UUID
    platform: str  # android | web | windows | wear
    installation_id: str | None
    queue: asyncio.Queue = field(default_factory=lambda: asyncio.Queue(maxsize=100))

    def offer(self, event: dict) -> bool:
        try:
            self.queue.put_nowait(event)
            return True
        except asyncio.QueueFull:  # a stuck client misses hints; it refetches on reconnect anyway
            return False


class Hub:
    def __init__(self) -> None:
        self._connections: dict[uuid.UUID, set[Connection]] = {}

    def connect(self, user_id: uuid.UUID, platform: str, installation_id: str | None) -> Connection:
        conn = Connection(user_id, platform, installation_id)
        self._connections.setdefault(user_id, set()).add(conn)
        return conn

    def disconnect(self, conn: Connection) -> None:
        conns = self._connections.get(conn.user_id)
        if conns is not None:
            conns.discard(conn)
            if not conns:
                self._connections.pop(conn.user_id, None)

    def publish(self, user_id: uuid.UUID, topics: list[str], *, source: str | None = None) -> int:
        event = {"type": "changed", "topics": sorted(set(topics)), "source": source}
        return sum(c.offer(event) for c in list(self._connections.get(user_id, ())))

    def send_command(self, user_id: uuid.UUID, platform: str, command: dict) -> int:
        """Deliver a command to every connected device of that platform; returns how many got it."""
        event = {"type": "command", "id": uuid.uuid4().hex, **command}
        return sum(c.offer(event) for c in list(self._connections.get(user_id, ())) if c.platform == platform)

    def online(self, user_id: uuid.UUID) -> set[str]:
        """Installation ids of this user's connected devices."""
        return {c.installation_id for c in self._connections.get(user_id, ()) if c.installation_id}

    def count(self, user_id: uuid.UUID) -> int:
        return len(self._connections.get(user_id, ()))


# Which data a successful write touches, by API path prefix (after /api/v1).
_TOPICS: list[tuple[str, list[str]]] = [
    ("/tasks", ["tasks"]),
    ("/memories", ["memories"]),
    ("/documents", ["documents"]),
    ("/conversations", ["conversations"]),
    ("/devices", ["devices"]),
    ("/approvals", ["approvals", "tasks", "memories", "activity"]),
    ("/phone-agent", ["activity"]),
    # A chat or voice turn can create tasks, memories, approvals and agent activity.
    ("/chat", ["conversations", "tasks", "memories", "approvals", "activity"]),
    ("/voice/turn", ["conversations", "tasks", "memories", "approvals", "activity"]),
]


def topics_for(path: str) -> list[str]:
    path = path.removeprefix("/api/v1")
    for prefix, topics in _TOPICS:
        if path == prefix or path.startswith(prefix + "/"):
            return topics
    return []


class ChangeEventsMiddleware:
    """After a successful POST/PATCH/DELETE, hint the user's devices about what changed."""

    def __init__(self, app: ASGIApp, hub: Hub) -> None:
        self.app = app
        self.hub = hub

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http" or scope.get("method") not in ("POST", "PATCH", "DELETE"):
            await self.app(scope, receive, send)
            return
        status = 0

        async def capture(message: Message) -> None:
            nonlocal status
            if message["type"] == "http.response.start":
                status = message["status"]
            await send(message)

        await self.app(scope, receive, capture)
        user_id = scope.get("state", {}).get("user_id")
        topics = topics_for(scope.get("path", ""))
        if user_id is not None and topics and 200 <= status < 300:
            source = None
            for name, value in scope.get("headers", []):
                if name == b"x-orbit-installation":
                    source = value.decode("latin-1")[:64]
            self.hub.publish(user_id, topics, source=source)
