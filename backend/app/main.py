"""Application factory. Run with:  uvicorn app.main:create_app --factory --reload"""

from __future__ import annotations

import logging
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from app import __version__
from app.api import api_router
from app.core.config import Settings, get_settings
from app.core.errors import register_exception_handlers
from app.core.request_id import RequestIDMiddleware
from app.core.web import SecurityHeadersMiddleware, mount_web_dashboard
from pathlib import Path
from app.db.session import create_engine, create_sessionmaker
from app.embeddings import Embedder, build_embedder
from app.llm import LLMProvider, build_llm_provider
from app.realtime import ChangeEventsMiddleware, Hub
from app.speech import SpeechToText, build_speech_to_text
from app.speech.tts import build_text_to_speech

logger = logging.getLogger("orbit")


def create_app(
    settings: Settings | None = None,
    llm: LLMProvider | None = None,
    stt: SpeechToText | None = None,
    embedder: Embedder | None = None,
) -> FastAPI:
    settings = settings or get_settings()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")

    if settings.jwt_secret_generated and settings.env == "development":
        logger.warning(
            "ORBIT_JWT_SECRET is not set; using a temporary secret. Sign-ins end on restart."
        )

    engine = create_engine(settings.database_url)

    @asynccontextmanager
    async def lifespan(_: FastAPI) -> AsyncIterator[None]:
        yield
        await engine.dispose()

    app = FastAPI(
        title="OrbitAI",
        version=__version__,
        lifespan=lifespan,
        docs_url=None if settings.is_production else "/docs",
        redoc_url=None,
        openapi_url=None if settings.is_production else "/openapi.json",
    )
    app.state.settings = settings
    app.state.engine = engine
    app.state.sessionmaker = create_sessionmaker(engine)
    app.state.llm = llm or build_llm_provider(settings)
    app.state.stt = stt or build_speech_to_text(settings)
    app.state.embedder = embedder or build_embedder(settings)
    app.state.tts = build_text_to_speech(settings)
    app.state.hub = Hub()

    app.add_middleware(
        CORSMiddleware,
        allow_origins=settings.cors_origin_list,
        allow_credentials=False,
        allow_methods=["GET", "POST", "PATCH", "DELETE"],
        allow_headers=["Authorization", "Content-Type", "X-Request-ID", "X-Orbit-Timezone", "X-Orbit-Client", "X-Orbit-Capabilities", "X-Orbit-Installation"],
        expose_headers=["X-Request-ID"],
    )
    app.add_middleware(ChangeEventsMiddleware, hub=app.state.hub)
    app.add_middleware(RequestIDMiddleware)
    app.add_middleware(SecurityHeadersMiddleware, production=settings.is_production)
    register_exception_handlers(app)
    app.include_router(api_router, prefix="/api/v1")

    if settings.web_dist_dir:
        dist = Path(settings.web_dist_dir)
        if (dist / "index.html").is_file():
            mount_web_dashboard(app, dist)  # registered last: API routes win
        else:
            logger.warning("ORBIT_WEB_DIST_DIR=%s has no index.html; web dashboard not served.", dist)
    return app
