"""Browser sign-in: the refresh token travels only in an httpOnly, SameSite=Strict cookie."""

from __future__ import annotations

from tests.conftest import PASSWORD

WEB = {"X-Orbit-Client": "web"}


async def _web_register(client, email="web@example.com"):
    response = await client.post("/auth/register", json={"email": email, "password": PASSWORD}, headers=WEB)
    assert response.status_code == 201, response.text
    return response


async def test_web_login_sets_httponly_cookie_and_hides_refresh_token(client):
    response = await _web_register(client)
    assert response.json()["refresh_token"] is None
    assert response.json()["access_token"]

    cookie = response.headers["set-cookie"]
    assert "orbit_refresh=" in cookie
    assert "HttpOnly" in cookie
    assert "SameSite=strict" in cookie or "SameSite=Strict" in cookie
    assert "Path=/api/v1/auth" in cookie


async def test_web_refresh_uses_cookie_and_rotates_it(client):
    await _web_register(client)
    old_cookie = client.cookies.get("orbit_refresh")

    refreshed = await client.post("/auth/refresh", headers=WEB)
    assert refreshed.status_code == 200, refreshed.text
    assert refreshed.json()["refresh_token"] is None
    new_cookie = client.cookies.get("orbit_refresh")
    assert new_cookie and new_cookie != old_cookie

    me = await client.get("/auth/me", headers={"Authorization": f"Bearer {refreshed.json()['access_token']}"})
    assert me.status_code == 200


async def test_cookie_is_ignored_without_the_web_header(client):
    """CSRF guard: a cross-site request can carry the cookie but can't add the custom header."""
    await _web_register(client)
    response = await client.post("/auth/refresh")
    assert response.status_code == 401


async def test_web_logout_revokes_and_clears_cookie(client):
    await _web_register(client)
    token = client.cookies.get("orbit_refresh")

    response = await client.post("/auth/logout", headers=WEB)
    assert response.status_code == 204
    assert "orbit_refresh=" in response.headers["set-cookie"]  # deletion cookie
    assert client.cookies.get("orbit_refresh") is None

    # The old token is revoked on the server too.
    reuse = await client.post("/auth/refresh", json={"refresh_token": token})
    assert reuse.status_code == 401


async def test_native_clients_are_unchanged(client):
    response = await client.post("/auth/register", json={"email": "app@example.com", "password": PASSWORD})
    body = response.json()
    assert body["refresh_token"]
    assert "set-cookie" not in response.headers
    refreshed = await client.post("/auth/refresh", json={"refresh_token": body["refresh_token"]})
    assert refreshed.status_code == 200
    assert refreshed.json()["refresh_token"]


async def test_refresh_without_any_token_is_401(client):
    response = await client.post("/auth/refresh", headers=WEB)
    assert response.status_code == 401
    assert response.json()["error"]["code"] == "invalid_token"
