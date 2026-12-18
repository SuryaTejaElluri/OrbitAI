from __future__ import annotations

from fastapi import APIRouter, Response, status

from app.api.deps import CurrentUser, DbSession, SettingsDep
from app.schemas.auth import LoginRequest, RefreshRequest, RegisterRequest, TokenPair, UserOut
from app.services import auth_service

router = APIRouter(prefix="/auth", tags=["auth"])


@router.post("/register", response_model=TokenPair, status_code=status.HTTP_201_CREATED)
async def register(body: RegisterRequest, db: DbSession, settings: SettingsDep) -> TokenPair:
    return await auth_service.register(
        db,
        settings,
        email=body.email,
        password=body.password,
        display_name=body.display_name,
        device_name=body.device_name,
    )


@router.post("/login", response_model=TokenPair)
async def login(body: LoginRequest, db: DbSession, settings: SettingsDep) -> TokenPair:
    return await auth_service.login(
        db, settings, email=body.email, password=body.password, device_name=body.device_name
    )


@router.post("/refresh", response_model=TokenPair)
async def refresh(body: RefreshRequest, db: DbSession, settings: SettingsDep) -> TokenPair:
    return await auth_service.refresh(db, settings, refresh_token=body.refresh_token)


@router.post("/logout", status_code=status.HTTP_204_NO_CONTENT)
async def logout(body: RefreshRequest, db: DbSession) -> Response:
    await auth_service.logout(db, refresh_token=body.refresh_token)
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.get("/me", response_model=UserOut)
async def me(user: CurrentUser) -> UserOut:
    return UserOut.model_validate(user)
