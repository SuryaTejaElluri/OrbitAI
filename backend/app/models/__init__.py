"""Import every model here so Base.metadata (and Alembic) sees all tables."""

from app.models.conversation import Conversation, Message
from app.models.device import Device
from app.models.memory import Memory
from app.models.phase34 import AgentRun, Approval, Document, DocumentChunk, MemorySuggestion, Task, ToolExecution
from app.models.user import RefreshToken, User

__all__ = [
    "AgentRun",
    "Approval",
    "Conversation",
    "Device",
    "Document",
    "DocumentChunk",
    "Memory",
    "MemorySuggestion",
    "Message",
    "RefreshToken",
    "Task",
    "ToolExecution",
    "User",
]
