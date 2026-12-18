"""Phase 5: device actions (open apps, calls), call reminders, live sync hub, devices online,
Word / scanned-PDF documents, and row-level security on PostgreSQL."""

from __future__ import annotations

import io
import uuid
import zipfile

import pytest
from fastapi.testclient import TestClient

from app.db.base import Base
from app.main import create_app
from app.realtime import topics_for
from tests.conftest import POSTGRES_TEST_URL, bearer, register
from tests.test_phase34 import ScriptedAgentLLM

PHONE = {"X-Orbit-Client": "android", "X-Orbit-Capabilities": "open_app,phone_call"}


@pytest.fixture
def agent(app):
    def use(script):
        llm = ScriptedAgentLLM(script=list(script))
        app.state.llm = llm
        return llm

    return use


async def user_id(client, headers) -> uuid.UUID:
    return uuid.UUID((await client.get("/auth/me", headers=headers)).json()["id"])


def compact(actions: list[dict]) -> list[dict]:
    """Device actions without their unset optional fields."""
    return [{k: v for k, v in a.items() if v is not None} for a in actions]


def drain(conn) -> list[dict]:
    events = []
    while not conn.queue.empty():
        events.append(conn.queue.get_nowait())
    return events


# ---- device actions --------------------------------------------------------------------------


async def test_open_app_from_the_phone_returns_a_device_action(client, agent):
    llm = agent([[("open_app", {"app_name": "YouTube"})], "Opening YouTube."])
    headers = {**bearer(await register(client)), **PHONE}
    body = (await client.post("/chat", json={"message": "Open YouTube", "channel": "voice"}, headers=headers)).json()
    assert compact(body["device_actions"]) == [{"type": "open_app", "target": "YouTube"}]
    assert body["actions"] == [{"tool": "open_app", "agent": "device", "status": "success", "summary": "Open YouTube"}]
    assert "their Android phone" in llm.seen_instructions[0]


async def test_open_app_needs_the_phone_app_or_the_laptop_companion(client, agent, app):
    headers = {**bearer(await register(client)), "X-Orbit-Client": "web"}
    llm = agent([[("open_app", {"app_name": "Notepad"})], "Your laptop companion isn't running."])
    body = (await client.post("/chat", json={"message": "Open Notepad"}, headers=headers)).json()
    assert compact(body["device_actions"]) == []
    assert "companion isn't running" in llm.seen_items[1][-1]["output"]

    # With the Windows companion connected, the command reaches it (and only it).
    uid = await user_id(client, headers)
    laptop = app.state.hub.connect(uid, "windows", "laptop-1")
    phone = app.state.hub.connect(uid, "android", "phone-1")
    agent([[("open_app", {"app_name": "Notepad"})], "Opening Notepad on your laptop."])
    await client.post("/chat", json={"message": "Open Notepad"}, headers=headers)
    commands = [e for e in drain(laptop) if e["type"] == "command"]
    assert commands and commands[0]["action"] == "open_app" and commands[0]["target"] == "Notepad"
    assert not [e for e in drain(phone) if e["type"] == "command"]


async def test_call_contact_only_from_the_phone(client, agent):
    headers = bearer(await register(client))
    agent([[("call_contact", {"contact_name": "Priya"})], "Calling Priya."])
    body = (await client.post("/chat", json={"message": "Call Priya"}, headers={**headers, **PHONE})).json()
    assert compact(body["device_actions"]) == [{"type": "call", "target": "Priya"}]
    assert body["pending_approvals"] == []  # the phone's cancel countdown is the confirmation

    llm = agent([[("call_contact", {"contact_name": "Priya"})], "I can only call from your phone."])
    body = (await client.post("/chat", json={"message": "Call Priya"}, headers=headers)).json()
    assert compact(body["device_actions"]) == [] and "only be placed" in llm.seen_items[1][-1]["output"]


async def test_voice_turn_carries_device_actions(client, agent):
    headers = {**bearer(await register(client)), **PHONE}
    agent([[("open_app", {"app_name": "Spotify"})], "Opening Spotify."])
    response = await client.post("/voice/turn", files={"audio": ("speech.wav", b"RIFF" + b"\0" * 200, "audio/wav")}, headers=headers)
    assert response.status_code == 200, response.text
    assert compact(response.json()["device_actions"]) == [{"type": "open_app", "target": "Spotify"}]


