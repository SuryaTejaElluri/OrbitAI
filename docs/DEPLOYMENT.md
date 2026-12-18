# OrbitAI — Deployment (Railway)

One container serves both the API (`/api/v1`) and the web dashboard (`/`) from the same origin,
built from the repository's `Dockerfile`. The database is Neon PostgreSQL. Railway provides HTTPS.

## What the container does
1. Builds the web dashboard (`web/` → static files).
2. Installs the backend, then on every start runs `alembic upgrade head` (database migrations) and
   starts Uvicorn on Railway's `PORT`, trusting Railway's proxy headers for real client IPs.
3. Runs as a non-root user, with production settings: API docs off, strict security headers
   (CSP, HSTS, no framing), secure cookies, sign-in rate limits.

## First deployment
```powershell
npm install -g @railway/cli
railway login                                  # browser sign-in (you)
railway init --name orbitai                    # creates the project
railway add --service orbitai                  # creates an empty service (if init didn't)
railway link                                   # link this folder to the project/service
powershell -ExecutionPolicy Bypass -File tools\railway-secrets.ps1   # you: copies secrets from backend\.env
railway up --detach                            # build + deploy from this folder
railway domain                                 # public https://…up.railway.app address
```

## Environment variables on Railway
| Variable | Set by | Notes |
|---|---|---|
| `ORBIT_DATABASE_URL` | `tools/railway-secrets.ps1` | Neon connection string (pasted form is fine) |
| `OPENAI_API_KEY` | `tools/railway-secrets.ps1` | Chat + transcription |
| `ORBIT_JWT_SECRET` | `tools/railway-secrets.ps1` | New random value, production only |
| `ORBIT_ENV`, `ORBIT_WEB_DIST_DIR`, `PORT` | Dockerfile | `production`, `/app/web`, `8000` default |

## Recommended Railway settings (dashboard)
- **Region:** Southeast Asia (Singapore), the same region as the Neon database. This keeps voice replies fast.
- **Healthcheck path:** `/api/v1/health`.
- Keep one replica. The sign-in rate limiter is in-memory; move it to Redis before scaling out.

## Updating
`railway up --detach` deploys the current folder. Migrations run automatically on start.

## Android app against the deployed server
```powershell
cd android
.\gradlew.bat installDebug -Porbit.apiBaseUrl=https://YOUR-APP.up.railway.app/api/v1/
```
