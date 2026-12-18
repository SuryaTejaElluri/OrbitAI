"""Phase 3 (documents, suggestions, privacy) and Phase 4 (tasks, agent graph, approvals, audit)."""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from datetime import UTC, datetime
from zoneinfo import ZoneInfo

import pytest

from app.llm import ToolCall, ToolStep
from app.services.document_service import chunk_text
from app.services.task_service import parse_when
from tests.conftest import PASSWORD, bearer, register

# ---- pure helpers -----------------------------------------------------------------------------


def test_parse_when_uses_the_users_time_zone():
    kolkata = ZoneInfo("Asia/Kolkata")
    assert parse_when("2026-12-19T17:00", kolkata) == datetime(2026, 12, 19, 11, 30, tzinfo=UTC)
    assert parse_when("2026-12-19", kolkata) == datetime(2026, 12, 19, 3, 30, tzinfo=UTC)  # 09:00 local
    assert parse_when("2026-12-19T17:00Z", kolkata) == datetime(2026, 12, 19, 17, 0, tzinfo=UTC)
    assert parse_when(None, kolkata) is None


def test_chunking_keeps_everything_with_overlap():
    text = ("Paragraph one about OrbitAI. " * 40 + "\n\n") * 5
    chunks = chunk_text(text, size=400, overlap=80)
    assert all(len(c) <= 400 for c in chunks)
    assert len(chunks) > 5
    assert chunks[0][:50] == text[:50]


# ---- documents ----------------------------------------------------------------------------------


async def test_upload_search_and_delete_documents(client):
    headers = bearer(await register(client))
    notes = "# Project Atlas\n\nThe Atlas launch date is 3 February 2027.\n\nBudget owner: Meera."
    up = await client.post("/documents", files={"file": ("atlas.md", notes.encode(), "text/markdown")}, headers=headers)
    assert up.status_code == 201, up.text
    doc = up.json()
    assert doc["chunk_count"] >= 1 and doc["mime_type"] == "text/markdown"

    hits = (await client.post("/documents/search", json={"query": "atlas launch date"}, headers=headers)).json()
    assert hits and hits[0]["filename"] == "atlas.md" and "3 February 2027" in hits[0]["content"]

    assert (await client.post("/documents", files={"file": ("x.exe", b"MZ", "application/octet-stream")}, headers=headers)).status_code == 415
    assert (await client.post("/documents", files={"file": ("empty.txt", b"   ", "text/plain")}, headers=headers)).status_code == 422

    other = bearer(await register(client, email="other@example.com"))
    assert (await client.post("/documents/search", json={"query": "atlas launch date"}, headers=other)).json() == []
    assert (await client.delete(f"/documents/{doc['id']}", headers=other)).status_code == 404

    assert (await client.delete(f"/documents/{doc['id']}", headers=headers)).status_code == 204
    assert (await client.get("/documents", headers=headers)).json() == []


# ---- tasks API ----------------------------------------------------------------------------------


async def test_tasks_crud(client):
    headers = bearer(await register(client))
    created = await client.post("/tasks", json={"title": "Call Priya", "due_at": "2026-12-19T11:30:00Z", "priority": "high"}, headers=headers)
    assert created.status_code == 201
    task = created.json()
    assert task["status"] == "todo" and task["due_at"].startswith("2026-12-19T11:30")

    done = (await client.patch(f"/tasks/{task['id']}", json={"status": "done"}, headers=headers)).json()
    assert done["status"] == "done" and done["completed_at"]
    assert (await client.get("/tasks", headers=headers)).json() == []
    assert len((await client.get("/tasks", params={"status": "all"}, headers=headers)).json()) == 1

    bad = await client.patch(f"/tasks/{task['id']}", json={"priority": "whenever"}, headers=headers)
    assert bad.status_code == 422
    assert (await client.delete(f"/tasks/{task['id']}", headers=headers)).status_code == 204


# ---- agent graph ---------------------------------------------------------------------------------


@dataclass
class ScriptedAgentLLM:
    """Plays a fixed list of steps: each is a list of (tool, args) calls, or a final text."""

    script: list
    name: str = "scripted-agent"
    seen_instructions: list[str] = field(default_factory=list)
    seen_items: list[list[dict]] = field(default_factory=list)

    async def generate(self, *, system_prompt, turns):  # not used by the agent path
        raise AssertionError("agent path should use tool_step")

    async def tool_step(self, *, instructions, items, tools):
        self.seen_instructions.append(instructions)
        self.seen_items.append(list(items))
        step = self.script.pop(0)
        if isinstance(step, str):
            return ToolStep(text=step, tool_calls=[], items=[{"type": "message", "role": "assistant", "content": step}], model="scripted")
        calls = [ToolCall(call_id=f"c{i}", name=name, arguments=json.dumps(args)) for i, (name, args) in enumerate(step)]
        return ToolStep(text="", tool_calls=calls, items=[{"type": "function_call", "call_id": c.call_id, "name": c.name, "arguments": c.arguments} for c in calls], model="scripted")


