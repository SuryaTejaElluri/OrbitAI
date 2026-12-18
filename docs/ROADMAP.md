# OrbitAI — Development Roadmap

Each phase ends with working, tested software. Nothing is marked done until it is implemented **and** tested.

## Phase 1 — Foundation
**1A Backend** ✅ done (37 tests passing on SQLite and on Neon Postgres; live OpenAI end-to-end check)
- [x] Architecture, API contracts, schema, roadmap docs
- [x] FastAPI app factory, config from environment, structured errors, request IDs
- [x] SQLAlchemy async models + Alembic migration: users, refresh_tokens, conversations, messages
- [x] Auth: register, login, refresh (rotation + reuse detection), logout, me
- [x] LLM provider interface + Gemini implementation + fake provider for tests
- [x] Chat endpoint with conversation history context (text and voice reply styles)
- [x] Conversation list / get / rename / delete
- [x] Tests: auth, chat, per-user isolation, error handling, migrations
- [x] OpenAI provider (default) with tests; Neon connection strings accepted as pasted
- [x] Live OpenAI verified end to end (`python -m scripts.smoke_chat`): register → voice/text chat → follow-up with history → stored in Neon. Model `gpt-5.4-mini`, about 2 s per reply.
- [x] Neon connected (Postgres 18.7, TLS enforced, pgvector 0.8.7 available); migration 0001 applied
- [x] Full test suite passes on Postgres (`python -m scripts.test_on_postgres`, uses a separate `orbit_test` database)
- [ ] Login rate limiting (before any public deployment)

**1B Android app** ✅ done (15 unit tests passing; verified end to end on the Android 16 emulator against the backend with real OpenAI replies)
- [x] Kotlin + Compose project (AGP 9, Navigation 3), dark design system, 5-tab shell covering the 9 primary screens (later-phase screens show what's coming)
- [x] Sign in / create account with validation; tokens encrypted with an Android Keystore key; automatic refresh with rotation; sign-out revokes the token on the server
- [x] Dashboard with live server status; chat with Markdown replies, retry on failure; conversation history with delete
- [ ] Test on the real phone (needs the backend reachable from the phone: deployed, or the laptop's Wi-Fi IP)

**1C Web dashboard** (laptop) ✅ done (22 unit tests; verified in the browser against the backend with real OpenAI replies)
- [x] React 19 + Vite 8 + TypeScript 7, same dark design system as Android, responsive (sidebar on laptops, bottom tabs on narrow windows), all 9 screens
- [x] Browser-safe sign-in: refresh token in an httpOnly SameSite=Strict cookie, access token in memory only; session survives reloads; multi-tab refresh race handled (backend migration 0002)
- [x] Dashboard, chat with Markdown and history panel, delete with confirmation, settings and sign-out
- [ ] Serve the built dashboard from the backend (same origin) when deploying

## Phase 2 — Voice assistant
- [ ] Earbud-mic test build: record and play back through OnePlus Buds 3
- [ ] Push-to-talk UI, on-device `SpeechRecognizer`, `TextToSpeech` replies
- [ ] `VoiceInteractionService` (default assistant) → earbud gesture opens OrbitAI when closed or locked
- [ ] Notification "Talk" action + Quick Settings tile
- [ ] `/voice/transcribe` server-side STT fallback; `channel: voice` short replies
- [ ] Device registration + FCM push tokens
- [ ] Real-device test on the phone + Buds 3

## Phase 3 — Personal memory
- [ ] PostgreSQL + pgvector, row-level security
- [ ] Memory CRUD + semantic search, embeddings (OpenAI `text-embedding-3-small`, 768-dim)
- [ ] Explicit "remember" handling + memory suggestions with confirmation
- [ ] Memory retrieval injected into chat (RAG)
- [ ] Document upload → chunk → embed → search
- [ ] Settings & privacy: retention, export, delete account
- [ ] Memory / Documents screens (Android + web)

## Phase 4 — Agentic intelligence
- [ ] LangGraph orchestrator + router
- [ ] Memory, Task, Research, Workflow, Context agents
- [ ] Tool registry with risk levels, approval gate, audit log
- [ ] Tasks, reminders, daily plans; reminder scheduler → FCM
- [ ] Agent Activity + Approvals screens

## Phase 5 — Cross-device sync
- [ ] WebSocket hub + event fan-out
- [ ] Windows tray companion (Python): notifications, sync, approved local tools only
- [ ] Hosted deployment (container, managed Postgres, HTTPS)

## Phase 6 — Smartwatch
- [ ] Wear OS app: reminders, notifications, quick voice, daily tasks, short replies
