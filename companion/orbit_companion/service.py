"""The companion's work: live sync with OrbitAI, reminders as Windows notifications, approved apps.

Runs in an asyncio loop (on a background thread when the tray icon is shown).
"""

from __future__ import annotations

import asyncio
import json
import logging
import os
import shutil
import subprocess
from collections.abc import Callable
from datetime import UTC, datetime

import websockets

from orbit_companion.client import AuthError, OrbitClient
from orbit_companion.config import find_app

log = logging.getLogger("orbit.companion")

Notify = Callable[[str, str], None]
Launch = Callable[[str], None]


def launch(target: str) -> None:
    """Start a program, a registered app (App Paths) or a URI such as ms-settings: / spotify:."""
    if target.endswith(":") or "://" in target:
        os.startfile(target)  # type: ignore[attr-defined]  # Windows only
        return
    path = shutil.which(target)
    if path:
        subprocess.Popen([path], close_fds=True)  # noqa: S603 - only programs from the user's approved list
    else:
        os.startfile(target)  # type: ignore[attr-defined]


def parse_time(value: str | None) -> datetime | None:
    if not value:
        return None
    try:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError:
        return None
    return parsed if parsed.tzinfo else parsed.replace(tzinfo=UTC)


class Companion:
    def __init__(self, client: OrbitClient, notify: Notify, launcher: Launch = launch) -> None:
        self.client = client
        self.notify = notify
        self.launcher = launcher
        self.reminders: dict[str, asyncio.Task] = {}
        self.status = "Starting…"
        self._stop = asyncio.Event()

    # ---- commands from OrbitAI ------------------------------------------------------------------

    def handle_command(self, command: dict) -> str:
        """Run an "open_app" command if the app is on the approved list. Returns what happened."""
        if command.get("action") != "open_app":
            return "ignored"
        name = str(command.get("target") or "")
        match = find_app(name, self.client.config.apps)
        if match is None:
            self.notify("OrbitAI", f'"{name}" isn\'t on your approved apps list. Add it in companion.json to allow it.')
            return "not_allowed"
        label, target = match
        try:
            self.launcher(target)
        except OSError:
            self.notify("OrbitAI", f"Couldn't open {label}. Check the path in companion.json.")
            return "failed"
        self.notify("OrbitAI", f"Opened {label}")
        return "opened"

    # ---- reminders -------------------------------------------------------------------------------

    def schedule_reminders(self, tasks: list[dict], now: datetime | None = None) -> list[str]:
        """Keep one timer per future reminder; returns the ids scheduled."""
        now = now or datetime.now(UTC)
        wanted = {}
        for task in tasks:
            at = parse_time(task.get("remind_at"))
            if task.get("status", "todo") == "todo" and at and at > now:
                wanted[task["id"]] = (at, task)
        for task_id in list(self.reminders):
            if task_id not in wanted:
                self.reminders.pop(task_id).cancel()
        for task_id, (at, task) in wanted.items():
            if task_id in self.reminders:
                self.reminders[task_id].cancel()
            self.reminders[task_id] = asyncio.ensure_future(self._ring(at, task))
        return sorted(wanted)

    async def _ring(self, at: datetime, task: dict) -> None:
        await asyncio.sleep(max(0.0, (at - datetime.now(UTC)).total_seconds()))
        self.reminders.pop(task["id"], None)
        if not self.client.config.notifications:
            return
        action = task.get("action") or {}
        extra = f" · call {action['contact']} from your phone" if action.get("type") == "call" else ""
        self.notify("OrbitAI reminder", task["title"] + extra)

    async def reload_tasks(self) -> None:
        self.schedule_reminders(await self.client.open_tasks())

    # ---- live sync ---------------------------------------------------------------------------------

    def events_url(self) -> str:
        api = self.client.config.api
        return ("wss://" + api[len("https://"):] if api.startswith("https://") else "ws://" + api[len("http://"):]) + "/events"

    async def run(self) -> None:
        retry = 2.0
        while not self._stop.is_set():
            try:
                await self.client.refresh()
                await self.client.register()
                await self.reload_tasks()
                async with websockets.connect(self.events_url(), ping_interval=25) as ws:
                    await ws.send(json.dumps({
                        "type": "auth", "token": self.client.access_token, "platform": "windows",
                        "installation_id": self.client.config.installation_id,
                    }))  # fmt: skip
                    self.status = "Connected"
                    retry = 2.0
                    async for raw in ws:
                        event = json.loads(raw)
                        if event.get("type") == "command":
                            log.info("command %s: %s", event.get("action"), self.handle_command(event))
                        elif event.get("type") == "changed" and "tasks" in event.get("topics", []):
                            await self.reload_tasks()
            except AuthError as exc:
                self.status = "Signed out"
                self.notify("OrbitAI", f"{exc} Run: python -m orbit_companion login")
                return
            except (OSError, websockets.WebSocketException, json.JSONDecodeError) as exc:
                self.status = "Reconnecting…"
                log.warning("connection lost: %s", type(exc).__name__)
            except Exception as exc:  # keep the companion alive; report once per failure
                self.status = "Reconnecting…"
                log.warning("unexpected error: %r", exc)
            try:
                await asyncio.wait_for(self._stop.wait(), timeout=retry)
            except TimeoutError:
                pass
            retry = min(retry * 2, 60.0)

    def stop(self) -> None:
        self._stop.set()
        for timer in self.reminders.values():
            timer.cancel()
