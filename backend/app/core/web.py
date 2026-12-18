"""Serve the built web dashboard from the same origin as the API, plus browser security headers.

Same origin keeps the dashboard's httpOnly refresh cookie first-party (SameSite=Strict) and removes
the need for CORS in production.
"""

from __future__ import annotations

from pathlib import Path

from fastapi import FastAPI
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles
from starlette.datastructures import MutableHeaders
from starlette.types import ASGIApp, Message, Receive, Scope, Send

from app.core.errors import not_found

# Only same-origin scripts, styles, images and API calls; no framing, no plugins.
CONTENT_SECURITY_POLICY = (
    "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; "
    "font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'self'; "
    "form-action 'self'; frame-ancestors 'none'"
)


class SecurityHeadersMiddleware:
    def __init__(self, app: ASGIApp, *, production: bool) -> None:
        self.app = app
        self.production = production

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return

        async def send_with_headers(message: Message) -> None:
            if message["type"] == "http.response.start":
                headers = MutableHeaders(scope=message)
                headers.setdefault("X-Content-Type-Options", "nosniff")
                headers.setdefault("Referrer-Policy", "no-referrer")
                headers.setdefault("X-Frame-Options", "DENY")
                headers.setdefault("Permissions-Policy", "camera=(), microphone=(), geolocation=()")
                if self.production:
                    # /docs (development only) loads scripts from a CDN, so the CSP is production-only.
                    host = next((v.decode("latin-1") for k, v in scope.get("headers", []) if k == b"host"), "")
                    policy = CONTENT_SECURITY_POLICY
                    if host and all(c.isalnum() or c in ".-:" for c in host):
                        policy = policy.replace("connect-src 'self'", f"connect-src 'self' wss://{host}")
                    headers.setdefault("Content-Security-Policy", policy)
                    headers.setdefault("Strict-Transport-Security", "max-age=31536000; includeSubDomains")
            await send(message)

        await self.app(scope, receive, send_with_headers)


def mount_web_dashboard(app: FastAPI, dist: Path) -> None:
    """Serve web/dist: hashed assets cached for a year, every other path falls back to index.html."""
    dist = dist.resolve()
    index = dist / "index.html"
    if (dist / "assets").is_dir():
        app.mount("/assets", StaticFiles(directory=dist / "assets"), name="assets")

    @app.get("/{path:path}", include_in_schema=False)
    async def dashboard(path: str) -> FileResponse:
        if path == "api" or path.startswith("api/"):
            raise not_found("Endpoint")  # unknown API path: JSON 404, not the SPA
        candidate = (dist / path).resolve()
        if path and candidate.is_file() and dist in candidate.parents:
            return FileResponse(candidate)
        return FileResponse(index, headers={"Cache-Control": "no-cache"})
