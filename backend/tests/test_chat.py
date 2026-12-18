from __future__ import annotations

from tests.conftest import bearer, register


async def test_chat_creates_conversation_and_stores_messages(client, llm):
    headers = bearer(await register(client, display_name="Ada"))
    response = await client.post("/chat", json={"message": "  Hello OrbitAI  "}, headers=headers)
    assert response.status_code == 200, response.text
    body = response.json()
    assert body["user_message"]["content"] == "Hello OrbitAI"
    assert body["assistant_message"]["content"] == "Echo: Hello OrbitAI"
    assert body["assistant_message"]["role"] == "assistant"

    system_prompt, turns = llm.calls[-1]
    assert "Ada" in system_prompt
    assert [t.content for t in turns] == ["Hello OrbitAI"]

    detail = await client.get(f"/conversations/{body['conversation_id']}", headers=headers)
    assert detail.status_code == 200
    data = detail.json()
    assert data["title"] == "Hello OrbitAI"
    assert data["message_count"] == 2
    assert [m["role"] for m in data["messages"]] == ["user", "assistant"]


async def test_follow_up_messages_include_history(client, llm):
    headers = bearer(await register(client))
    first = (await client.post("/chat", json={"message": "one"}, headers=headers)).json()
    cid = first["conversation_id"]
    await client.post("/chat", json={"message": "two", "conversation_id": cid}, headers=headers)

    _, turns = llm.calls[-1]
    assert [(t.role, t.content) for t in turns] == [
        ("user", "one"),
        ("assistant", "Echo: one"),
        ("user", "two"),
    ]


async def test_history_is_limited(client, llm):
    headers = bearer(await register(client))
    cid = (await client.post("/chat", json={"message": "m0"}, headers=headers)).json()["conversation_id"]
    for i in range(1, 5):
        await client.post("/chat", json={"message": f"m{i}", "conversation_id": cid}, headers=headers)

    _, turns = llm.calls[-1]
    # history_messages_limit=4 in tests, plus the new message
    assert len(turns) == 5
    assert turns[-1].content == "m4"
    assert turns[0].content == "m2"


async def test_voice_channel_uses_spoken_style(client, llm):
    headers = bearer(await register(client))
    response = await client.post("/chat", json={"message": "hi", "channel": "voice"}, headers=headers)
    assert response.json()["assistant_message"]["channel"] == "voice"
    system_prompt, _ = llm.calls[-1]
    assert "earbuds" in system_prompt


async def test_chat_validation(client):
    headers = bearer(await register(client))
    for body in ({"message": "   "}, {"message": ""}, {"message": "x" * 8001}, {"message": "hi", "channel": "fax"}):
        response = await client.post("/chat", json=body, headers=headers)
        assert response.status_code == 422, body


async def test_llm_failure_returns_502_and_stores_nothing(client, llm):
    headers = bearer(await register(client))
    llm.fail = True
    response = await client.post("/chat", json={"message": "hello"}, headers=headers)
    assert response.status_code == 502
    assert response.json()["error"]["code"] == "llm_unavailable"
    assert (await client.get("/conversations", headers=headers)).json()["total"] == 0


async def test_unconfigured_gemini_returns_503(client, app):
    from app.llm.fake import UnconfiguredProvider

    app.state.llm = UnconfiguredProvider("gemini", "GEMINI_API_KEY is not set.")
    headers = bearer(await register(client))
    response = await client.post("/chat", json={"message": "hello"}, headers=headers)
    assert response.status_code == 503
    assert response.json()["error"]["code"] == "llm_not_configured"
    assert "GEMINI_API_KEY" not in response.text


async def test_conversation_list_rename_delete(client):
    headers = bearer(await register(client))
    ids = []
    for text in ("first", "second", "third"):
        ids.append((await client.post("/chat", json={"message": text}, headers=headers)).json()["conversation_id"])

    page = (await client.get("/conversations?limit=2", headers=headers)).json()
    assert page["total"] == 3
    assert [c["title"] for c in page["items"]] == ["third", "second"]
    assert page["items"][0]["message_count"] == 2

    renamed = await client.patch(f"/conversations/{ids[0]}", json={"title": "  My   plan "}, headers=headers)
    assert renamed.status_code == 200
    assert renamed.json()["title"] == "My plan"

    assert (await client.delete(f"/conversations/{ids[0]}", headers=headers)).status_code == 204
    assert (await client.get(f"/conversations/{ids[0]}", headers=headers)).status_code == 404
    assert (await client.get("/conversations", headers=headers)).json()["total"] == 2


async def test_long_message_gets_truncated_title(client):
    headers = bearer(await register(client))
    body = (await client.post("/chat", json={"message": "word " * 50}, headers=headers)).json()
    detail = (await client.get(f"/conversations/{body['conversation_id']}", headers=headers)).json()
    assert len(detail["title"]) <= 60
    assert detail["title"].endswith("…")
