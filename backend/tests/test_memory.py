"""Personal memory: intentional saving, recall in chat, semantic search, user control, isolation."""

from __future__ import annotations

from dataclasses import dataclass, field

import pytest

from app.llm import ChatTurn, LLMResponse
from app.services.memory_policy import _fallback, _parse, is_save_request
from tests.conftest import bearer, register


@pytest.mark.parametrize(
    ("message", "save"),
    [
        ("Remember that I need to finish my AI project tomorrow.", True),
        ("remember my sister's birthday is on 4 March", True),
        ("Don't forget I'm allergic to peanuts", True),
        ("Please note that I prefer morning meetings", True),
        ("What did I ask you to remember?", False),
        ("Do you remember my project deadline?", False),
        ("I can't remember where I parked", False),
        ("I remember when we met", False),
        ("Plan my day", False),
        ("OrbitAI, don't forget that I take the 8:15 train", True),
        ("Can you remember that my passport expires in May?", True),
        ("Can you remember what I told you yesterday?", False),
        ("I want you to remember my coffee order: flat white", True),
        ("Thanks. Also remember to buy milk", True),
        ("Remind me to call Priya at 5, and remember my sister's birthday is on 4 March", True),
        ("Book the room and then remember to tell Meera", True),
        ("I went there and I can't remember the name", False),
    ],
)
def test_memory_policy_saves_only_on_explicit_requests(message, save):
    assert is_save_request(message) is save


def test_extraction_parsing_and_fallback():
    drafts = _parse('Sure! {"memories": [{"content": "Finish the AI project by Saturday 19 December 2026.", "kind": "goal"}, {"content": "x", "kind": "weird"}]}')
    assert drafts[0].content.startswith("Finish the AI project") and drafts[0].kind == "goal"
    assert drafts[1].kind == "note"  # unknown kinds become notes
    assert _parse("no json here") is None
    assert _fallback("Remember that my locker code is 4412")[0].content == "My locker code is 4412"


@dataclass
class ScriptedLLM:
    """Extraction calls get JSON; chat calls echo, so tests can inspect prompts."""

    name: str = "scripted"
    calls: list[tuple[str, list[ChatTurn]]] = field(default_factory=list)

    async def generate(self, *, system_prompt: str, turns):
        self.calls.append((system_prompt, list(turns)))
        if system_prompt.startswith("You turn a user's request to remember"):
            return LLMResponse('{"memories": [{"content": "Finish the AI project by Saturday 19 December 2026.", "kind": "goal"}]}', "scripted")
        return LLMResponse(f"Echo: {turns[-1].content}", "scripted")


@pytest.fixture
def scripted(app):
    llm = ScriptedLLM()
    app.state.llm = llm
    return llm


async def test_remember_then_recall_in_a_new_conversation(client, scripted):
    headers = bearer(await register(client))

    saved = await client.post("/chat", json={"message": "Remember that I need to finish my AI project tomorrow."}, headers=headers)
    assert saved.status_code == 200
    body = saved.json()
    assert [m["content"] for m in body["saved_memories"]] == ["Finish the AI project by Saturday 19 December 2026."]
    assert "Confirm briefly what you saved" in scripted.calls[-1][0]

    # A brand-new conversation still knows it.
    recall = await client.post("/chat", json={"message": "What did I ask you to remember?"}, headers=headers)
    assert recall.json()["saved_memories"] == []  # a question never saves
    system_prompt = scripted.calls[-1][0]
    assert "What you remember about the user" in system_prompt
    assert "Finish the AI project by Saturday 19 December 2026." in system_prompt

    listed = (await client.get("/memories", headers=headers)).json()
    assert listed["total"] == 1 and listed["items"][0]["kind"] == "goal"


