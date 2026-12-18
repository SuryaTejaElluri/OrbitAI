"""Documents for personal RAG: extract text, chunk, embed, search. Only text is kept, not the file."""

from __future__ import annotations

import io
import re
import uuid
from dataclasses import dataclass

from sqlalchemy import Float, literal, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.errors import AppError, not_found
from app.db.vector import EmbeddingType
from app.embeddings import Embedder, EmbeddingError, cosine
from app.models import Document, DocumentChunk

MAX_BYTES = 10 * 1024 * 1024
MAX_CHARS = 400_000  # ~100k words per document
CHUNK_CHARS = 1200
OVERLAP_CHARS = 200
TEXT_TYPES = {"text/plain", "text/markdown", "text/x-markdown", "text/csv"}
PDF_TYPES = {"application/pdf"}


def detect_type(filename: str, content_type: str | None) -> str:
    ct = (content_type or "").split(";")[0].strip().lower()
    name = filename.lower()
    if ct in PDF_TYPES or name.endswith(".pdf"):
        return "application/pdf"
    if ct in TEXT_TYPES or name.endswith((".txt", ".md", ".markdown", ".csv")):
        return "text/markdown" if name.endswith((".md", ".markdown")) else (ct if ct in TEXT_TYPES else "text/plain")
    raise AppError(415, "unsupported_document", "Upload a PDF, text or Markdown file.")


def extract_text(data: bytes, mime: str) -> str:
    if mime == "application/pdf":
        try:
            from pypdf import PdfReader

            reader = PdfReader(io.BytesIO(data))
            text = "\n\n".join((page.extract_text() or "") for page in reader.pages)
        except Exception as exc:
            raise AppError(422, "unreadable_document", "This PDF couldn't be read.") from exc
    else:
        text = data.decode("utf-8", errors="replace")
    text = re.sub(r"[ \t]+", " ", text)
    text = re.sub(r"\n{3,}", "\n\n", text).strip()
    if not text:
        raise AppError(422, "empty_document", "No text found in this document (scanned PDFs aren't supported yet).")
    return text[:MAX_CHARS]


def chunk_text(text: str, size: int = CHUNK_CHARS, overlap: int = OVERLAP_CHARS) -> list[str]:
    """Split on paragraph/sentence boundaries into ~size-char chunks with some overlap for context."""
    chunks: list[str] = []
    start = 0
    while start < len(text):
        end = min(len(text), start + size)
        if end < len(text):
            window = text[start:end]
            cut = max(window.rfind("\n\n"), window.rfind(". "), window.rfind("\n"))
            if cut > size // 2:
                end = start + cut + 1
        chunk = text[start:end].strip()
        if chunk:
            chunks.append(chunk)
        if end >= len(text):
            break
        start = max(end - overlap, start + 1)
    return chunks


async def ingest(db: AsyncSession, embedder: Embedder, user_id: uuid.UUID, filename: str, content_type: str | None, data: bytes) -> Document:
    if len(data) > MAX_BYTES:
        raise AppError(413, "document_too_large", "Documents must be at most 10 MB.")
    mime = detect_type(filename, content_type)
    text = extract_text(data, mime)
    chunks = chunk_text(text)
    try:
        vectors: list[list[float] | None] = []
        for i in range(0, len(chunks), 256):
            vectors.extend(await embedder.embed(chunks[i : i + 256]))
    except EmbeddingError as exc:
        raise AppError(502, "embedding_unavailable", "Couldn't index the document right now. Try again.") from exc

    document = Document(
        user_id=user_id,
        filename=filename[:255] or "document",
        mime_type=mime,
        size_bytes=len(data),
        chunk_count=len(chunks),
        char_count=len(text),
    )
    db.add(document)
    await db.flush()
    db.add_all(
        DocumentChunk(document_id=document.id, user_id=user_id, chunk_index=i, content=c, embedding=v)
        for i, (c, v) in enumerate(zip(chunks, vectors, strict=True))
    )
    await db.commit()
    return document


@dataclass
class Passage:
    document_id: uuid.UUID
    filename: str
    chunk_index: int
    content: str
    score: float


async def search(db: AsyncSession, embedder: Embedder, user_id: uuid.UUID, query: str, *, limit: int = 5, min_score: float = 0.25) -> list[Passage]:
    try:
        vector = (await embedder.embed([query]))[0]
    except EmbeddingError:
        return []
    if db.bind.dialect.name == "postgresql":
        distance = DocumentChunk.embedding.op("<=>", return_type=Float)(literal(vector, type_=EmbeddingType()))
        rows = await db.execute(
            select(DocumentChunk, Document.filename, distance.label("d"))
            .join(Document, Document.id == DocumentChunk.document_id)
            .where(DocumentChunk.user_id == user_id, DocumentChunk.embedding.is_not(None))
            .order_by(distance)
            .limit(limit)
        )
        scored = [(c, name, 1.0 - float(d)) for c, name, d in rows.all()]
    else:
        rows = await db.execute(
            select(DocumentChunk, Document.filename)
            .join(Document, Document.id == DocumentChunk.document_id)
            .where(DocumentChunk.user_id == user_id, DocumentChunk.embedding.is_not(None))
            .limit(20_000)
        )
        scored = sorted(((c, name, cosine(vector, c.embedding or [])) for c, name in rows.all()), key=lambda x: x[2], reverse=True)[:limit]
    return [Passage(c.document_id, name, c.chunk_index, c.content, round(s, 3)) for c, name, s in scored if s >= min_score]


async def list_documents(db: AsyncSession, user_id: uuid.UUID) -> list[Document]:
    return list((await db.scalars(select(Document).where(Document.user_id == user_id).order_by(Document.created_at.desc()))).all())


async def delete(db: AsyncSession, user_id: uuid.UUID, document_id: uuid.UUID) -> None:
    document = await db.scalar(select(Document).where(Document.id == document_id, Document.user_id == user_id))
    if document is None:
        raise not_found("Document")
    for chunk in (await db.scalars(select(DocumentChunk).where(DocumentChunk.document_id == document.id))).all():
        await db.delete(chunk)
    await db.delete(document)
    await db.commit()