@pytest.fixture
def agent(app):
    def use(script):
        llm = ScriptedAgentLLM(script=list(script))
        app.state.llm = llm
        return llm

    return use


async def test_agent_creates_a_task_in_the_users_time_zone(client, agent):
    llm = agent([[("create_task", {"title": "Call Priya", "due_at": "2026-12-19T17:00", "priority": "high"})], "Done, I'll remind you at 5 pm."])
    headers = {**bearer(await register(client)), "X-Orbit-Timezone": "Asia/Kolkata"}

    body = (await client.post("/chat", json={"message": "Remind me to call Priya tomorrow at 5"}, headers=headers)).json()
    assert body["assistant_message"]["content"] == "Done, I'll remind you at 5 pm."
    assert body["actions"] == [{"tool": "create_task", "agent": "task", "status": "success", "summary": "Create task: Call Priya"}]
    assert "(Asia/Kolkata)" in llm.seen_instructions[0]
    # The tool result went back to the model as a function_call_output.
    assert llm.seen_items[1][-1]["type"] == "function_call_output" and "Created [task" in llm.seen_items[1][-1]["output"]

    tasks = (await client.get("/tasks", headers=headers)).json()
    assert tasks[0]["due_at"].startswith("2026-12-19T11:30")  # 17:00 IST
    assert tasks[0]["remind_at"] == tasks[0]["due_at"] and tasks[0]["source"] == "agent"

    runs = (await client.get("/agent-runs", headers=headers)).json()
    assert runs[0]["status"] == "completed" and runs[0]["agents"] == ["context", "task"]
    assert runs[0]["tools"][0]["tool_name"] == "create_task"


async def test_agent_saves_only_explicit_memories_and_suggests_the_rest(client, agent):
    headers = bearer(await register(client))
    agent([[("save_memory", {"content": "Finish the AI project by 19 Dec 2026.", "kind": "goal"})], "Saved."])
    saved = (await client.post("/chat", json={"message": "Remember that I need to finish my AI project tomorrow"}, headers=headers)).json()
    assert [m["content"] for m in saved["saved_memories"]] == ["Finish the AI project by 19 Dec 2026."]

    agent([[("save_memory", {"content": "Prefers dark roast coffee.", "kind": "preference"})], "Nice!"])
    chat = (await client.post("/chat", json={"message": "I love dark roast coffee"}, headers=headers)).json()
    assert chat["saved_memories"] == []
    assert chat["actions"][0]["status"] == "suggested"

    suggestions = (await client.get("/memories/suggestions", headers=headers)).json()
    assert [s["content"] for s in suggestions] == ["Prefers dark roast coffee."]
    accepted = await client.post(f"/memories/suggestions/{suggestions[0]['id']}/accept", headers=headers)
    assert accepted.status_code == 200
    assert (await client.get("/memories", headers=headers)).json()["total"] == 2
    assert (await client.get("/memories/suggestions", headers=headers)).json() == []

    # A suggestion is also settled when the user later asks to remember the same thing.
    agent([[("save_memory", {"content": "Has a cat called Miso.", "kind": "fact"})], "Cute!"])
    await client.post("/chat", json={"message": "My cat is called Miso"}, headers=headers)
    assert len((await client.get("/memories/suggestions", headers=headers)).json()) == 1
    agent([[("save_memory", {"content": "Has a cat called Miso.", "kind": "fact"})], "Saved."])
    await client.post("/chat", json={"message": "Remember that my cat is called Miso"}, headers=headers)
    assert (await client.get("/memories/suggestions", headers=headers)).json() == []


