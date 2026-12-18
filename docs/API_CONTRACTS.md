# OrbitAI — Backend API Contracts (v1)

Base URL: `/api/v1`. JSON everywhere. Times are ISO-8601 UTC. IDs are UUIDs.
Auth: `Authorization: Bearer <access_token>` on every endpoint except `/health` and `/auth/register|login|refresh|logout` (logout proves ownership with the refresh token itself).

**Status legend:** ✅ implemented in Phase 1 · 🔜 planned (phase noted)

## Error format

Every error returns:

```json
{ "error": { "code": "invalid_credentials", "message": "Email or password is incorrect.", "request_id": "…" } }
```

| HTTP | code examples |
|---|---|
| 400/422 | `validation_error` (with `details` list) |
| 401 | `not_authenticated`, `invalid_token`, `token_expired`, `invalid_credentials` |
| 404 | `not_found` (also used for another user's resources) |
| 409 | `email_taken`, `refresh_conflict` |
| 429 | `rate_limited` (planned) |
| 502 | `llm_unavailable` |
| 503 | `llm_not_configured` (no API key on the server) |

Every response carries an `X-Request-ID` header (a safe incoming value is reused).
| 500 | `internal_error` (no internals leaked) |

---

## Health ✅
`GET /health` → `200 {"status":"ok","version":"0.1.0"}`

## Auth ✅

| Method | Path | Body | Response |
|---|---|---|---|
| POST | `/auth/register` | `{email, password (8–128), display_name?, device_name?}` | `201 TokenPair` |
| POST | `/auth/login` | `{email, password, device_name?}` | `200 TokenPair` |
| POST | `/auth/refresh` | `{refresh_token}` | `200 TokenPair` (old refresh token revoked — rotation; reusing a revoked token signs out all devices) |
| POST | `/auth/logout` | `{refresh_token}` | `204` |
| GET | `/auth/me` | — | `200 User` |

**Browser clients** (the web dashboard) send `X-Orbit-Client: web` on every request. For them:
- `register` / `login` / `refresh` return `refresh_token: null` and set the refresh token as an
  `orbit_refresh` cookie: `HttpOnly`, `SameSite=Strict`, `Path=/api/v1/auth`, `Secure` in production.
- `refresh` / `logout` read the cookie when no body is sent. The cookie is ignored without the header,
  which a cross-site page can't add (CSRF protection on top of SameSite).
- `logout` also deletes the cookie.

A refresh token reused within 10 s of being rotated (two tabs refreshing at once) gets
`409 refresh_conflict`: retry once. Reuse later than that signs out every device (theft response).

```json
TokenPair = { "access_token": "…", "refresh_token": "…" | null, "token_type": "bearer", "expires_in": 900 }
User      = { "id": "…", "email": "…", "display_name": "…", "created_at": "…" }
```

## Chat ✅

`POST /chat`
```json
// request
{ "message": "Remember I need to finish my AI project tomorrow",
  "conversation_id": null,            // null → new conversation
  "channel": "text" | "voice" }        // voice → shorter, speakable reply
// response 200
{ "conversation_id": "…",
  "user_message":      Message,
  "assistant_message": Message }
Message = { "id", "role": "user"|"assistant"|"system", "content", "channel", "created_at" }
```
Message length: 1–8000 characters. In Phase 4 the response gains `agent_run_id`, `actions[]` and `pending_approvals[]`.

## Conversations ✅

| Method | Path | Response |
|---|---|---|
| GET | `/conversations?limit=20&offset=0` | `200 {items: Conversation[], total}` |
| GET | `/conversations/{id}` | `200 Conversation & {messages: Message[]}` |
| PATCH | `/conversations/{id}` | `{title}` → `200 Conversation` |
| DELETE | `/conversations/{id}` | `204` |

`Conversation = { id, title, created_at, updated_at, message_count }`

---

## Memories 🔜 Phase 3
| Method | Path | Notes |
|---|---|---|
| GET | `/memories?query=&kind=&limit=` | With `query` → semantic search (pgvector) |
| POST | `/memories` | `{content, kind: fact|preference|goal|event|note, importance 1–5, expires_at?}` |
| PATCH | `/memories/{id}` | edit content / importance / pin |
| DELETE | `/memories/{id}` | hard delete, including the embedding |
| GET | `/memories/suggestions` | agent-proposed memories awaiting confirmation |
| POST | `/memories/suggestions/{id}/accept` · `/reject` | |

## Tasks 🔜 Phase 4 (CRUD can arrive with Phase 3)
| Method | Path | Notes |
|---|---|---|
| GET | `/tasks?status=&due_before=` | |
| POST | `/tasks` | `{title, notes?, due_at?, priority: low|medium|high|urgent, remind_at?}` |
| PATCH | `/tasks/{id}` | update / complete |
| DELETE | `/tasks/{id}` | |
| GET | `/plans/daily?date=` | generated daily plan |

## Documents (RAG) 🔜 Phase 3
`POST /documents` (multipart upload, ≤ 20 MB, pdf/txt/md/docx) · `GET /documents` · `DELETE /documents/{id}` · `POST /documents/search {query}`

## Voice 🔜 Phase 2
`POST /voice/transcribe` (multipart audio, server-side STT fallback) → `{text}`.
The main voice path uses `/chat` with `channel: "voice"`.

## Devices & sync 🔜 Phase 2/5
| Method | Path | Notes |
|---|---|---|
| POST | `/devices` | `{name, platform: android|web|windows|wear, push_token?}` |
| GET | `/devices` | connection status, last_seen |
| DELETE | `/devices/{id}` | revokes the device's refresh tokens |
| WS | `/ws?token=` | server → client events: `memory.*`, `task.*`, `notification`, `approval.requested` |

## Agents, approvals & audit 🔜 Phase 4
`GET /agent-runs` · `GET /agent-runs/{id}` (steps, tools used) ·
`GET /approvals?status=pending` · `POST /approvals/{id}/approve` · `POST /approvals/{id}/reject` ·
`GET /audit-log`

## Settings & privacy 🔜 Phase 3
`GET/PATCH /settings` (memory policy, conversation retention days, voice options) ·
`POST /privacy/export` · `DELETE /account`
