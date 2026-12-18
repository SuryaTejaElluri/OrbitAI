# OrbitAI — Database Schema

PostgreSQL 16 + `pgvector`. Every user-owned table has `user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE` and an index on it. Primary keys are UUIDs; timestamps are `timestamptz` (UTC).

Isolation: every service query filters on `user_id` taken from the authenticated token. Phase 3 adds Postgres row-level security as a second safeguard.

**Legend:** ✅ created in Phase 1 · 🔜 later phase

## Identity

### users ✅
| column | type | notes |
|---|---|---|
| id | uuid PK | |
| email | varchar(320) UNIQUE | stored lower-cased |
| password_hash | varchar(255) | Argon2id |
| display_name | varchar(100) null | |
| is_active | bool default true | |
| created_at, updated_at | timestamptz | |

### refresh_tokens ✅
| column | type | notes |
|---|---|---|
| id | uuid PK | |
| user_id | uuid FK | |
| token_hash | varchar(64) UNIQUE | SHA-256 of the opaque token; raw token never stored |
| device_name | varchar(100) null | |
| expires_at | timestamptz | |
| revoked_at | timestamptz null | set when rotated or logged out |
| revoke_reason | varchar(16) null | `rotated`, `logout` or `reuse` (migration 0002) |
| created_at | timestamptz | |

### devices ✅ P2 (migration 0003)
`id, user_id, installation_id (unique per user), name, platform (android|web|windows|wear), app_version, push_token (FCM, set in Phase 4), last_seen_at, created_at`

### user_settings 🔜 P3
`user_id PK/FK, memory_auto_suggest bool, conversation_retention_days int null, voice_reply_style, timezone, updated_at`

## Conversations

### conversations ✅
`id, user_id, title varchar(200), created_at, updated_at` — index `(user_id, updated_at desc)`

### messages ✅
| column | type | notes |
|---|---|---|
| id | uuid PK | |
| conversation_id | uuid FK → conversations ON DELETE CASCADE | |
| user_id | uuid FK | denormalised for scoping |
| role | varchar(16) | user / assistant / system / tool |
| content | text | |
| channel | varchar(16) | text / voice |
| model | varchar(64) null | LLM model used for assistant messages |
| created_at | timestamptz | index `(conversation_id, created_at)` |

## Memory & RAG 🔜 P3

### memories ✅ (migration 0004)
`id, user_id, content text, kind (fact|preference|goal|event|note), importance smallint 1–5, source (explicit|manual), pinned bool, embedding vector(768) null, source_message_id null, created_at, updated_at`
Indexes: HNSW on `embedding vector_cosine_ops` (PostgreSQL), `(user_id, created_at)`.

### memory_suggestions
`id, user_id, content, kind, reason, source_message_id, status (pending|accepted|rejected), created_at`

### documents
`id, user_id, filename, mime_type, size_bytes, storage_path, sha256, status (pending|indexed|failed), created_at`

### document_chunks
`id, document_id FK, user_id, chunk_index, content, token_count, embedding vector(768)` — HNSW index

## Tasks 🔜 P3/P4

### tasks
`id, user_id, title, notes, status (todo|in_progress|done|cancelled), priority (low|medium|high|urgent), due_at null, completed_at null, source (manual|agent), created_at, updated_at` — index `(user_id, status, due_at)`

### reminders
`id, user_id, task_id null FK, message, remind_at, status (scheduled|sent|cancelled), delivered_via, created_at` — index `(status, remind_at)`

## Agents, tools & audit 🔜 P4

### agent_runs
`id, user_id, conversation_id, trigger_message_id, graph_path jsonb, status, error, started_at, finished_at`

### tool_executions (audit log)
`id, user_id, agent_run_id, tool_name, risk_level (low|sensitive|irreversible), arguments jsonb (redacted), result jsonb, status (success|failed|awaiting_approval|rejected), approval_id null, device_id null, created_at`

### approvals
`id, user_id, agent_run_id, tool_name, summary, arguments jsonb, status (pending|approved|rejected|expired), decided_at, expires_at, created_at`

### notifications
`id, user_id, title, body, kind, payload jsonb, read_at, created_at`