async def test_chat_without_memories_says_so(client, scripted):
    headers = bearer(await register(client))
    await client.post("/chat", json={"message": "hello"}, headers=headers)
    assert "You don't have any saved memories" in scripted.calls[-1][0]
    assert (await client.get("/memories", headers=headers)).json()["total"] == 0  # chat alone stores nothing


async def test_voice_turn_saves_memories_too(client, scripted):
    headers = bearer(await register(client))
    response = await client.post("/voice/turn", files={"audio": ("s.wav", b"RIFF" + b"\x00" * 200, "audio/wav")}, headers=headers)
    assert response.status_code == 200
    assert len(response.json()["saved_memories"]) == 1


async def test_saying_it_twice_does_not_duplicate(client, scripted):
    headers = bearer(await register(client))
    for _ in range(2):
        await client.post("/chat", json={"message": "Remember that I need to finish my AI project tomorrow."}, headers=headers)
    assert (await client.get("/memories", headers=headers)).json()["total"] == 1


async def test_semantic_search_ranks_by_meaning(client):
    headers = bearer(await register(client))
    for content in ["My sister Priya's birthday is on 4 March", "I prefer morning meetings", "Locker code is 4412"]:
        assert (await client.post("/memories", json={"content": content}, headers=headers)).status_code == 201

    found = (await client.get("/memories", params={"query": "when is priya birthday"}, headers=headers)).json()
    assert found["items"][0]["content"].startswith("My sister Priya")
    assert found["items"][0]["score"] > 0.3
    assert all("Locker" not in m["content"] for m in found["items"])


async def test_user_can_edit_pin_and_delete(client):
    headers = bearer(await register(client))
    memory = (await client.post("/memories", json={"content": "Gym on Tuesdays", "kind": "event"}, headers=headers)).json()
    mid = memory["id"]

    edited = await client.patch(f"/memories/{mid}", json={"content": "Gym on Tuesdays and Fridays", "pinned": True}, headers=headers)
    assert edited.json()["content"] == "Gym on Tuesdays and Fridays" and edited.json()["pinned"] is True
    found = (await client.get("/memories", params={"query": "gym fridays"}, headers=headers)).json()
    assert found["items"] and found["items"][0]["id"] == mid  # re-embedded after edit

    assert (await client.delete(f"/memories/{mid}", headers=headers)).status_code == 204
    assert (await client.get("/memories", headers=headers)).json()["total"] == 0


async def test_delete_all_needs_confirmation(client):
    headers = bearer(await register(client))
    await client.post("/memories", json={"content": "a fact"}, headers=headers)
    assert (await client.delete("/memories", headers=headers)).status_code == 400
    assert (await client.delete("/memories", params={"confirm": "true"}, headers=headers)).json() == {"deleted": 1}


async def test_memories_are_private(client, scripted):
    alice = bearer(await register(client, email="alice@example.com"))
    bob = bearer(await register(client, email="bob@example.com"))
    memory = (await client.post("/memories", json={"content": "Alice's bank PIN hint is the dog's name"}, headers=alice)).json()

    assert (await client.get("/memories", headers=bob)).json()["total"] == 0
    assert (await client.get("/memories", params={"query": "bank PIN dog"}, headers=bob)).json()["items"] == []
    assert (await client.patch(f"/memories/{memory['id']}", json={"pinned": True}, headers=bob)).status_code == 404
    assert (await client.delete(f"/memories/{memory['id']}", headers=bob)).status_code == 404

    await client.post("/chat", json={"message": "what do you know about me?"}, headers=bob)
    assert "bank PIN" not in scripted.calls[-1][0]  # never recalled into another user's prompt


async def test_memory_validation(client):
    headers = bearer(await register(client))
    assert (await client.post("/memories", json={"content": "   "}, headers=headers)).status_code == 422
    assert (await client.post("/memories", json={"content": "x", "kind": "secret"}, headers=headers)).status_code == 422
    assert (await client.post("/memories", json={"content": "x", "importance": 9}, headers=headers)).status_code == 422
