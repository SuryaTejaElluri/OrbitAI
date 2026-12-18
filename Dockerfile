# OrbitAI production image: FastAPI backend + the built web dashboard, served from one origin.
# Railway (or any container host) sets PORT; secrets come from environment variables.

# ---- 1. Build the web dashboard ------------------------------------------------------------
FROM node:22-slim AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY web/ ./
RUN npm run build

# ---- 2. Backend runtime --------------------------------------------------------------------
FROM python:3.13-slim AS app
ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1
WORKDIR /app

COPY backend/pyproject.toml ./
COPY backend/app ./app
RUN pip install .

COPY backend/alembic.ini ./
COPY backend/migrations ./migrations
COPY --from=web /web/dist ./web

RUN useradd --create-home --uid 10001 orbit
USER orbit

ENV ORBIT_ENV=production \
    ORBIT_WEB_DIST_DIR=/app/web \
    PORT=8000
EXPOSE 8000

# Apply database migrations, then serve. --proxy-headers: real client IPs behind Railway's proxy
# (used by the sign-in rate limiter).
CMD ["sh", "-c", "alembic upgrade head && exec uvicorn app.main:create_app --factory --host 0.0.0.0 --port ${PORT:-8000} --proxy-headers --forwarded-allow-ips='*'"]
