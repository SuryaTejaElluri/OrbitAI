"""Documents for personal RAG: extract text, chunk, embed, search. Only text is kept, not the file."""

from __future__ import annotations

import asyncio
import io
import re
import uuid
import zipfile
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from xml.etree import ElementTree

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
DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
OCR_MAX_PAGES = 20
# Reads page images and returns their text (the LLM provider's read_images), for scanned PDFs.
Ocr = Callable[[list[bytes]], Awaitable[str]]


def detect_type(filename: str, content_type: str | None) -> str:
    ct = (content_type or "").split(";")[0].strip().lower()
    name = filename.lower()
    if ct in PDF_TYPES or name.endswith(".pdf"):
        return "application/pdf"
    if ct == DOCX or name.endswith(".docx"):
        return DOCX
    if ct in TEXT_TYPES or name.endswith((".txt", ".md", ".markdown", ".csv")):
        return "text/markdown" if name.endswith((".md", ".markdown")) else (ct if ct in TEXT_TYPES else "text/plain")
    raise AppError(415, "unsupported_document", "Upload a PDF, Word (.docx), text or Markdown file.")


_W = "{http://schemas.openxmlformats.org/wordprocessingml/2006/main}"


def docx_text(data: bytes) -> str:
    """Paragraph text from a .docx (tables included), without extra dependencies."""
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            root = ElementTree.fromstring(archive.read("word/document.xml"))
    except (zipfile.BadZipFile, KeyError, ElementTree.ParseError) as exc:
        raise AppError(422, "unreadable_document", "This Word document couldn't be read.") from exc
    paragraphs = []
    for para in root.iter(f"{_W}p"):
        parts = []
        for node in para.iter():
            if node.tag == f"{_W}t" and node.text:
                parts.append(node.text)
            elif node.tag == f"{_W}tab":
                parts.append("\t")
            elif node.tag in (f"{_W}br", f"{_W}cr"):
                parts.append("\n")
        paragraphs.append("".join(parts))
    return "\n".join(paragraphs)


def pdf_pages(data: bytes):
    try:
        from pypdf import PdfReader

        return PdfReader(io.BytesIO(data)).pages
    except Exception as exc:
        raise AppError(422, "unreadable_document", "This PDF couldn't be read.") from exc


def page_images(pages, max_pages: int = OCR_MAX_PAGES, max_side: int = 2000) -> list[bytes]:
    """The largest image of each page as JPEG (scanned PDFs are one picture per page)."""
    from PIL import Image

    out: list[bytes] = []
    for page in list(pages)[:max_pages]:
        try:
            images = [img.image for img in page.images if img.image is not None]
        except Exception:
            continue
        if not images:
            continue
        picture = max(images, key=lambda im: im.width * im.height).convert("RGB")
        picture.thumbnail((max_side, max_side), Image.Resampling.LANCZOS)
        buffer = io.BytesIO()
        picture.save(buffer, "JPEG", quality=85)
        out.append(buffer.getvalue())
    return out


def _tidy(text: str) -> str:
    text = re.sub(r"[ \t]+", " ", text)
    return re.sub(r"\n{3,}", "\n\n", text).strip()


def extract_text(data: bytes, mime: str) -> str:
    """Text of a born-digital document (no OCR). Raises empty_document when there is none."""
    if mime == "application/pdf":
        try:
            text = "\n\n".join((page.extract_text() or "") for page in pdf_pages(data))
        except AppError:
            raise
        except Exception as exc:
            raise AppError(422, "unreadable_document", "This PDF couldn't be read.") from exc
    elif mime == DOCX:
        text = docx_text(data)
    else:
        text = data.decode("utf-8", errors="replace")
    text = _tidy(text)
    if not text:
        raise AppError(422, "empty_document", "No text found in this document.")
    return text[:MAX_CHARS]


async def extract_text_with_ocr(data: bytes, mime: str, ocr: Ocr | None) -> str:
    """Like extract_text, but scanned PDFs (pages that are only pictures) are read with OCR."""
    try:
        return extract_text(data, mime)
    except AppError as exc:
        if exc.code != "empty_document" or mime != "application/pdf":
            raise
    images = await asyncio.to_thread(page_images, pdf_pages(data))
    if not images:
        raise AppError(422, "empty_document", "No text or page images found in this PDF.")
    if ocr is None:
        raise AppError(422, "empty_document", "This looks like a scanned PDF, and text recognition isn't available right now.")
    try:
        text = _tidy(await ocr(images))
    except Exception as exc:
        raise AppError(502, "ocr_unavailable", "Couldn't read the scanned pages right now. Try again.") from exc
    if not text:
        raise AppError(422, "empty_document", "No readable text found in the scanned pages.")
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


async def ingest(
    db: AsyncSession, embedder: Embedder, user_id: uuid.UUID, filename: str, content_type: str | None, data: bytes, *, ocr: Ocr | None = None
) -> Document:
    if len(data) > MAX_BYTES:
        raise AppError(413, "document_too_large", "Documents must be at most 10 MB.")
    mime = detect_type(filename, content_type)
    text = await extract_text_with_ocr(data, mime, ocr)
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