async def test_deleting_needs_approval_then_runs_once(client, agent):
    headers = bearer(await register(client))
    task = (await client.post("/tasks", json={"title": "Old errand"}, headers=headers)).json()

    agent([[("delete_task", {"task_id": task["id"]})], "I need your OK to delete it."])
    body = (await client.post("/chat", json={"message": "delete the old errand"}, headers=headers)).json()
    assert body["actions"][0]["status"] == "awaiting_approval"
    approval = body["pending_approvals"][0]
    assert approval["summary"] == "Delete a task: Old errand" and approval["risk"] == "irreversible"
    assert len((await client.get("/tasks", headers=headers)).json()) == 1  # not deleted yet

    pending = (await client.get("/approvals", headers=headers)).json()
    assert [a["id"] for a in pending] == [approval["id"]]
    other = bearer(await register(client, email="mallory@example.com"))
    assert (await client.post(f"/approvals/{approval['id']}/approve", headers=other)).status_code == 404

    approved = (await client.post(f"/approvals/{approval['id']}/approve", headers=headers)).json()
    assert approved["status"] == "approved" and approved["result_summary"] == "Deleted task: Old errand"
    assert (await client.get("/tasks", headers=headers)).json() == []
    assert (await client.post(f"/approvals/{approval['id']}/approve", headers=headers)).status_code == 409  # only once

    runs = (await client.get("/agent-runs", headers=headers)).json()
    statuses = [t["status"] for t in runs[0]["tools"]]
    assert statuses == ["awaiting_approval", "success"]


async def test_rejected_approval_does_nothing(client, agent):
    headers = bearer(await register(client))
    task = (await client.post("/tasks", json={"title": "Keep me"}, headers=headers)).json()
    agent([[("delete_task", {"task_id": task["id"]})], "Confirm?"])
    approval = (await client.post("/chat", json={"message": "delete keep me"}, headers=headers)).json()["pending_approvals"][0]
    assert (await client.post(f"/approvals/{approval['id']}/reject", headers=headers)).json()["status"] == "rejected"
    assert len((await client.get("/tasks", headers=headers)).json()) == 1


async def test_agent_tool_errors_go_back_to_the_model(client, agent):
    headers = bearer(await register(client))
    llm = agent([[("complete_task", {"task_id": "not-a-uuid"}), ("unknown_tool", {})], "Sorry, I couldn't find that task."])
    body = (await client.post("/chat", json={"message": "finish that task"}, headers=headers)).json()
    outputs = [i["output"] for i in llm.seen_items[1] if i.get("type") == "function_call_output"]
    assert outputs[0].startswith("Error:") and outputs[1].startswith("Error: unknown tool")
    assert body["actions"][0]["status"] == "failed"


async def test_agent_answers_from_documents(client, agent):
    headers = bearer(await register(client))
    await client.post("/documents", files={"file": ("atlas.txt", b"The Atlas launch date is 3 February 2027.", "text/plain")}, headers=headers)
    llm = agent([[("search_documents", {"query": "atlas launch date"})], 'Atlas launches on 3 February 2027 (source: "atlas.txt").'])
    body = (await client.post("/chat", json={"message": "When does Atlas launch?"}, headers=headers)).json()
    assert body["actions"][0]["agent"] == "research"
    assert 'source: "atlas.txt"' in llm.seen_items[1][-1]["output"]
    assert "Uploaded documents: 1" in llm.seen_instructions[0]


async def test_agent_voice_turn(client, agent):
    headers = bearer(await register(client))
    agent(["Here is your plan."])
    body = (await client.post("/voice/turn", files={"audio": ("s.wav", b"RIFF" + b"\x00" * 200, "audio/wav")}, headers=headers)).json()
    assert body["assistant_message"]["content"] == "Here is your plan." and body["agent_run_id"]


# ---- privacy ------------------------------------------------------------------------------------


async def test_export_contains_my_data_without_secrets(client):
    headers = bearer(await register(client))
    await client.post("/memories", json={"content": "Likes tea"}, headers=headers)
    await client.post("/tasks", json={"title": "Buy tea"}, headers=headers)
    data = (await client.get("/privacy/export", headers=headers)).json()
    assert data["account"]["email"] == "ada@example.com" and "password_hash" not in data["account"]
    assert data["memories"][0]["content"] == "Likes tea" and "embedding" not in data["memories"][0]
    assert data["tasks"][0]["title"] == "Buy tea"


async def test_delete_account_removes_everything(client):
    headers = bearer(await register(client))
    await client.post("/memories", json={"content": "secret"}, headers=headers)
    assert (await client.post("/account/delete", json={"password": "wrong", "confirm": True}, headers=headers)).status_code == 401
    assert (await client.post("/account/delete", json={"password": PASSWORD, "confirm": False}, headers=headers)).status_code == 401
    assert (await client.post("/account/delete", json={"password": PASSWORD, "confirm": True}, headers=headers)).status_code == 204
    assert (await client.get("/auth/me", headers=headers)).status_code == 401
    assert (await client.post("/auth/login", json={"email": "ada@example.com", "password": PASSWORD})).status_code == 401
