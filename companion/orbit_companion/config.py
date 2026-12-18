"""Settings file (%APPDATA%\\OrbitAI\\companion.json) and the approved-apps list.

Only apps on this list can be opened from OrbitAI ("open Notepad on my laptop"). Edit the file to
add your own: the key is what you'd say, the value is the program (or a full path) to start.
"""

from __future__ import annotations

import json
import os
import re
import secrets
from dataclasses import dataclass, field
from pathlib import Path

DEFAULT_SERVER = "https://orbitai-production-3321a1b3.up.railway.app"

DEFAULT_APPS = {
    "notepad": "notepad.exe",
    "calculator": "calc.exe",
    "paint": "mspaint.exe",
    "file explorer": "explorer.exe",
    "task manager": "taskmgr.exe",
    "command prompt": "cmd.exe",
    "settings": "ms-settings:",
    "edge": "msedge.exe",
    "chrome": "chrome.exe",
    "vs code": "code",
    "spotify": "spotify:",
    "outlook": "outlook.exe",
    "word": "winword.exe",
    "excel": "excel.exe",
    "powerpoint": "powerpnt.exe",
    "teams": "msteams:",
}


def config_dir() -> Path:
    base = os.environ.get("ORBIT_COMPANION_HOME") or os.path.join(os.environ.get("APPDATA") or Path.home(), "OrbitAI")
    return Path(base)


@dataclass
class Config:
    server: str = DEFAULT_SERVER
    email: str | None = None
    installation_id: str = field(default_factory=lambda: "win" + secrets.token_hex(12))
    apps: dict[str, str] = field(default_factory=lambda: dict(DEFAULT_APPS))
    notifications: bool = True

    @property
    def api(self) -> str:
        return self.server.rstrip("/") + "/api/v1"

    @classmethod
    def load(cls, path: Path | None = None) -> "Config":
        path = path or config_dir() / "companion.json"
        if path.is_file():
            data = json.loads(path.read_text(encoding="utf-8"))
            known = {k: v for k, v in data.items() if k in cls.__dataclass_fields__}
            return cls(**known)
        config = cls()
        config.save(path)
        return config

    def save(self, path: Path | None = None) -> None:
        path = path or config_dir() / "companion.json"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(self.__dict__, indent=2), encoding="utf-8")


def _norm(text: str) -> str:
    text = re.sub(r"\b(app|application|the|my|please|on|laptop|computer|pc)\b", " ", text.lower())
    return re.sub(r"[^a-z0-9]+", "", text)


def find_app(name: str, apps: dict[str, str]) -> tuple[str, str] | None:
    """The approved app the user meant: exact name first, then a name that starts with / contains it."""
    wanted = _norm(name)
    if not wanted:
        return None
    normalized = {_norm(k): (k, v) for k, v in apps.items()}
    if wanted in normalized:
        return normalized[wanted]
    for key, entry in normalized.items():
        if key.startswith(wanted) or (len(wanted) >= 4 and wanted in key) or (len(key) >= 4 and key in wanted):
            return entry
    return None
