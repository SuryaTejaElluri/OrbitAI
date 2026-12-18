from fastapi import APIRouter

from app.api.routes import auth, chat, conversations, devices, health, memories, voice

api_router = APIRouter()
api_router.include_router(health.router)
api_router.include_router(auth.router)
api_router.include_router(chat.router)
api_router.include_router(conversations.router)
api_router.include_router(voice.router)
api_router.include_router(devices.router)
api_router.include_router(memories.router)
