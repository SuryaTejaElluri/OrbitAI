"""Documents for personal RAG (upload, list, search, delete)."""

from __future__ import annotations

import uuid
from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, File, Response, UploadFile, status
from pydantic import BaseModel, ConfigDict, Field

from app.api.deps import CurrentUser, DbSession, EmbedderDep, LLMDep
from app.services import document_service

router = APIRouter(prefix="/documents", tags=["documents"])


class DocumentOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: uuid.UUID
    filename: str
    mime_type: str
    size_bytes: int
    chunk_count: int
    char_count: int
    created_at: datetime


class SearchIn(BaseModel):
    model_config = ConfigDict(extra="forbid")

    query: str = Field(min_length=1, max_length=500)
    limit: int = Field(default=5, ge=1, le=20)


class PassageOut(BaseModel):
    document_id: uuid.UUID
    filename: str
    part: int
    content: str
    score: float


@router.post("", response_model=DocumentOut, status_code=status.HTTP_201_CREATED)
async def upload(user: CurrentUser, db: DbSession, embedder: EmbedderDep, llm: LLMDep, file: Annotated[UploadFile, File()]) -> DocumentOut:
    data = await file.read(document_service.MAX_BYTES + 1)
    ocr = getattr(llm, "read_images", None)  # scanned PDFs: page pictures -> text
    document = await document_service.ingest(db, embedder, user.id, file.filename or "document", file.content_type, data, ocr=ocr)
    return DocumentOut.model_validate(document)


@router.get("", response_model=list[DocumentOut])
async def list_documents(user: CurrentUser, db: DbSession) -> list[DocumentOut]:
    return [DocumentOut.model_validate(d) for d in await document_service.list_documents(db, user.id)]


@router.post("/search", response_model=list[PassageOut])
async def search(body: SearchIn, user: CurrentUser, db: DbSession, embedder: EmbedderDep) -> list[PassageOut]:
    passages = await document_service.search(db, embedder, user.id, body.query, limit=body.limit)
    return [PassageOut(document_id=p.document_id, filename=p.filename, part=p.chunk_index + 1, content=p.content, score=p.score) for p in passages]


@router.delete("/{document_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete(document_id: uuid.UUID, user: CurrentUser, db: DbSession) -> Response:
    await document_service.delete(db, user.id, document_id)
    return Response(status_code=status.HTTP_204_NO_CONTENT)
