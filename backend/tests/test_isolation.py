"""One user's data must never be visible to, or changeable by, another user."""

from __future__ import annotations

from tests.conftest import bearer, register


async def test_users_cannot_access_each_others_conversations(client, llm):
    alice = bearer(await register(client, email="alice@example.com"))
    bob = bearer(await register(client, email="bob@example.com"))

    secret = (await client.post("/chat", json={"message": "alice secret"}, headers=alice)).json()
    cid = secret["conversation_id"]

    # Bob sees nothing and gets 404 (not 403) so ids can't be probed.
    assert (await client.get("/conversations", headers=bob)).json()["total"] == 0
    assert (await client.get(f"/conversations/{cid}", headers=bob)).status_code == 404
    assert (await client.patch(f"/conversations/{cid}", json={"title": "x"}, headers=bob)).status_code == 404
    assert (await client.delete(f"/conversations/{cid}", headers=bob)).status_code == 404

    # Bob can't post into Alice's conversation, and the LLM never sees her history.
    calls_before = len(llm.calls)
    response = await client.post("/chat", json={"message": "hi", "conversation_id": cid}, headers=bob)
    assert response.status_code == 404
    assert len(llm.calls) == calls_before

    # Alice's conversation is untouched.
    detail = (await client.get(f"/conversations/{cid}", headers=alice)).json()
    assert detail["message_count"] == 2
    assert detail["title"] == "alice secret"