# ---- call reminders ---------------------------------------------------------------------------


async def test_scheduled_call_becomes_a_task_with_a_call_action(client, agent):
    headers = {**bearer(await register(client)), "X-Orbit-Timezone": "Asia/Kolkata"}
    agent([[("create_task", {"title": "Call Priya", "due_at": "2026-12-19T17:00", "call_contact": "Priya"})], "I'll remind you at 5."])
    await client.post("/chat", json={"message": "Remind me to call Priya tomorrow at 5 pm"}, headers=headers)
    task = (await client.get("/tasks", headers=headers)).json()[0]
    assert task["action"] == {"type": "call", "contact": "Priya"} and task["remind_at"]

    manual = await client.post("/tasks", json={"title": "Call mum", "action": {"type": "call", "contact": "Mum"}}, headers=headers)
    assert manual.status_code == 201 and manual.json()["action"] == {"type": "call", "contact": "Mum"}
    cleared = await client.patch(f"/tasks/{manual.json()['id']}", json={"action": None}, headers=headers)
    assert cleared.json()["action"] is None
    bad = await client.post("/tasks", json={"title": "x", "action": {"type": "email", "contact": "Mum"}}, headers=headers)
    assert bad.status_code == 422


# ---- live sync ----------------------------------------------------------------------------------


def test_topics_for_paths():
    assert topics_for("/api/v1/tasks/123") == ["tasks"]
    assert "tasks" in topics_for("/api/v1/voice/turn") and "conversations" in topics_for("/api/v1/chat")
    assert topics_for("/api/v1/auth/login") == [] and topics_for("/api/v1/tasksX") == []


async def test_changes_notify_only_the_owners_devices(client, app):
    ada = bearer(await register(client))
    bob = bearer(await register(client, email="bob@example.com"))
    hub = app.state.hub
    ada_laptop = hub.connect(await user_id(client, ada), "web", "ada-laptop")
    bob_phone = hub.connect(await user_id(client, bob), "android", "bob-phone")

    await client.post("/tasks", json={"title": "Buy flowers"}, headers={**ada, "X-Orbit-Installation": "ada-phone"})
    assert drain(ada_laptop) == [{"type": "changed", "topics": ["tasks"], "source": "ada-phone"}]
    assert drain(bob_phone) == []

    await client.get("/tasks", headers=ada)  # reads don't notify
    await client.post("/tasks", json={"title": ""}, headers=ada)  # failed writes don't either
    assert drain(ada_laptop) == []


async def test_devices_show_which_are_online(client, app):
    headers = bearer(await register(client))
    for installation, platform in (("phone-12345", "android"), ("laptop-12345", "windows")):
        await client.post("/devices", json={"installation_id": installation, "name": platform, "platform": platform}, headers=headers)
    app.state.hub.connect(await user_id(client, headers), "windows", "laptop-12345")
    devices = {d["platform"]: d["online"] for d in (await client.get("/devices", headers=headers)).json()}
    assert devices == {"android": False, "windows": True}


def test_events_websocket_authenticates_in_the_first_message(settings, llm, stt):
    from app.embeddings import HashingEmbedder

    app = create_app(settings, llm=llm, stt=stt, embedder=HashingEmbedder())
    with TestClient(app) as tc:

        async def create_tables():
            async with app.state.engine.begin() as conn:
                await conn.run_sync(Base.metadata.create_all)

        tc.portal.call(create_tables)
        tokens = tc.post("/api/v1/auth/register", json={"email": "ws@example.com", "password": "correct-horse-battery"}).json()

        with tc.websocket_connect("/api/v1/events") as ws:  # wrong token: closed
            ws.send_json({"type": "auth", "token": "nope"})
            with pytest.raises(Exception):
                ws.receive_json()

        with tc.websocket_connect("/api/v1/events") as ws:
            ws.send_json({"type": "auth", "token": tokens["access_token"], "platform": "web", "installation_id": "web-1"})
            assert ws.receive_json() == {"type": "ready"}
            tc.post("/api/v1/tasks", json={"title": "From the phone"}, headers=bearer(tokens) | {"X-Orbit-Installation": "phone-1"})
            event = ws.receive_json()
            while event["topics"] == ["devices"]:  # its own "came online" hint may arrive first
                event = ws.receive_json()
            assert event == {"type": "changed", "topics": ["tasks"], "source": "phone-1"}
            ws.send_json({"type": "ping"})
            assert ws.receive_json() == {"type": "pong"}


