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
- [x] Login rate limiting (8 per account / 40 per IP per 15 min)

**1B Android app** ✅ done (15 unit tests passing; verified end to end on the Android 16 emulator against the backend with real OpenAI replies)
- [x] Kotlin + Compose project (AGP 9, Navigation 3), dark design system, 5-tab shell covering the 9 primary screens (later-phase screens show what's coming)
- [x] Sign in / create account with validation; tokens encrypted with an Android Keystore key; automatic refresh with rotation; sign-out revokes the token on the server
- [x] Dashboard with live server status; chat with Markdown replies, retry on failure; conversation history with delete
- [ ] Test on the real phone (needs the backend reachable from the phone: deployed, or the laptop's Wi-Fi IP)

**1C Web dashboard** (laptop) ✅ done (22 unit tests; verified in the browser against the backend with real OpenAI replies)
- [x] React 19 + Vite 8 + TypeScript 7, same dark design system as Android, responsive (sidebar on laptops, bottom tabs on narrow windows), all 9 screens
- [x] Browser-safe sign-in: refresh token in an httpOnly SameSite=Strict cookie, access token in memory only; session survives reloads; multi-tab refresh race handled (backend migration 0002)
- [x] Dashboard, chat with Markdown and history panel, delete with confirmation, settings and sign-out
- [x] Serve the built dashboard from the backend (same origin) when deploying

## Phase 2 — Voice assistant ✅ built and verified on the emulator; real earbud test pending
- [x] Backend `POST /voice/turn` + `/voice/transcribe` (OpenAI transcription), spoken-style replies; verified live with real speech
- [x] Android recording with Bluetooth earbud mic routing, automatic end-of-speech detection, audio focus, `TextToSpeech` replies on the assistant audio stream
- [x] Voice tab: tap to talk hands-free, or press and hold; shows the input device, what was heard and the reply
- [x] Default digital assistant (`VoiceInteractionService`): assist key / earbud gesture opens OrbitAI, including over the lock screen (verified)
- [x] Headset `VOICE_COMMAND`, Quick Settings tile, Talk notification, app shortcut (all verified)
- [x] Settings: answer on the lock screen (on by default), Talk notification
- [x] Device registration (`/devices`, migration 0003); the app registers after sign-in
- [ ] **Real-device test on your phone with OnePlus Buds 3** (earbud mic routing and the HeyMelody gesture can't be tested on an emulator)
- [ ] Firebase Cloud Messaging push tokens: moved to Phase 4 with reminders (needs a Firebase project)

## Phase 3 — Personal memory (in progress)
- [x] PostgreSQL + pgvector (Neon, HNSW cosine index; migration 0004); SQLite fallback for local tests
- [x] Memory CRUD + semantic search (`/memories`), embeddings (OpenAI `text-embedding-3-small`, 768-dim)
- [x] Explicit "remember" handling: saves only on instructions to OrbitAI (never on questions or statements), resolves relative dates, no duplicates
- [x] Memory recall injected into every chat and voice reply (relevant + recent + pinned); verified live
- [x] Memory suggestions with confirmation (agents propose; saved only when the user accepts or asks)
- [x] Documents: PDF/text/Markdown upload → chunks → embeddings → search; answers cite file names (migration 0005)
- [x] Privacy: export all data (JSON), delete account (password + confirm)
- [x] Memory screens on Android and web; Documents page on web
- [x] Row-level security as a second safeguard (PostgreSQL policies + a non-bypass `orbit_app` role per request; migration 0006; whole suite passes on Neon with it on)
- [x] Scanned-PDF OCR (page images read by OpenAI), Word (.docx) uploads; uploads from the phone

## Phase 4 — Agentic intelligence ✅ (core)
- [x] LangGraph agent graph: context → model → tools loop (max 6 rounds), OpenAI tool calling with reasoning replay; verified live
- [x] Agents as toolsets: Memory (save/search/delete), Task (create/list/update/complete/delete), Research (document search), Context (time zone, memories, tasks), Workflow (multi-step + approvals)
- [x] Risk levels + approval system (deletes wait for the user; 24 h expiry); full audit log per run
- [x] Tasks & reminders from natural language in the user's time zone (X-Orbit-Timezone); reminders ring on the phone via local alarms (no push server needed); daily plans
- [x] Android: Tasks, Memory, Agent Activity screens; action chips + approve/reject in chat; reminders synced after chat/voice
- [x] Web: Tasks, Activity pages; action chips + approvals in chat
- [x] Reminders set on other devices reach the phone: live sync while open + background sync every 15 min (WorkManager)
- [ ] Firebase push (optional: only needed for reminders set while the phone is offline for days)


## Phase 5 — Cross-device sync & device control ✅ (verified on the emulator and with a live AI run; real-phone test pending)
- [x] WebSocket hub (`/events`, token in the first message) + change hints after every write; devices show Online
- [x] Android: live sync while open; Devices screen; Documents screen with uploads
- [x] Web: live refresh on Memory, Tasks, Documents, Activity; Devices page
- [x] Device agent: "open YouTube" opens the app on the phone (over the lock screen it asks to unlock)
- [x] Calls: "call Priya" looks the contact up on the phone (contacts never uploaded), 3-second cancel countdown, picks when ambiguous
- [x] Scheduled calls: "remind me to call Priya at 5" → reminder with a **Call** button (tasks.action, migration 0006)
- [x] First-run permissions screen (contacts, calls, microphone, notifications, nearby devices)
- [x] "Hey Orbit" wake phrase, only while Bluetooth earbuds are connected: on-device Vosk model (downloaded once, ~40 MB), phone mic, visible notification, pauses during calls and voice turns
- [ ] **Real-phone test of "Hey Orbit" with the OnePlus Buds 3** (the emulator has no Bluetooth)
- [x] Windows tray companion (`companion/`): reminders as notifications, approved apps only ("open Notepad on my laptop"), session in Credential Manager
- [x] Hosted deployment (Railway container, Neon Postgres, HTTPS)

## Phase 6 — OrbitAI acts in your apps ✅ (verified on the emulator with live AI: SMS sent after "Send", YouTube search-and-play, "start the stopwatch" in Clock via the general agent)
- [x] Quick skills: WhatsApp and SMS messages (contact found on the phone, read back, sent only after "yes"), YouTube search-and-play, Spotify / YouTube Music, Google Maps directions, alarms, timers, flashlight, Do Not Disturb
- [x] General phone agent ("do X in any app"): accessibility service reads the screen, the server picks one action per step (`POST /phone-agent/step`, strict JSON), every step audited in Agent Activity
- [x] Safety: confirm before send/post/pay/buy/delete (enforced on the server and the phone), payment/banking/password apps blocked, password fields never read or typed, on-screen text treated as data, floating Stop button, step limit
- [x] Home pages and capability lists show what's live
- [ ] Real-phone test with WhatsApp, YouTube and Instagram
- Not planned: scheduled messages (Android doesn't let apps act behind a locked screen; servers can't send from personal WhatsApp/Instagram)

## Phase 7 — Smartwatch
- [ ] Wear OS app: reminders, notifications, quick voice, daily tasks, short replies
