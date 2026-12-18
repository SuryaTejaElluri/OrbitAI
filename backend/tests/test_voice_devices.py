"""Voice turns (audio -> transcript -> spoken-style reply) and device registration."""

from __future__ import annotations

from app.speech import UnconfiguredSpeechToText
from tests.conftest import bearer, register

WAV = b"RIFF" + b"\x00" * 200  # content doesn't matter to the fake transcriber


def audio(data: bytes = WAV, content_type: str = "audio/wav"):
    return {"audio": ("speech.wav", data, content_type)}


async def test_voice_turn_transcribes_and_answers_in_voice_style(client, llm, stt):
    headers = bearer(await register(client, display_name="Ada"))
    response = await client.post("/voice/turn", files=audio(), headers=headers)
    assert response.status_code == 200, response.text
    body = response.json()

    assert body["transcript"] == "Remember that I need to finish my AI project tomorrow."
    assert body["user_message"]["content"] == body["transcript"]
    assert body["user_message"]["channel"] == "voice"
    assert body["assistant_message"]["content"].startswith("Echo:")
    system_prompt, _ = llm.calls[-1]
    assert "earbuds" in system_prompt  # short, speakable reply style
    assert stt.calls[-1] == (len(WAV), "speech.wav", "audio/wav")


async def test_voice_turn_continues_a_conversation(client, llm):
    headers = bearer(await register(client))
    first = (await client.post("/voice/turn", files=audio(), headers=headers)).json()
    second = await client.post(
        "/voice/turn", files=audio(), data={"conversation_id": first["conversation_id"]}, headers=headers
    )
    assert second.status_code == 200
    assert second.json()["conversation_id"] == first["conversation_id"]
    _, turns = llm.calls[-1]
    assert len(turns) == 3  # previous user + assistant + new


async def test_transcribe_only(client):
    headers = bearer(await register(client))
    response = await client.post("/voice/transcribe", files=audio(content_type="audio/mp4"), headers=headers)
    assert response.status_code == 200
    assert response.json() == {"text": "Remember that I need to finish my AI project tomorrow."}


async def test_voice_rejects_bad_input(client, stt, app, settings):
    headers = bearer(await register(client))

    unsupported = await client.post("/voice/turn", files=audio(content_type="image/png"), headers=headers)
    assert unsupported.status_code == 415

    app.state.settings = settings.model_copy(update={"voice_max_bytes": 1024})
    too_big = await client.post("/voice/turn", files=audio(b"x" * 2048), headers=headers)
    assert too_big.status_code == 413
    app.state.settings = settings

    tiny = await client.post("/voice/turn", files=audio(b"x" * 10), headers=headers)
    assert tiny.status_code == 422
    assert tiny.json()["error"]["code"] == "no_speech"

    stt.text = "   "
    silent = await client.post("/voice/turn", files=audio(), headers=headers)
    assert silent.json()["error"]["code"] == "no_speech"

    stt.text, stt.fail = "hi", True
    failing = await client.post("/voice/turn", files=audio(), headers=headers)
    assert failing.status_code == 502
    assert failing.json()["error"]["code"] == "stt_unavailable"

    assert (await client.post("/voice/turn", files=audio())).status_code == 401
    assert (await client.get("/conversations", headers=headers)).json()["total"] == 0  # nothing stored


async def test_voice_without_speech_provider_is_503(client, app):
    app.state.stt = UnconfiguredSpeechToText()
    headers = bearer(await register(client))
    response = await client.post("/voice/turn", files=audio(), headers=headers)
    assert response.status_code == 503
    assert response.json()["error"]["code"] == "stt_not_configured"


async def test_voice_turn_cannot_write_into_another_users_conversation(client):
    alice = bearer(await register(client, email="alice@example.com"))
    bob = bearer(await register(client, email="bob@example.com"))
    cid = (await client.post("/voice/turn", files=audio(), headers=alice)).json()["conversation_id"]
    response = await client.post("/voice/turn", files=audio(), data={"conversation_id": cid}, headers=bob)
    assert response.status_code == 404


# --- devices -----------------------------------------------------------------------------------

DEVICE = {"installation_id": "inst-1234abcd", "name": "OnePlus 12", "platform": "android", "app_version": "0.2.0"}


async def test_device_registration_is_idempotent(client):
    headers = bearer(await register(client))
    first = await client.post("/devices", json=DEVICE, headers=headers)
    assert first.status_code == 200
    again = await client.post("/devices", json={**DEVICE, "name": "OnePlus 12 (renamed)", "push_token": "fcm-token"}, headers=headers)
    assert again.json()["id"] == first.json()["id"]
    assert again.json()["has_push"] is True
    assert "push_token" not in again.json()  # never echoed back

    listed = (await client.get("/devices", headers=headers)).json()
    assert [d["name"] for d in listed] == ["OnePlus 12 (renamed)"]


async def test_devices_are_private_and_deletable(client):
    alice = bearer(await register(client, email="alice@example.com"))
    bob = bearer(await register(client, email="bob@example.com"))
    device_id = (await client.post("/devices", json=DEVICE, headers=alice)).json()["id"]

    assert (await client.get("/devices", headers=bob)).json() == []
    assert (await client.delete(f"/devices/{device_id}", headers=bob)).status_code == 404
    assert (await client.delete(f"/devices/{device_id}", headers=alice)).status_code == 204
    assert (await client.get("/devices", headers=alice)).json() == []


async def test_device_validation(client):
    headers = bearer(await register(client))
    bad = await client.post("/devices", json={**DEVICE, "platform": "toaster"}, headers=headers)
    assert bad.status_code == 422
    bad_id = await client.post("/devices", json={**DEVICE, "installation_id": "../../etc"}, headers=headers)
    assert bad_id.status_code == 422
