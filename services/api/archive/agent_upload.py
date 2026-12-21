"""Bounded MCP chunk receiver: bearer agent authentication, durable staging, shared ingestion."""

import base64
import binascii
import hashlib
import json
import logging
import os
import re
import time
from pathlib import Path
from uuid import UUID

from django.conf import settings
from django.core.files import File
from django.db import transaction
from django.http import JsonResponse
from django.utils import timezone
from django.views.decorators.csrf import csrf_exempt
from django.views.decorators.http import require_http_methods

from .agent_operations import CHUNK_BYTES
from .models import AgentAudit, AgentGrant, Document, DocumentTag
from .storage import InvalidDocument, _sync_parent_directory

logger = logging.getLogger(__name__)


def cleanup_expired_uploads():
    """The maintenance worker expires staging even when an agent never reconnects or its grant was deleted."""
    root = Path(settings.MEDIA_ROOT) / "agent-uploads"
    if not root.exists():
        return
    cutoff = time.time() - 86400
    for folder in root.iterdir():
        if not folder.is_dir():
            continue
        try:
            identifier = UUID(folder.name)
        except ValueError:
            continue
        with transaction.atomic():
            grant = AgentGrant.objects.select_for_update(skip_locked=True).filter(pk=identifier).first()
            if grant is None and AgentGrant.objects.filter(pk=identifier).exists():
                continue  # An upload is currently writing under this grant lock.
            for entry in folder.glob("*.json"):
                if entry.stat().st_mtime < cutoff:
                    entry.with_suffix(".part").unlink(missing_ok=True)
                    entry.unlink(missing_ok=True)
            for entry in folder.iterdir():
                if (entry.suffix == ".tmp" or (entry.suffix == ".part" and not entry.with_suffix(".json").exists())) and entry.stat().st_mtime < cutoff:
                    entry.unlink(missing_ok=True)
            if not any(folder.iterdir()):
                folder.rmdir()


def _summary(document, replay=False):
    return {"document_id": str(document.pk), "status": document.status, "original_sha256": document.original_sha256,
            "original_size": document.original_size, "next_offset": document.original_size, "replayed": replay}


def _queue(identifier):
    from .tasks import queue_document
    try:
        queue_document(identifier)
    except Exception:
        logger.exception("Agent upload saved; queue unavailable; scheduler will reconcile")


