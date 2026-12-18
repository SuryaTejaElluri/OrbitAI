"""When OrbitAI saves a memory, and what exactly it saves.

Policy: memories are created only when the user explicitly asks ("remember that…", "don't forget…",
"note that…"). Questions about memory ("what did I ask you to remember?") recall; they never save.
Conversations themselves are history, not memory.
"""

from __future__ import annotations

import json
import logging
import re
from dataclasses import dataclass
from datetime import datetime

from app.llm import ChatTurn, LLMError, LLMProvider

logger = logging.getLogger("orbit.memory")

KINDS = {"fact", "preference", "goal", "event", "note"}
MAX_ENTRIES = 5
MAX_LENGTH = 500

_VERB = r"(?:remember(?:\s+that)?|don'?t\s+forget(?:\s+that)?|do\s+not\s+forget(?:\s+that)?|note\s+that|make\s+a\s+note(?:\s+that)?|keep\s+in\s+mind(?:\s+that)?|save\s+(?:this|that))"
# Only an instruction to OrbitAI counts, not a statement like "I can't remember where I parked":
# - at the start of a sentence: "Remember…", "Please note that…", "OrbitAI, don't forget…"
# - asked of it: "can you remember…", "I want you to remember…"
_SAVE = re.compile(
    rf"(?:^|[.!?;]\s+|,\s*|\b(?:and|also|then|plus)\s+)(?:(?:hey\s+)?orbit(?:ai)?,?\s+)?(?:please\s+)?(?:also\s+)?{_VERB}\b"
    rf"|\b(?:can|could|would|will)\s+you\s+(?:please\s+)?{_VERB}\b"
    rf"|\b(?:want|need)\s+you\s+to\s+{_VERB}\b",
    re.IGNORECASE,
)
_RECALL = re.compile(
    r"^\s*(what|which|when|where|who|do|did|does|can|could|have|tell)\b.*\b(remember|forget|forgot|note|saved?)\b",
    re.IGNORECASE,
)


# Polite requests are saves even as questions: "Can you remember that…?", "Could you remember to…?"
_POLITE = re.compile(rf"\b(?:can|could|would|will)\s+you\s+(?:please\s+)?{_VERB}\s+(?:that|to|this)\b", re.IGNORECASE)


def is_save_request(message: str) -> bool:
    text = message.strip()
    if _POLITE.search(text):
        return True
    if not _SAVE.search(text):
        return False
    # "What did I ask you to remember?" / "Do you remember my deadline?" are questions, not requests.
    return not (_RECALL.search(text) and text.endswith("?"))


@dataclass(frozen=True)
class MemoryDraft:
    content: str
    kind: str = "note"


EXTRACT_PROMPT = """You turn a user's request to remember something into memory entries.
Today is {today}.
Rules:
- Keep only what the user explicitly asked to remember. Ignore greetings and filler.
- Resolve relative dates and times to absolute ones ("tomorrow" -> "Saturday 19 December 2026").
- Each entry is one short, standalone sentence about the user, readable months later.
- kind is one of: fact, preference, goal, event, note.
Reply with JSON only, no prose: {{"memories": [{{"content": "...", "kind": "..."}}]}}"""


def _fallback(message: str) -> list[MemoryDraft]:
    """Without the model: keep the text after the trigger phrase."""
    match = _SAVE.search(message)
    rest = message[match.end() :] if match else message
    rest = rest.strip(" ,.:;-").strip()
    if not rest:
        return []
    return [MemoryDraft(rest[0].upper() + rest[1:MAX_LENGTH])]


def _parse(text: str) -> list[MemoryDraft] | None:
    match = re.search(r"\{.*\}", text, re.DOTALL)
    if not match:
        return None
    try:
        data = json.loads(match.group(0))
    except json.JSONDecodeError:
        return None
    entries = data.get("memories") if isinstance(data, dict) else None
    if not isinstance(entries, list):
        return None
    drafts = []
    for entry in entries[:MAX_ENTRIES]:
        if not isinstance(entry, dict):
            continue
        content = " ".join(str(entry.get("content", "")).split())[:MAX_LENGTH]
        kind = str(entry.get("kind", "note")).lower()
        if content:
            drafts.append(MemoryDraft(content, kind if kind in KINDS else "note"))
    return drafts


async def extract(llm: LLMProvider, message: str, now: datetime) -> list[MemoryDraft]:
    today = now.strftime("%A %d %B %Y")
    try:
        reply = await llm.generate(system_prompt=EXTRACT_PROMPT.format(today=today), turns=[ChatTurn("user", message)])
        drafts = _parse(reply.text)
    except LLMError:
        drafts = None
    if not drafts:
        logger.info("Memory extraction fell back to the literal text")
        return _fallback(message)
    return drafts
