# OrbitAI — Environment & Dependencies

## Tools on the development laptop

| Tool | Needed for | Status on this machine |
|---|---|---|
| Python 3.12+ (3.14 installed) | Backend | ✅ installed |
| Node.js 20+ (22 installed) | Web dashboard | ✅ installed |
| Git | Version control | ✅ installed |
| Java 17+ (21 installed) | Android build (Gradle) | ✅ installed |
| Android Studio + SDK | Android app (Phase 1B) | ❌ needed — `winget install Google.AndroidStudio` |
| Docker Desktop | Local PostgreSQL + pgvector (Phase 3) | ❌ needed — `winget install Docker.DockerDesktop` (or use hosted Neon/Supabase) |

**Database:** hosted PostgreSQL on **Neon** (pgvector supported) is the master copy for every device. SQLite still works for quick local development and is the default for the test suite. The Android app keeps its own local cache (Room) and syncs with the backend.

## Backend environment variables

Copy `backend/.env.example` to `backend/.env`. **Never commit `.env`.** No key is ever placed in Android or web code.

| Variable | Required | Default | Description |
|---|---|---|---|
| `ORBIT_ENV` | no | `development` | `development` / `test` / `production` |
| `ORBIT_DATABASE_URL` | no | `sqlite+aiosqlite:///./orbit.db` | Neon/Supabase string can be pasted as-is (`postgresql://…?sslmode=require`); it is converted for asyncpg automatically |
| `ORBIT_TEST_DATABASE_URL` | no | — | Tests only: an empty, disposable Postgres database. Tables in it are dropped and recreated. |
| `ORBIT_JWT_SECRET` | **yes in production** | random value generated per run in dev | At least 32 random characters. Generate one: `python -c "import secrets; print(secrets.token_urlsafe(48))"` |
| `ORBIT_ACCESS_TOKEN_MINUTES` | no | `15` | Access token lifetime |
| `ORBIT_REFRESH_TOKEN_DAYS` | no | `30` | Refresh token lifetime |
| `ORBIT_CORS_ORIGINS` | no | `http://localhost:5173` | Comma-separated web dashboard origins |
| `ORBIT_LLM_PROVIDER` | no | `openai` | `openai`, `gemini` or `fake` (offline echo, for tests/dev) |
| `OPENAI_API_KEY` | **yes** for real AI (OpenAI) | — | From platform.openai.com → API keys |
| `ORBIT_OPENAI_MODEL` | no | `gpt-5.4-mini` | Chat model (list your account's models to switch; older models get retired) |
| `ORBIT_OPENAI_REASONING_EFFORT` | no | `low` | Lower = faster replies. Empty for models without reasoning settings. |
| `ORBIT_EMBEDDING_PROVIDER` | no | `openai` | Memory embeddings: `openai` or `fake` (offline hashing) |
| `ORBIT_OPENAI_EMBEDDING_MODEL` | no | `text-embedding-3-small` | Requested at 768 dimensions |
| `ORBIT_WEB_DIST_DIR` | no | — | Built web dashboard folder to serve at `/` (set in the Docker image) |
| `ORBIT_STT_PROVIDER` | no | `openai` | Speech-to-text for voice: `openai` or `fake` |
| `ORBIT_OPENAI_TRANSCRIBE_MODEL` | no | `gpt-4o-mini-transcribe` | Transcription model |
| `ORBIT_VOICE_MAX_BYTES` | no | `10485760` | Largest accepted voice upload (10 MB) |
| `GEMINI_API_KEY` | only if provider is `gemini` | — | From Google AI Studio |
| `ORBIT_GEMINI_MODEL` | no | `gemini-flash-latest` | Chat model (Google's alias for its current Flash model; pin a specific version for production) |
| `ORBIT_LLM_TIMEOUT_SECONDS` | no | `30` | Max time per LLM call |

## Python dependencies (backend)
FastAPI, Uvicorn, Pydantic Settings, SQLAlchemy 2 (async), asyncpg, aiosqlite, Alembic, PyJWT, argon2-cffi, openai, google-genai, httpx.
Later: LangGraph (Phase 4), pgvector (Phase 3), firebase-admin (Phase 2).
Dev: pytest, pytest-asyncio.

## Android (Phase 1B)
Toolchain lives on D: (installed by `tools/setup-android.ps1`): Android Studio in `D:\Android\Android Studio`, SDK in `D:\Android\Sdk`, Gradle cache in `D:\Android\.gradle`, emulator `Orbit_Phone` (Android 16) in `D:\Android\avd`.

Dependencies: Kotlin 2.3, Android Gradle Plugin 9, Jetpack Compose (Material 3), Navigation 3, Retrofit + OkHttp + kotlinx.serialization, DataStore + Android Keystore (token encryption). Dependency injection is a small manual `AppContainer` (no Hilt) to keep builds simple. Firebase Cloud Messaging arrives in Phase 2.

Backend address is a build setting: the default `http://10.0.2.2:8000/api/v1/` is the laptop as seen from the emulator. Override it with `gradlew assembleDebug -Porbit.apiBaseUrl=https://your-server/api/v1/`. Debug builds allow plain HTTP for local testing; release builds are HTTPS-only.

## Web dashboard (Phase 1C)
React 19, Vite 8, TypeScript 7, React Router 7, Lucide icons; tests with Vitest + Testing Library (jsdom). No other runtime libraries.
The dev server forwards `/api` to `http://127.0.0.1:8000` (override with the `ORBIT_BACKEND` environment variable).
