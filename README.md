# OrbitAI

**A personal AI operating system — one AI brain, multiple devices, one continuous personal context.**

OrbitAI is a persistent personal intelligence layer. It connects your Android phone, Bluetooth earbuds (OnePlus Buds 3 first), Windows laptop and, later, a smartwatch to one backend. That backend remembers what matters, manages your tasks, coordinates your devices and runs approved workflows. It is not a chatbot wrapper. Specialized agents work over your own memory, tasks and documents, with you in control of what is stored and what is executed.

## What it is made of

| Part | Tech | Role |
|---|---|---|
| **Android app** (primary) | Kotlin, Jetpack Compose | Everyday assistant: "Hey Orbit" and push-to-talk through your earbuds (also with the phone locked), chat, memory, documents, tasks and reminders, calls, messages, YouTube/Spotify/Maps, and tasks inside any app. |
| **Backend** (the brain) | Python, FastAPI, PostgreSQL + pgvector (Neon), LangGraph, OpenAI (Gemini optional) | Auth, agents, memory/RAG, tasks, reminders, sync, tool execution with approvals and audit. |
| **Web dashboard** | React, TypeScript | Chat, memory, documents, tasks, agent activity and approvals, devices, settings and privacy; updates live. |
| **Windows companion** | Python tray app ([companion/](companion/README.md)) | Reminders as Windows notifications; opens only apps you approve ("open Notepad on my laptop"). |
| Wear OS app (next) | Kotlin | Reminders, quick voice, daily tasks. |

Bluetooth earbuds are used through the operating system's standard audio routing. There is no custom Bluetooth protocol.

## Documentation
- [Architecture & decisions](docs/ARCHITECTURE.md)
- [API contracts](docs/API_CONTRACTS.md)
- [Database schema](docs/DATABASE_SCHEMA.md)
- [Roadmap](docs/ROADMAP.md)
- [Environment & dependencies](docs/ENVIRONMENT.md)

## Current status
Phases 1–6 are built and tested; the backend runs on Railway with Neon Postgres. Next: the Wear OS watch (Phase 7). See the [roadmap](docs/ROADMAP.md).

What OrbitAI can do today:
- **Talk:** chat or voice, with natural spoken replies. Say "Hey Orbit" while your earbuds are connected (detected offline on the phone), or press and hold an earbud.
- **Remember:** only what you ask it to; memory suggestions you accept; answers from your PDFs (scanned too), Word files and notes.
- **Plan:** tasks and reminders from plain speech in your time zone; reminders ring on the phone and the laptop; daily plans.
- **Act, with you in control:** call contacts (3-second cancel); send WhatsApp or SMS messages (read back, sent only after your "yes"); play YouTube, Spotify or YouTube Music; Maps directions; alarms, timers, flashlight, Do Not Disturb; and tasks inside any app ("add batteries to my Amazon cart") with a Stop button. It asks before anything that sends, posts, pays or deletes, and never operates payment, banking or password apps.
- **Stay in sync:** phone, web dashboard and laptop companion update each other live.
- **Accountability:** every agent action is in Agent Activity; deleting needs your approval; your data stays isolated per user (also enforced by the database).

### Using voice with your earbuds
1. Install the app, sign in, and open the **Voice** tab once to allow the microphone.
2. Make OrbitAI your digital assistant: **Voice tab → Choose digital assistant** (Android Settings → Default apps → Digital assistant app).
3. In the **HeyMelody** app, set the Buds 3 press-and-hold action to **Voice assistant**.
4. Press and hold an earbud and speak. OrbitAI answers in your ears, even with the phone locked. You can turn this off under Settings → Answer on the lock screen.

Hands-free: turn on **"Hey Orbit"** (Settings or the Voice tab). It listens only while Bluetooth earbuds are connected.

For messages, YouTube and app tasks, turn on **App actions** (Settings → App actions → Turn on; if Android greys out the switch for an app installed from a file: App info → ⋮ → Allow restricted settings).

Other ways to start talking: the **Talk to OrbitAI** Quick Settings tile, the Talk notification (Settings), or long-pressing the app icon.
If Android asks which app should handle voice commands, choose OrbitAI → **Always**.

## Running the backend (development)

```powershell
cd backend
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -e ".[dev]"
Copy-Item .env.example .env      # then add OPENAI_API_KEY and your Neon ORBIT_DATABASE_URL
alembic upgrade head
uvicorn app.main:create_app --factory --reload
```

The API is then at http://127.0.0.1:8000, with interactive docs at http://127.0.0.1:8000/docs.
Without an AI key, set `ORBIT_LLM_PROVIDER=fake` to try the API offline.

### Tests
```powershell
cd backend
pytest                                # fast, local SQLite
python -m scripts.test_on_postgres    # same suite on your Postgres server, in a separate orbit_test database
python -m scripts.check_db            # connection, version, pgvector, encryption, migration state
```

## Running the Android app (development)

Install the toolchain once (everything goes to `D:\Android`): `powershell -File tools\setup-android.ps1`

```powershell
cd android
.\gradlew.bat testDebugUnitTest      # unit tests
.\gradlew.bat installDebug           # build and install on a running emulator or USB-connected phone
```

Start the backend first (see above). The debug app talks to `http://10.0.2.2:8000/api/v1/`, which is the laptop as seen from the emulator.
To point it elsewhere: `.\gradlew.bat installDebug -Porbit.apiBaseUrl=https://your-server/api/v1/`

## Running the web dashboard (development)

```powershell
cd web
npm install
npm run dev        # http://localhost:5173 (forwards /api to the backend on port 8000)
npm test           # unit tests
npm run build      # production build in web/dist
```

Start the backend first. The dashboard always calls the API on its own address (`/api/v1`), so the browser's sign-in cookie stays first-party.

## Security principles
- Secrets only in environment variables. AI keys never reach Android or web code.
- Every row is owned by a user and every query is scoped to the authenticated user.
- Memories are stored intentionally, never automatically from every conversation.
- Sensitive or irreversible agent actions require explicit approval and are audit-logged.
