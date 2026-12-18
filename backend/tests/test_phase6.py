"""Phase 6: OrbitAI acts in the user's apps: messaging, media, navigation, phone settings, and the
step-by-step phone agent with its safety rules."""

from __future__ import annotations

import pytest

from app.agents import phone_agent
from app.agents.phone_agent import Element, normalize
from tests.conftest import bearer, register
from tests.test_phase34 import ScriptedAgentLLM
from tests.test_phase5 import compact

PHONE = {"X-Orbit-Client": "android", "X-Orbit-Capabilities": "open_app,phone_call,messaging,media,phone_agent"}


@pytest.fixture
def agent(app):
    def use(script):
        llm = ScriptedAgentLLM(script=list(script))
        app.state.llm = llm
        return llm

    return use


async def test_whatsapp_message_goes_to_the_phone_for_confirmation(client, agent):
    headers = {**bearer(await register(client)), **PHONE}
    llm = agent([[("send_message", {"contact_name": "Priya", "text": "Hi, what are you doing?", "app": "whatsapp"})], "Ready: say yes to send."])
    body = (await client.post("/chat", json={"message": "WhatsApp Priya: Hi, what are you doing?", "channel": "voice"}, headers=headers)).json()
    assert compact(body["device_actions"]) == [{"type": "send_message", "target": "Priya", "app": "whatsapp", "text": "Hi, what are you doing?"}]
    assert "only after" in llm.seen_items[1][-1]["output"]  # the model is told it isn't sent yet
    assert body["actions"][0]["agent"] == "device" and body["pending_approvals"] == []


async def test_media_navigation_settings_and_phone_tasks(client, agent):
    headers = {**bearer(await register(client)), **PHONE}
    agent([[("play_media", {"query": "lo-fi beats", "app": "youtube"}), ("navigate", {"destination": "the office", "mode": "driving"}),
            ("phone_setting", {"setting": "alarm", "value": "06:30"}), ("phone_task", {"goal": "add AA batteries to my Amazon cart", "app": "Amazon"})],
           "On it."])
    body = (await client.post("/chat", json={"message": "do these things"}, headers=headers)).json()
    assert [(a["type"], a["target"]) for a in body["device_actions"]] == [
        ("play_media", "lo-fi beats"), ("navigate", "the office"), ("phone_setting", "alarm"), ("phone_task", "add AA batteries to my Amazon cart"),
    ]


async def test_app_actions_need_the_phone_app(client, agent):
    headers = {**bearer(await register(client)), "X-Orbit-Client": "web"}
    llm = agent([[("send_message", {"contact_name": "Priya", "text": "hi"})], "Only from your phone."])
    body = (await client.post("/chat", json={"message": "message Priya hi"}, headers=headers)).json()
    assert body["device_actions"] == [] and "only works" in llm.seen_items[1][-1]["output"]


# ---- phone agent safety rules -------------------------------------------------------------------

SCREEN = [Element(1, "edit", "Type a message", ["editable"]), Element(2, "button", "Send", ["clickable"]), Element(3, "text", "Priya Sharma", [])]


def test_tapping_send_without_approval_becomes_a_question():
    out = normalize({"action": "tap", "element": 2, "text": None, "direction": None, "message": "Sending"}, SCREEN, approved=None)
    assert out["action"] == "confirm" and "Send" in out["message"]
    approved = normalize({"action": "tap", "element": 2, "text": None, "direction": None, "message": "Sending"}, SCREEN, approved="Send 'hi' to Priya?")
    assert approved["action"] == "tap" and approved["element"] == 2


def test_unknown_elements_and_actions_are_safe():
    assert normalize({"action": "tap", "element": 99, "message": ""}, SCREEN, None)["action"] == "wait"
    assert normalize({"action": "rm -rf", "message": ""}, SCREEN, None)["action"] == "fail"
    assert normalize({"action": "type", "element": 1, "text": "hi", "direction": None, "message": ""}, SCREEN, None)["action"] == "type"


