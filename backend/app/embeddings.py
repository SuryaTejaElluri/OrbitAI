"""Text embeddings for semantic memory search. Add providers by implementing Embedder."""

from __future__ import annotations

import hashlib
import logging
import math
import re
from collections.abc import Sequence
from typing import Any, Protocol

from app.core.config import Settings

logger = logging.getLogger("orbit.embeddings")

# Changing this needs a migration (the pgvector column has a fixed size).
EMBEDDING_DIM = 768


class EmbeddingError(Exception):
    """The embedding provider failed or isn't configured."""


class Embedder(Protocol):
    name: str

    async def embed(self, texts: Sequence[str]) -> list[list[float]]: ...


class OpenAIEmbedder:
    name = "openai"

    def __init__(self, *, api_key: str, model: str, timeout_seconds: float, client: Any | None = None) -> None:
        from openai import AsyncOpenAI

        self._client = client or AsyncOpenAI(api_key=api_key, timeout=timeout_seconds, max_retries=2)
        self._model = model

    async def embed(self, texts: Sequence[str]) -> list[list[float]]:
        try:
            result = await self._client.embeddings.create(model=self._model, input=list(texts), dimensions=EMBEDDING_DIM)
        except Exception as exc:
            logger.warning("Embedding request failed: %s", type(exc).__name__)
            raise EmbeddingError("Embedding failed.") from exc
        return [list(item.embedding) for item in sorted(result.data, key=lambda d: d.index)]


_STOPWORDS = frozenset(
    "a an the and or but to of in on at for with is are was were be been my me i you your it that this "
    "what did do does ask asked tell remember please can could would will".split()
)


class HashingEmbedder:
    """Offline embedder for tests and development: shared words -> similar vectors."""

    name = "hashing"

    async def embed(self, texts: Sequence[str]) -> list[list[float]]:
        return [self._one(t) for t in texts]

    @staticmethod
    def _one(text: str) -> list[float]:
        vec = [0.0] * EMBEDDING_DIM
        for word in re.findall(r"[a-z0-9]+", text.lower()):
            if word in _STOPWORDS:
                continue
            word = word[:-1] if len(word) > 3 and word.endswith("s") else word  # crude plural folding
            digest = hashlib.sha256(word.encode()).digest()
            index = int.from_bytes(digest[:4], "big") % EMBEDDING_DIM
            vec[index] += 1.0 if digest[4] % 2 == 0 else -1.0
        norm = math.sqrt(sum(v * v for v in vec)) or 1.0
        return [v / norm for v in vec]


class UnconfiguredEmbedder:
    name = "unconfigured"

    async def embed(self, texts: Sequence[str]) -> list[list[float]]:
        raise EmbeddingError("No embedding provider is configured.")


def cosine(a: Sequence[float], b: Sequence[float]) -> float:
    dot = sum(x * y for x, y in zip(a, b, strict=False))
    na = math.sqrt(sum(x * x for x in a))
    nb = math.sqrt(sum(y * y for y in b))
    return dot / (na * nb) if na and nb else 0.0


def build_embedder(settings: Settings) -> Embedder:
    if settings.embedding_provider == "fake":
        return HashingEmbedder()
    key = settings.openai_api_key.get_secret_value() if settings.openai_api_key else ""
    if not key:
        return UnconfiguredEmbedder()
    return OpenAIEmbedder(api_key=key, model=settings.openai_embedding_model, timeout_seconds=settings.llm_timeout_seconds)