def receive(grant, args):
    from .ingestion import ingest_document
    from .mcp_server import _documents
    from .workflows import guarded_tags

    if not isinstance(args, dict) or set(args) != {"upload_id", "filename", "size", "sha256", "offset", "content_base64"}:
        raise ValueError("Provide upload_id, filename, size, sha256, offset and content_base64")
    try:
        upload_id = str(UUID(str(args["upload_id"])))
    except ValueError as exc:
        raise ValueError("Valid upload_id required") from exc
    filename, size, digest, offset, encoded = (args[key] for key in ("filename", "size", "sha256", "offset", "content_base64"))
    if (not isinstance(filename, str) or not 1 <= len(filename) <= 255 or filename in {".", ".."}
            or any(character in filename for character in ("/", "\\", "\0", "\r", "\n"))):
        raise ValueError("Use a filename without directory components")
    if isinstance(size, bool) or not isinstance(size, int) or not 1 <= size <= settings.KAIROS_MAX_UPLOAD_BYTES:
        raise ValueError("File exceeds the upload limit or is empty")
    if not isinstance(digest, str) or not re.fullmatch(r"[0-9a-f]{64}", digest):
        raise ValueError("Provide the SHA-256 of the entire original file")
    if isinstance(offset, bool) or not isinstance(offset, int) or not 0 <= offset < size:
        raise ValueError("Invalid chunk offset")
    if not isinstance(encoded, str) or len(encoded) > ((CHUNK_BYTES + 2) // 3) * 4:
        raise ValueError("Each chunk must be at most 512 KiB")
    try:
        chunk = base64.b64decode(encoded, validate=True)
    except (ValueError, binascii.Error) as exc:
        raise ValueError("Invalid base64 file contents") from exc
    if not chunk or len(chunk) > CHUNK_BYTES or offset + len(chunk) > size:
        raise ValueError("Invalid chunk size")
    reference = f"{grant.pk}:{upload_id}"
    # The grant lock serializes staging changes and final ingestion across API processes, including revocation.
    with transaction.atomic():
        current = AgentGrant.objects.select_for_update(of=("self",)).select_related("owner", "filter_tag").get(pk=grant.pk)
        from .mcp_server import _active
        if not _active(current) or "documents:upload" not in current.scopes:
            raise ValueError("Upload permission expired or was revoked")
        grant = current
        existing = Document.objects.filter(owner_id=grant.owner_id, source=Document.Source.AGENT, source_ref=reference).first()
        if existing:
            if not _documents(grant).filter(pk=existing.pk).exists():
                raise ValueError("Uploaded document is no longer within this grant")
            if existing.original_sha256 != digest or existing.original_size != size or existing.original_name != filename:
                raise ValueError("This upload_id was already used for a different file")
            with (Path(settings.MEDIA_ROOT) / existing.original_path).open("rb") as original:
                original.seek(offset)
                if original.read(len(chunk)) != chunk:
                    raise ValueError("This upload_id was already used for different bytes")
            return existing, _summary(existing, True)
        if grant.filter_tag_id and grant.filter_tag_id in guarded_tags(grant):
            raise ValueError("This filter tag also guards another agent; a person must import this document")
        root = Path(settings.MEDIA_ROOT) / "agent-uploads" / str(grant.pk)
        root.mkdir(parents=True, exist_ok=True)
        # Bounded by four unfinished files per grant, each subject to the normal upload limit.
        for old in root.glob("*.json"):
            if old.stat().st_mtime < time.time() - 86400:
                old.with_suffix(".part").unlink(missing_ok=True)
                old.unlink(missing_ok=True)
        metadata = root / f"{upload_id}.json"
        partial = metadata.with_suffix(".part")
        expected = {"filename": filename, "size": size, "sha256": digest}
        if metadata.exists():
            if json.loads(metadata.read_text()) != expected:
                raise ValueError("This upload_id was already used for a different file")
        else:
            if offset != 0:
                raise ValueError("Upload not found or expired; restart at offset 0")
            if len(list(root.glob("*.json"))) >= 4:
                raise ValueError("Finish an existing upload before starting another (maximum 4)")
            # Write metadata through a rename: a crash never leaves an unreadable JSON session.
            temp = metadata.with_suffix(".tmp")
            with temp.open("w") as stream:
                json.dump(expected, stream)
                stream.flush()
                os.fsync(stream.fileno())
            os.replace(temp, metadata)
            _sync_parent_directory(root)
        present = partial.stat().st_size if partial.exists() else 0
        if offset > present:
            raise ValueError(f"Chunk is out of order; continue at offset {present}")
        if offset < present:
            overlap = min(len(chunk), present - offset)
            with partial.open("rb") as stream:
                stream.seek(offset)
                if stream.read(overlap) != chunk[:overlap]:
                    raise ValueError("Retried chunk differs from the saved bytes")
            chunk = chunk[overlap:]
        if chunk:
            with partial.open("ab") as stream:
                stream.write(chunk)
                stream.flush()
                os.fsync(stream.fileno())
            _sync_parent_directory(root)
        metadata.touch()
        present = partial.stat().st_size
        if present < size:
            return None, {"status": "uploading", "upload_id": upload_id, "next_offset": present}
        actual = hashlib.sha256()
        with partial.open("rb") as stream:
            while block := stream.read(CHUNK_BYTES):
                actual.update(block)
        if actual.hexdigest() != digest:
            partial.unlink(missing_ok=True)
            metadata.unlink(missing_ok=True)
            raise ValueError("File checksum does not match; restart the upload at offset 0")
        try:
            with partial.open("rb") as stream:
                document = ingest_document(grant.owner, File(stream, name=filename), source=Document.Source.AGENT,
                                           source_ref=reference, queue=False)
        except InvalidDocument:
            partial.unlink(missing_ok=True)
            metadata.unlink(missing_ok=True)
            raise
        document.agent_managed = True
        document.save(update_fields=["agent_managed"])
        document.events.update(actor_kind="agent", actor_label=grant.name)
        if grant.filter_tag_id:
            DocumentTag.objects.create(document=document, tag_id=grant.filter_tag_id, origin=DocumentTag.Origin.MODEL)
        # Cleanup only after the row is durable. A retry of a lost response returns that same document.
        def committed():
            partial.unlink(missing_ok=True)
            metadata.unlink(missing_ok=True)
            _queue(document.pk)
        transaction.on_commit(committed, robust=True)
        return document, _summary(document)


@csrf_exempt
@require_http_methods(["POST"])
def upload(request):
    """The API storage side of MCP upload; session and personal API credentials never authorize it."""
    from .mcp_server import _active, AGENT_PREFIXES

    header = request.META.get("HTTP_AUTHORIZATION", "")
    token = header[7:] if header.startswith("Bearer ") else ""
    if not token.startswith(AGENT_PREFIXES) or len(token) > 100:
        return JsonResponse({"error": "Agent bearer token required"}, status=401)
    grant = AgentGrant.objects.select_related("owner").filter(token_hash=hashlib.sha256(token.encode()).hexdigest()).first()
    if not _active(grant):
        return JsonResponse({"error": "Invalid or expired agent token"}, status=401)
    if "documents:upload" not in grant.scopes:
        AgentAudit.objects.create(grant=grant, action="upload_document", outcome="denied")
        return JsonResponse({"error": "Tool is not permitted for this agent"}, status=403)
    # A hostile request must not force a large JSON allocation before the chunk bound is checked.
    try:
        if int(request.META.get("CONTENT_LENGTH") or 0) > 2 * CHUNK_BYTES:
            return JsonResponse({"error": "Each chunk must be at most 512 KiB"}, status=413)
        body = request.read(2 * CHUNK_BYTES + 1)
        if len(body) > 2 * CHUNK_BYTES:
            return JsonResponse({"error": "Each chunk must be at most 512 KiB"}, status=413)
        args = json.loads(body)
        document, result = receive(grant, args)
    except (ValueError, UnicodeDecodeError) as exc:
        AgentAudit.objects.create(grant=grant, action="upload_document", outcome="error")
        return JsonResponse({"error": str(exc)}, status=400)
    AgentGrant.objects.filter(pk=grant.pk).update(last_used_at=timezone.now())
    # Each received chunk is independently authenticated and audited, even if called outside the MCP process.
    AgentAudit.objects.create(grant=grant, action="receive_upload_chunk", document=document, outcome="ok")
    return JsonResponse(result, status=202 if document else 200)
