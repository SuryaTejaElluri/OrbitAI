"""Companion logic: approved apps only, reminder timers, commands."""

from __future__ import annotations

import asyncio
from datetime import UTC, datetime, timedelta

from orbit_companion.config import DEFAULT_APPS, Config, find_app
from orbit_companion.service import Companion


class FakeClient:
    def __init__(self) -> None:
        self.config = Config(installation_id="win-test", apps=dict(DEFAULT_APPS))


def make():
    notes: list[tuple[str, str]] = []
    launched: list[str] = []
    companion = Companion(FakeClient(), notify=lambda t, m: notes.append((t, m)), launcher=launched.append)  # type: ignore[arg-type]
    return companion, notes, launched


def test_find_app_matches_how_people_say_it():
    assert find_app("Notepad", DEFAULT_APPS) == ("notepad", "notepad.exe")
    assert find_app("the calculator app", DEFAULT_APPS) == ("calculator", "calc.exe")
    assert find_app("VS Code", DEFAULT_APPS) == ("vs code", "code")
    assert find_app("explorer", DEFAULT_APPS) == ("file explorer", "explorer.exe")
    assert find_app("notepad on my laptop", DEFAULT_APPS) == ("notepad", "notepad.exe")
    assert find_app("regedit", DEFAULT_APPS) is None
    assert find_app("", DEFAULT_APPS) is None


def test_only_approved_apps_are_opened():
    companion, notes, launched = make()
    assert companion.handle_command({"action": "open_app", "target": "Notepad"}) == "opened"
    assert launched == ["notepad.exe"] and notes[-1] == ("OrbitAI", "Opened notepad")
    assert companion.handle_command({"action": "open_app", "target": "powershell"}) == "not_allowed"
    assert launched == ["notepad.exe"] and "approved apps list" in notes[-1][1]
    assert companion.handle_command({"action": "delete_files", "target": "C:/"}) == "ignored"


async def test_reminders_ring_once_at_their_time():
    companion, notes, _ = make()
    now = datetime.now(UTC)
    soon = (now + timedelta(milliseconds=150)).isoformat()
    ids = companion.schedule_reminders([
        {"id": "a", "title": "Call Priya", "remind_at": soon, "status": "todo", "action": {"type": "call", "contact": "Priya"}},
        {"id": "b", "title": "Past", "remind_at": (now - timedelta(hours=1)).isoformat(), "status": "todo"},
        {"id": "c", "title": "Done", "remind_at": soon, "status": "done"},
        {"id": "d", "title": "Later", "remind_at": (now + timedelta(hours=5)).isoformat(), "status": "todo"},
    ])
    assert ids == ["a", "d"]
    companion.schedule_reminders([{"id": "a", "title": "Call Priya", "remind_at": soon, "status": "todo", "action": {"type": "call", "contact": "Priya"}}])
    assert list(companion.reminders) == ["a"]  # "Later" was completed elsewhere: its timer is gone
    await asyncio.sleep(0.4)
    assert notes == [("OrbitAI reminder", "Call Priya · call Priya from your phone")]
    companion.stop()


def test_config_round_trip(tmp_path):
    path = tmp_path / "companion.json"
    config = Config.load(path)
    config.apps["obsidian"] = "C:/Apps/Obsidian.exe"
    config.save(path)
    again = Config.load(path)
    assert again.installation_id == config.installation_id and again.apps["obsidian"] == "C:/Apps/Obsidian.exe"


def test_events_url_uses_secure_websockets():
    companion, _, _ = make()
    assert companion.events_url() == "wss://orbitai-production-3321a1b3.up.railway.app/api/v1/events"