def test_payment_and_password_apps_are_blocked():
    assert phone_agent.is_blocked("com.google.android.apps.nbu.paisa.user")
    assert phone_agent.is_blocked("com.phonepe.app") and phone_agent.is_blocked("com.x8bit.bitwarden")
    assert not phone_agent.is_blocked("com.whatsapp") and not phone_agent.is_blocked("com.google.android.youtube")


class StructuredLLM:
    name = "structured-fake"

    def __init__(self, replies: list[dict]) -> None:
        self.replies = replies
        self.inputs: list[str] = []

    async def generate(self, *, system_prompt, turns):
        raise AssertionError

    async def structured(self, *, instructions, input_text, name, schema):
        self.inputs.append(instructions + "\n" + input_text)
        return self.replies.pop(0)


def act(action, element=None, text=None, message=""):
    return {"action": action, "element": element, "text": text, "direction": None, "message": message}


async def test_phone_agent_steps_ask_before_sending_and_are_audited(client, app):
    headers = bearer(await register(client))
    llm = StructuredLLM([act("type", 1, "Hi, what are you doing?"), act("tap", 2, message="Send it"), act("tap", 2), act("done", message="Sent to Priya.")])
    app.state.llm = llm
    screen = [{"id": e.id, "role": e.role, "label": e.label, "flags": e.flags} for e in SCREEN]
    goal = "Send Priya 'Hi, what are you doing?' on WhatsApp"

    first = (await client.post("/phone-agent/step", json={"goal": goal, "package": "com.whatsapp", "screen": screen}, headers=headers)).json()
    assert first["action"] == "type" and first["text"] == "Hi, what are you doing?"
    run = first["run_id"]
    # Screen text is presented as data, and the goal comes from the user.
    assert "untrusted content" in llm.inputs[0] and '[2] button "Send"' in llm.inputs[0]

    second = (await client.post("/phone-agent/step", json={"goal": goal, "run_id": run, "package": "com.whatsapp", "screen": screen, "history": ["typed"]}, headers=headers)).json()
    assert second["action"] == "confirm"  # the model tried to tap Send without asking

    third = (await client.post("/phone-agent/step", json={"goal": goal, "run_id": run, "package": "com.whatsapp", "screen": screen,
                                                         "history": ["typed", "asked"], "approved": "Send 'Hi' to Priya?"}, headers=headers)).json()
    assert third["action"] == "tap" and third["element"] == 2
    last = (await client.post("/phone-agent/step", json={"goal": goal, "run_id": run, "package": "com.whatsapp", "screen": screen}, headers=headers)).json()
    assert last["action"] == "done" and last["message"] == "Sent to Priya."

    runs = (await client.get("/agent-runs", headers=headers)).json()
    assert runs[0]["status"] == "completed" and runs[0]["agents"] == ["device"]
    statuses = [t["status"] for t in runs[0]["tools"]]
    assert "awaiting_approval" in statuses and len(statuses) == 4

    other = bearer(await register(client, email="other@example.com"))
    stolen = await client.post("/phone-agent/step", json={"goal": goal, "run_id": run, "screen": screen}, headers=other)
    assert stolen.status_code == 404


async def test_phone_agent_refuses_payment_apps_and_reports_stops(client, app):
    headers = bearer(await register(client))
    app.state.llm = StructuredLLM([])
    out = (await client.post("/phone-agent/step", json={"goal": "pay Ravi 500", "package": "com.phonepe.app", "screen": []}, headers=headers)).json()
    assert out["action"] == "fail" and "payment" in out["message"]

    app.state.llm = StructuredLLM([act("wait")])
    started = (await client.post("/phone-agent/step", json={"goal": "find a recipe", "package": "com.android.chrome", "screen": []}, headers=headers)).json()
    stopped = await client.post("/phone-agent/step", json={"goal": "find a recipe", "run_id": started["run_id"], "outcome": "stopped"}, headers=headers)
    assert stopped.status_code == 200
    runs = (await client.get("/agent-runs", headers=headers)).json()
    assert runs[0]["status"] == "stopped"
