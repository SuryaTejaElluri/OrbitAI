# OrbitAI — Architecture

> One AI brain. Multiple devices. One continuous personal context.

## 1. System overview

```
             ┌──────────────────────── Clients ────────────────────────┐
             │                                                          │
 OnePlus ◄──►│ Android app (Kotlin/Compose)   Web dashboard (React)     │
 Buds 3  OS  │  • default-assistant entry     • laptop chat / admin     │
 audio       │  • push-to-talk, TTS           • memory / task editing   │
             │  • FCM push, notifications     • agent activity, audit   │
             │                                                          │
             │ (later) Windows tray companion   (later) Wear OS app     │
             └───────────────┬───────────────────────────┬──────────────┘
                     HTTPS (REST, JWT)            WebSocket (sync events)
                             ▼                           ▼
┌──────────────────────────────── Backend (FastAPI) ───────────────────────────────┐
│  api/        REST routers + WebSocket hub, input validation, auth dependencies   │
│  services/   auth · chat · memory · tasks · documents · devices · notifications  │
│  agents/     LangGraph orchestrator → Memory · Task · Research · Workflow ·       │
│              Context agents (Phase 4)                                            │
│  llm/        Provider interface → OpenAI (default), Gemini, others pluggable     │
│  tools/      Registered tools with risk level → approval gate → audit log        │
│  scheduler/  Reminder + notification jobs → FCM / WebSocket                      │
└───────────────────────────────────────┬──────────────────────────────────────────┘
                                        ▼
                     PostgreSQL 16 + pgvector  (all rows owned by a user_id)
```

## 2. Key decisions

| # | Decision | Why |
|---|---|---|
| D1 | **Native Android is the primary client**; the web dashboard is the laptop companion. | Only a native app can be woken by an earbud gesture, use the mic with the app closed, and speak reminders in the background. Browsers can't. |
| D2 | **No custom Bluetooth code.** Earbuds are used purely through Android/OS audio routing. | Standard, reliable, works with any headset. |
| D3 | **Android registers as the default digital assistant** (`VoiceInteractionService`), plus a notification "Talk" action and a Quick Settings tile. | The Buds 3 "voice assistant" gesture then opens OrbitAI with the app closed or the phone locked. |
| D4 | **Push-to-talk only in v1.** No wake word, no continuous listening. | Spec requirement; privacy and battery. |
| D5 | **The app records the audio itself; the backend transcribes it (OpenAI `gpt-4o-mini-transcribe`); replies are spoken by the device's own `TextToSpeech`.** *(Changed in Phase 2 from on-device recognition.)* | The app explicitly routes the mic to the earbuds; Android's built-in recognizer often picks the phone mic with Bluetooth headsets. Also works on phones without Google speech services, gives the same quality everywhere, and can be tested. One round trip: `POST /voice/turn`. |
| D6 | **The backend is the single brain.** Clients hold no secrets and no AI logic. | AI keys never leave the server. Every device shares one context. |
| D7 | **LLM provider abstraction** (`LLMProvider` protocol). **OpenAI is the default** (Responses API, `store=false`). Gemini remains available. | Switch providers with one setting. Others can be added without touching services. |
| D8 | **Modular monolith** (one FastAPI process, separate service modules) rather than microservices. | Simpler to run and deploy. Modules can be split out later if needed. |
| D9 | **Auth: email + password (Argon2id), short-lived JWT access token + rotating refresh tokens** stored hashed in the database. | Standard and revocable per device. Google sign-in can be added later. |
| D10 | **Per-user isolation is enforced in the service layer.** Every query is filtered by `user_id` from the token, and a missing row returns 404, never 403. Postgres row-level security comes in Phase 3. | One user's memories can never reach another user. |
| D11 | **Intentional memory policy.** Conversations are history, not memory. Memories are created only on an explicit request ("remember…") or as agent suggestions the user confirms. | Spec requirement; user control. |
| D12 | **Tools carry a risk level.** `low` runs directly; `sensitive` / `irreversible` creates an approval request. Every execution is written to `tool_executions`. | Explicit approval plus an audit trail. |
| D13 | **Sync: WebSocket for online devices, FCM push for sleeping devices.** | Real-time while open, still reachable when closed. |
| D14 | **Embeddings: OpenAI `text-embedding-3-small` requested at 768 dimensions**, HNSW index with cosine distance. | Good quality/size trade-off; the dimension is a single config value. |
| D15 | **Hosted PostgreSQL (Neon) is the master copy; the phone keeps a local Room cache** with an offline outbox. | Every device, the reminder scheduler and the agents need the same data. Neon is plain Postgres with pgvector, so there's no lock-in. |

## 3. Voice flow (Android + earbuds)

1. The user long-presses a Buds 3 (set to "Voice assistant" in HeyMelody) → Android starts the default
   assistant → OrbitAI's `VoiceActivity` opens, over the lock screen if allowed. The same screen also
   opens from the assist key, a headset `VOICE_COMMAND`, the Quick Settings tile, the Talk
   notification and the app shortcut.
2. `AudioRouter` points the mic at the earbuds (`setCommunicationDevice`, or SCO on Android 10–11) and
   pauses music. `MicCapture` records 16 kHz PCM and stops automatically ~1.2 s after you stop speaking.
   In the app you can also press and hold to talk.
3. The WAV goes to `POST /api/v1/voice/turn` → transcription → chat with `channel: "voice"` (short, speakable reply).
4. The mic route is released, so the reply plays over high-quality media audio. `TextToSpeech` speaks it
   in the earbuds.
5. The overlay closes a few seconds later. The microphone is only used while the screen is visible:
   there's no background listening and no foreground service.

Reminders (Phase 4): scheduler → FCM high-priority push → app wakes → TTS in the earbuds + notification.

## 4. Backend layering

```
routes (HTTP, validation)  →  services (business rules, user scoping)
                           →  repositories / SQLAlchemy models
services → llm provider / agents / tools
```

Routers never touch the database directly. Services always receive the current `user_id`.

## 5. Directory structure

```
LifeAI/
├── README.md
├── docs/                  architecture, API contracts, schema, roadmap, environment
├── backend/
│   ├── pyproject.toml
│   ├── .env.example
│   ├── alembic.ini, migrations/
│   ├── app/
│   │   ├── main.py              app factory, middleware, error handlers
│   │   ├── core/                config, security (hashing/JWT), errors, logging
│   │   ├── db/                  engine, session, declarative base
│   │   ├── models/              SQLAlchemy models
│   │   ├── schemas/             Pydantic request/response models
│   │   ├── api/                 deps.py, routes/*.py, ws.py
│   │   ├── services/            auth, chat, conversations, memory, tasks, ...
│   │   ├── llm/                 base.py (protocol), gemini.py, fake.py
│   │   ├── agents/              (Phase 4) LangGraph graph + agents
│   │   └── tools/               (Phase 4) tool registry, approval gate
│   └── tests/
├── android/               (Phase 1B) Kotlin + Jetpack Compose app
├── web/                   (Phase 1C) React + Vite + TypeScript dashboard
├── desktop/               (Phase 5) Windows tray companion
└── wear/                  (Phase 6) Wear OS app
```
