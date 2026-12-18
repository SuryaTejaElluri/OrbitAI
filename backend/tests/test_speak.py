"""Natural voice: POST /voice/speak streams raw PCM, fails cleanly before streaming starts."""

from __future__ import annotations

from app.speech.tts import TtsError, UnconfiguredTextToSpeech
from tests.conftest import bearer, register


async def test_speak_streams_pcm(client, app):
    headers = bearer(await register(client))
    response = await client.post("/voice/speak", json={"text": "  Hello   there  ", "voice": "Nova"}, headers=headers)
    assert response.status_code == 200
    assert response.headers["content-type"] == "audio/pcm"
    assert response.headers["X-Audio-Sample-Rate"] == "24000"
    assert len(response.content) == 3 * 960
    assert app.state.tts.calls[-1] == ("Hello there", "nova")


async def test_speak_uses_default_voice_and_validates(client, app):
    headers = bearer(await register(client))
    assert (await client.post("/voice/speak", json={"text": "hi"}, headers=headers)).status_code == 200
    assert app.state.tts.calls[-1][1] == "coral"

    assert (await client.post("/voice/speak", json={"text": "hi", "voice": "robot"}, headers=headers)).json()["error"]["code"] == "unknown_voice"
    assert (await client.post("/voice/speak", json={"text": ""}, headers=headers)).status_code == 422
    assert (await client.post("/voice/speak", json={"text": "x" * 4001}, headers=headers)).status_code == 422
    assert (await client.post("/voice/speak", json={"text": "hi"})).status_code == 401


async def test_speak_failure_is_a_json_error_not_a_broken_stream(client, app):
    headers = bearer(await register(client))
    app.state.tts = UnconfiguredTextToSpeech()
    response = await client.post("/voice/speak", json={"text": "hi"}, headers=headers)
    assert response.status_code == 502
    assert response.json()["error"]["code"] == "tts_unavailable"


async def test_speak_mid_stream_failure_just_ends(client, app):
    class Flaky:
        name = "flaky"

        async def stream(self, text, voice):
            yield b"\x01\x00" * 100
            raise TtsError("dropped")

    app.state.tts = Flaky()
    headers = bearer(await register(client))
    response = await client.post("/voice/speak", json={"text": "hi"}, headers=headers)
    assert response.status_code == 200
    assert len(response.content) == 200  # what arrived before the failure
