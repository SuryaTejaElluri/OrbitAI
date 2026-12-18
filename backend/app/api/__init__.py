from fastapi import APIRouter

from app.api.routes import agents, auth, chat, conversations, devices, documents, events, health, memories, phone_agent, privacy, tasks, voice

api_router = APIRouter()
for module in (health, auth, chat, conversations, voice, devices, memories, documents, tasks, agents, privacy, events, phone_agent):
    api_router.include_router(module.router)
