"""OrbitAI server API for the companion: sign-in, token refresh, device registration, tasks."""

from __future__ import annotations

import platform
from dataclasses import dataclass

import httpx
import keyring

from orbit_companion import __version__
from orbit_companion.config import Config

KEYRING_SERVICE = "OrbitAI companion"


class AuthError(Exception):
    """Signed out (no saved session, or the server rejected it)."""


@dataclass
class TokenVault:
    """The refresh token lives in Windows Credential Manager, never in a plain file."""

    account: str

    def load(self) -> str | None:
        return keyring.get_password(KEYRING_SERVICE, self.account)

    def save(self, token: str) -> None:
        keyring.set_password(KEYRING_SERVICE, self.account, token)

    def clear(self) -> None:
        try:
            keyring.delete_password(KEYRING_SERVICE, self.account)
        except keyring.errors.PasswordDeleteError:
            pass


class OrbitClient:
    def __init__(self, config: Config, vault: TokenVault | None = None, http: httpx.AsyncClient | None = None) -> None:
        self.config = config
        self.vault = vault or TokenVault(config.email or "default")
        self.http = http or httpx.AsyncClient(timeout=30)
        self.access_token: str | None = None

    def _headers(self) -> dict[str, str]:
        headers = {"X-Orbit-Client": "windows", "X-Orbit-Installation": self.config.installation_id}
        if self.access_token:
            headers["Authorization"] = f"Bearer {self.access_token}"
        return headers

    async def login(self, email: str, password: str) -> None:
        r = await self.http.post(f"{self.config.api}/auth/login", json={"email": email, "password": password, "device_name": self.device_name()}, headers=self._headers())
        if r.status_code != 200:
            raise AuthError(r.json().get("error", {}).get("message", "Sign-in failed."))
        self._store(r.json())

    async def refresh(self) -> None:
        token = self.vault.load()
        if not token:
            raise AuthError("Not signed in.")
        r = await self.http.post(f"{self.config.api}/auth/refresh", json={"refresh_token": token}, headers={"X-Orbit-Client": "windows"})
        if r.status_code in (401, 422):
            self.vault.clear()
            raise AuthError("Your OrbitAI session ended. Sign in again.")
        r.raise_for_status()
        self._store(r.json())

    def _store(self, pair: dict) -> None:
        self.access_token = pair["access_token"]
        self.vault.save(pair["refresh_token"])

    async def request(self, method: str, path: str, **kwargs) -> httpx.Response:
        if self.access_token is None:
            await self.refresh()
        r = await self.http.request(method, f"{self.config.api}/{path}", headers=self._headers(), **kwargs)
        if r.status_code == 401:
            await self.refresh()
            r = await self.http.request(method, f"{self.config.api}/{path}", headers=self._headers(), **kwargs)
        r.raise_for_status()
        return r

    async def register(self) -> None:
        await self.request("POST", "devices", json={
            "installation_id": self.config.installation_id, "name": self.device_name(), "platform": "windows", "app_version": __version__,
        })  # fmt: skip

    async def open_tasks(self) -> list[dict]:
        return (await self.request("GET", "tasks", params={"status": "todo"})).json()

    async def logout(self) -> None:
        token = self.vault.load()
        if token:
            try:
                await self.http.post(f"{self.config.api}/auth/logout", json={"refresh_token": token}, headers={"X-Orbit-Client": "windows"})
            except httpx.HTTPError:
                pass
        self.vault.clear()
        self.access_token = None

    @staticmethod
    def device_name() -> str:
        return f"Windows: {platform.node() or 'laptop'}"[:100]
