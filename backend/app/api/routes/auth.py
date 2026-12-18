from __future__ import annotations

from fastapi import APIRouter, Request, Response, status

from app.api.deps import CurrentUser, DbSession, SettingsDep
from app.core.config import Settings
from app.core.errors import unauthorized
from app.core.rate_limit import check_auth_rate
from app.schemas.auth import LoginRequest, RefreshRequest, RegisterRequest, TokenPair, UserOut
from app.services import auth_service

router = APIRouter(prefix="/auth", tags=["auth"])

# Browser clients send this header. Their refresh token then lives in an httpOnly cookie that page
# scripts cannot read (XSS can't steal it), and the header doubles as CSRF protection: a cross-site
# form or link cannot add custom headers, and the cookie is SameSite=Strict as well.
WEB_CLIENT_HEADER = "X-Orbit-Client"
REFRESH_COOKIE = "orbit_refresh"
COOKIE_PATH = "/api/v1/auth"


def _is_web(request: Request) -> bool:
    return request.headers.get(WEB_CLIENT_HEADER, "").lower() == "web"


def _deliver(tokens: TokenPair, request: Request, response: Response, settings: Settings) -> TokenPair:
    """Native apps get both tokens in the body; browsers get the refresh token as a cookie only."""
    if not _is_web(request):
        return tokens
    response.set_cookie(
        REFRESH_COOKIE,
        tokens.refresh_token or "",
        max_age=settings.refresh_token_days * 24 * 3600,
        path=COOKIE_PATH,
        httponly=True,
        secure=settings.is_production,
        samesite="strict",
    )
    return tokens.model_copy(update={"refresh_token": None})


def _refresh_token_from(request: Request, body: RefreshRequest | None) -> str | None:
    if body is not None and body.refresh_token:
        return body.refresh_token
    if _is_web(request):
        return request.cookies.get(REFRESH_COOKIE)
    return None


@router.post("/register", response_model=TokenPair, status_code=status.HTTP_201_CREATED)
async def register(
    body: RegisterRequest, request: Request, response: Response, db: DbSession, settings: SettingsDep
) -> TokenPair:
    check_auth_rate(request, body.email)
    tokens = await auth_service.register(
        db,
        settings,
        email=body.email,
        password=body.password,
        display_name=body.display_name,
        device_name=body.device_name,
    )
    return _deliver(tokens, request, response, settings)


@router.post("/login", response_model=TokenPair)
async def login(
    body: LoginRequest, request: Request, response: Response, db: DbSession, settings: SettingsDep
) -> TokenPair:
    check_auth_rate(request, body.email)
    tokens = await auth_service.login(
        db, settings, email=body.email, password=body.password, device_name=body.device_name
    )
    return _deliver(tokens, request, response, settings)


@router.post("/refresh", response_model=TokenPair)
async def refresh(
    request: Request, response: Response, db: DbSession, settings: SettingsDep, body: RefreshRequest | None = None
) -> TokenPair:
    token = _refresh_token_from(request, body)
    if not token:
        raise unauthorized("invalid_token", "Refresh token is invalid or expired.")
    tokens = await auth_service.refresh(db, settings, refresh_token=token)
    return _deliver(tokens, request, response, settings)


@router.post("/logout", status_code=status.HTTP_204_NO_CONTENT)
async def logout(request: Request, db: DbSession, body: RefreshRequest | None = None) -> Response:
    token = _refresh_token_from(request, body)
    if token:
        await auth_service.logout(db, refresh_token=token)
    response = Response(status_code=status.HTTP_204_NO_CONTENT)
    if _is_web(request):
        response.delete_cookie(REFRESH_COOKIE, path=COOKIE_PATH, httponly=True, samesite="strict")
    return response


@router.get("/me", response_model=UserOut)
async def me(user: CurrentUser) -> UserOut:
    return UserOut.model_validate(user)
