"""Small in-process rate limiter for sign-in and sign-up (one server instance).

Limits password guessing: a few attempts per account per window, and a higher ceiling per IP.
If OrbitAI later runs on several instances, move this to a shared store (e.g. Redis).
"""

from __future__ import annotations

import time
from collections import defaultdict, deque
from threading import Lock

from fastapi import Request

from app.core.errors import AppError


class SlidingWindowLimiter:
    def __init__(self, limit: int, window_seconds: float) -> None:
        self.limit = limit
        self.window = window_seconds
        self._hits: dict[str, deque[float]] = defaultdict(deque)
        self._lock = Lock()

    def hit(self, key: str, now: float | None = None) -> float | None:
        """Record an attempt. Returns seconds to wait if the key is over its limit, else None."""
        now = time.monotonic() if now is None else now
        with self._lock:
            hits = self._hits[key]
            while hits and hits[0] <= now - self.window:
                hits.popleft()
            if len(hits) >= self.limit:
                return max(1.0, hits[0] + self.window - now)
            hits.append(now)
            if len(self._hits) > 50_000:  # keep memory bounded under attack
                for k in [k for k, v in self._hits.items() if not v]:
                    del self._hits[k]
            return None

    def reset(self) -> None:
        with self._lock:
            self._hits.clear()


# Per account: 8 attempts / 15 min. Per IP: 40 attempts / 15 min (covers many accounts from one place).
account_limiter = SlidingWindowLimiter(limit=8, window_seconds=15 * 60)
ip_limiter = SlidingWindowLimiter(limit=40, window_seconds=15 * 60)


def client_ip(request: Request) -> str:
    # Uvicorn runs with --proxy-headers behind Railway's proxy, so this is the real client address.
    return request.client.host if request.client else "unknown"


def check_auth_rate(request: Request, email: str) -> None:
    for limiter, key in ((ip_limiter, f"ip:{client_ip(request)}"), (account_limiter, f"acct:{email.strip().lower()}")):
        retry_after = limiter.hit(key)
        if retry_after is not None:
            raise AppError(
                429,
                "rate_limited",
                "Too many attempts. Please wait a few minutes and try again.",
                headers={"Retry-After": str(int(retry_after))},
            )