# ---- documents: Word and scanned PDFs ------------------------------------------------------------


def make_docx(*paragraphs: str) -> bytes:
    ns = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    body = "".join(f"<w:p><w:r><w:t>{p}</w:t></w:r></w:p>" for p in paragraphs)
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w") as z:
        z.writestr("word/document.xml", f'<?xml version="1.0"?><w:document xmlns:w="{ns}"><w:body>{body}</w:body></w:document>')
    return buffer.getvalue()


def make_scanned_pdf() -> bytes:
    from PIL import Image, ImageDraw

    page = Image.new("RGB", (800, 1000), "white")
    ImageDraw.Draw(page).text((60, 60), "Lease ends 31 March 2027", fill="black")
    buffer = io.BytesIO()
    page.save(buffer, "PDF")
    return buffer.getvalue()


async def test_word_documents_are_indexed(client):
    headers = bearer(await register(client))
    data = make_docx("Atlas budget", "The Atlas budget is 4 lakh rupees, owned by Meera.")
    up = await client.post("/documents", files={"file": ("atlas.docx", data, "application/octet-stream")}, headers=headers)
    assert up.status_code == 201, up.text
    hits = (await client.post("/documents/search", json={"query": "Atlas budget"}, headers=headers)).json()
    assert hits and "4 lakh" in hits[0]["content"]
    broken = await client.post("/documents", files={"file": ("bad.docx", b"not a zip", "application/octet-stream")}, headers=headers)
    assert broken.status_code == 422


class OcrLLM:
    name = "ocr-fake"

    def __init__(self) -> None:
        self.pages: list[bytes] = []

    async def generate(self, *, system_prompt, turns):
        raise AssertionError

    async def read_images(self, images: list[bytes]) -> str:
        self.pages.extend(images)
        return "Lease agreement. The lease ends on 31 March 2027."


async def test_scanned_pdfs_are_read_with_ocr(client, app):
    headers = bearer(await register(client))
    pdf = make_scanned_pdf()
    # Without a text-recognition provider the user gets a clear message.
    no_ocr = await client.post("/documents", files={"file": ("lease.pdf", pdf, "application/pdf")}, headers=headers)
    assert no_ocr.status_code == 422 and "scanned" in no_ocr.json()["error"]["message"]

    ocr = OcrLLM()
    app.state.llm = ocr
    up = await client.post("/documents", files={"file": ("lease.pdf", pdf, "application/pdf")}, headers=headers)
    assert up.status_code == 201, up.text
    assert len(ocr.pages) == 1 and ocr.pages[0][:2] == b"\xff\xd8"  # one page sent, as JPEG
    hits = (await client.post("/documents/search", json={"query": "when does the lease end"}, headers=headers)).json()
    assert hits and "31 March 2027" in hits[0]["content"]


# ---- row-level security (PostgreSQL only) -------------------------------------------------------


@pytest.mark.skipif(not POSTGRES_TEST_URL, reason="row-level security exists only on PostgreSQL")
async def test_database_blocks_other_users_rows_even_without_a_filter(client, app):
    from sqlalchemy import select, text

    from app.db.rls import bind_user
    from app.models import Task

    ada = bearer(await register(client))
    bob = bearer(await register(client, email="bob@example.com"))
    await client.post("/tasks", json={"title": "Ada's task"}, headers=ada)
    await client.post("/tasks", json={"title": "Bob's task"}, headers=bob)
    ada_id = await user_id(client, ada)

    async with app.state.sessionmaker() as db:
        await db.execute(text("SELECT 1"))
        await bind_user(db, ada_id)
        titles = (await db.scalars(select(Task.title))).all()  # deliberately no user filter
        assert titles == ["Ada's task"]
        await db.commit()  # a new transaction stays scoped too
        assert (await db.scalars(select(Task.title))).all() == ["Ada's task"]
        bob_id = await user_id(client, bob)
        db.add(Task(user_id=bob_id, title="Sneaky", status="todo", priority="medium", source="manual"))
        with pytest.raises(Exception):
            await db.commit()  # writing another user's row is refused by the database
