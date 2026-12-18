from __future__ import annotations

from datetime import timedelta

import jwt

from app.core.security import JWT_ALGORITHM, JWT_ISSUER, utcnow
from tests.conftest import PASSWORD, bearer, register


async def test_register_returns_tokens_and_me_works(client):
    tokens = await register(client, display_name="  Ada  ")
    assert tokens["token_type"] == "bearer"
    assert tokens["expires_in"] == 15 * 60

    me = await client.get("/auth/me", headers=bearer(tokens))
    assert me.status_code == 200
    body = me.json()
    assert body["email"] == "ada@example.com"
    assert body["display_name"] == "Ada"
    assert "password_hash" not in body


async def test_email_is_case_insensitive_and_unique(client):
    await register(client, email="Ada@Example.com")
    duplicate = await client.post(
        "/auth/register", json={"email": "ada@example.com", "password": PASSWORD}
    )
    assert duplicate.status_code == 409
    assert duplicate.json()["error"]["code"] == "email_taken"

    login = await client.post("/auth/login", json={"email": "ADA@example.com", "password": PASSWORD})
    assert login.status_code == 200


async def test_login_wrong_password_and_unknown_email_look_the_same(client):
    await register(client)
    wrong = await client.post("/auth/login", json={"email": "ada@example.com", "password": "nope-nope"})
    unknown = await client.post("/auth/login", json={"email": "bob@example.com", "password": "nope-nope"})
    for response in (wrong, unknown):
        assert response.status_code == 401
        assert response.json()["error"]["code"] == "invalid_credentials"
        assert response.headers["WWW-Authenticate"] == "Bearer"


async def test_register_validation(client):
    short = await client.post("/auth/register", json={"email": "a@example.com", "password": "Zq9!x"})
    assert short.status_code == 422
    error = short.json()["error"]
    assert error["code"] == "validation_error"
    assert "Zq9!x" not in short.text  # submitted values are never echoed

    bad_email = await client.post("/auth/register", json={"email": "not-an-email", "password": PASSWORD})
    assert bad_email.status_code == 422

    extra = await client.post(
        "/auth/register", json={"email": "a@example.com", "password": PASSWORD, "is_admin": True}
    )
    assert extra.status_code == 422


async def test_refresh_rotates_tokens(client):
    tokens = await register(client)
    refreshed = await client.post("/auth/refresh", json={"refresh_token": tokens["refresh_token"]})
    assert refreshed.status_code == 200
    new_tokens = refreshed.json()
    assert new_tokens["refresh_token"] != tokens["refresh_token"]
    assert (await client.get("/auth/me", headers=bearer(new_tokens))).status_code == 200


async def test_reuse_inside_grace_window_asks_to_retry_without_revoking(client):
    tokens = await register(client)
    first = (await client.post("/auth/refresh", json={"refresh_token": tokens["refresh_token"]})).json()

    racing = await client.post("/auth/refresh", json={"refresh_token": tokens["refresh_token"]})
    assert racing.status_code == 409
    assert racing.json()["error"]["code"] == "refresh_conflict"

    # The winner's new token still works.
    ok = await client.post("/auth/refresh", json={"refresh_token": first["refresh_token"]})
    assert ok.status_code == 200


async def test_reusing_a_rotated_refresh_token_revokes_all_sessions(client, app, settings):
    app.state.settings = settings.model_copy(update={"refresh_reuse_grace_seconds": 0})
    tokens = await register(client)
    first = (await client.post("/auth/refresh", json={"refresh_token": tokens["refresh_token"]})).json()

    reuse = await client.post("/auth/refresh", json={"refresh_token": tokens["refresh_token"]})
    assert reuse.status_code == 401

    # The legitimately rotated token is revoked too (possible theft detected).
    after = await client.post("/auth/refresh", json={"refresh_token": first["refresh_token"]})
    assert after.status_code == 401


async def test_logout_revokes_refresh_token(client):
    tokens = await register(client)
    assert (await client.post("/auth/logout", json={"refresh_token": tokens["refresh_token"]})).status_code == 204
    again = await client.post("/auth/refresh", json={"refresh_token": tokens["refresh_token"]})
    assert again.status_code == 401
    # Logout is idempotent.
    assert (await client.post("/auth/logout", json={"refresh_token": tokens["refresh_token"]})).status_code == 204


async def test_protected_routes_require_valid_token(client, settings):
    missing = await client.get("/auth/me")
    assert missing.status_code == 401
    assert missing.json()["error"]["code"] == "not_authenticated"

    garbage = await client.get("/auth/me", headers={"Authorization": "Bearer not.a.jwt"})
    assert garbage.json()["error"]["code"] == "invalid_token"

    tokens = await register(client)
    user_id = (await client.get("/auth/me", headers=bearer(tokens))).json()["id"]
    now = utcnow()
    expired = jwt.encode(
        {"sub": user_id, "type": "access", "iss": JWT_ISSUER, "iat": now - timedelta(hours=1),
         "exp": now - timedelta(minutes=1)},
        settings.jwt_secret_value(),
        algorithm=JWT_ALGORITHM,
    )
    response = await client.get("/auth/me", headers={"Authorization": f"Bearer {expired}"})
    assert response.status_code == 401
    assert response.json()["error"]["code"] == "token_expired"

    forged = jwt.encode(
        {"sub": user_id, "type": "access", "iss": JWT_ISSUER, "iat": now, "exp": now + timedelta(minutes=5)},
        "some-other-secret-that-is-long-enough-123",
        algorithm=JWT_ALGORITHM,
    )
    response = await client.get("/auth/me", headers={"Authorization": f"Bearer {forged}"})
    assert response.json()["error"]["code"] == "invalid_token"


async def test_refresh_token_cannot_be_used_as_access_token(client):
    tokens = await register(client)
    response = await client.get("/auth/me", headers={"Authorization": f"Bearer {tokens['refresh_token']}"})
    assert response.status_code == 401
