"""Additional MCP operations. All callers have already checked the tool's individual scope."""

import json
from datetime import date
from uuid import UUID

import httpx
from django.conf import settings
from django.db import IntegrityError, transaction
from django.utils import timezone
from mcp.server.auth.middleware.auth_context import get_access_token
from mcp.types import Tool

from . import history
from .custom_field_views import field_json, normalize_value
from .models import (Correspondent, CustomField, CustomFieldValue, Document, DocumentNote,
                     DocumentTag, DocumentType, Tag)

CHUNK_BYTES = 512 * 1024


def tool(scope, name, description, properties, required=()):
    return scope, Tool(name=name, description=description, inputSchema={
        "type": "object", "properties": properties, "required": list(required), "additionalProperties": False,
    })


ID = {"type": "string", "format": "uuid"}
TEXT = {"type": "string"}
EDIT_FIELDS = {"title", "document_date", "custom_fields"}
TASK_FIELDS = {"action_status", "action_due_date", "action_note"}
TOOLS = dict([
    ("upload_document", tool("documents:upload", "upload_document",
        "Upload original bytes in base64 chunks of at most 512 KiB, in order. Supply one stable upload_id UUID, "
        "filename, total size and SHA-256 for the entire file on every call. Start offset at 0; continue at next_offset. "
        "Repeat an identical chunk after a lost response. The final chunk saves the original and queues OCR. "
        "Partial uploads expire after 24 hours. Never send a local path or URL as file contents.",
        {"upload_id": ID, "filename": {"type": "string", "minLength": 1, "maxLength": 255},
         "size": {"type": "integer", "minimum": 1}, "sha256": {"type": "string", "pattern": "^[0-9a-f]{64}$"},
         "offset": {"type": "integer", "minimum": 0},
         "content_base64": {"type": "string", "maxLength": ((CHUNK_BYTES + 2) // 3) * 4}},
        ("upload_id", "filename", "size", "sha256", "offset", "content_base64"))),
    ("get_document", tool("documents:details", "get_document",
        "Read filing, follow-up, original checksum/size, processing problems, custom fields and one page of notes. "
        "Does not return original bytes or OCR text. Notes are paginated separately with notes_offset.",
        {"document_id": ID, "notes_offset": {"type": "integer", "minimum": 0}}, ("document_id",))),
    ("update_document_details", tool("documents:edit", "update_document_details",
        "Set title, document_date (ISO date or null), or custom_fields (field-ID to typed value or null). "
        "Provide expected with the same keys and their current values from get_document to prevent stale overwrites. "
        "Custom field values in expected use the values returned by get_document. Unspecified fields stay unchanged.",
        {"document_id": ID, "changes": {"type": "object"}, "expected": {"type": "object"}},
        ("document_id", "changes", "expected"))),
    ("set_document_follow_up", tool("documents:tasks", "set_document_follow_up",
        "Set action_status (none/open/done), action_due_date (ISO date or null), or action_note. "
        "Provide expected with the same keys and current values to prevent stale overwrites. This records a follow-up, not a payment.",
        {"document_id": ID, "changes": {"type": "object"}, "expected": {"type": "object"}},
        ("document_id", "changes", "expected"))),
    ("add_document_note", tool("documents:edit", "add_document_note",
        "Add a note with a stable note_id UUID for safe retries. Existing notes are never replaced.",
        {"document_id": ID, "note_id": ID, "body": {"type": "string", "minLength": 1, "maxLength": 2000}},
        ("document_id", "note_id", "body"))),
    ("list_custom_fields", tool("documents:edit", "list_custom_fields",
        "List existing custom-field definitions, 200 per page. Names are account-wide, like filing options.",
        {"offset": {"type": "integer", "minimum": 0}})),
    ("create_filing_option", tool("filing:create", "create_filing_option",
        "Create or reuse a tag, sender (correspondent), document type, or typed custom field by exact name. "
        "Does not create matching rules, change existing definitions, share, or assign anything to a document.",
        {"kind": {"type": "string", "enum": ["tag", "correspondent", "document_type", "custom_field"]},
         "name": {"type": "string", "minLength": 1, "maxLength": 100},
         "field_type": {"type": "string", "enum": ["text", "number", "date", "boolean"]}}, ("kind", "name"))),
    ("retry_document_processing", tool("documents:process", "retry_document_processing",
        "Retry a failed document or one whose worker stalled. Ready or actively processing documents are refused.",
        {"document_id": ID}, ("document_id",))),
])


def iso(value):
    return value.isoformat() if value is not None else None


def details(document, notes_offset=0):
    from .processing_status import processing_summary

    notes = list(document.notes.all()[notes_offset:notes_offset + 51])
    values = document.custom_values.select_related("field").all()
    return {
        "document_id": str(document.pk), "title": document.title, "document_date": iso(document.document_date),
        "original_name": document.original_name, "original_sha256": document.original_sha256,
        "original_size": document.original_size, "source": document.source, "status": document.status,
        "processing_error": document.error, "processing_warning": document.processing_warning or None,
        "processing": processing_summary(Document.objects.filter(pk=document.pk)),
        "action_status": document.action_status, "action_due_date": iso(document.action_due_date),
        "action_note": document.action_note, "action_completed_at": iso(document.action_completed_at),
        "tags": [{"id": str(link.tag_id), "name": link.tag.name} for link in document.tag_links.select_related("tag")],
        "correspondent": {"id": str(document.correspondent_id), "name": document.correspondent.name} if document.correspondent_id else None,
        "document_type": {"id": str(document.document_type_id), "name": document.document_type.name} if document.document_type_id else None,
        "custom_fields": {str(value.field_id): field_json(value.field, value.value)["value"] for value in values},
        "notes": [{"id": str(note.pk), "body": note.body, "created_at": iso(note.created_at)} for note in notes[:50]],
        "next_notes_offset": notes_offset + 50 if len(notes) > 50 else None,
    }


def _date(value):
    if value is None:
        return None
    if not isinstance(value, str) or len(value) != 10:
        raise ValueError("Use an ISO date (YYYY-MM-DD) or null")
    return date.fromisoformat(value)


def _update(grant, name, args, documents):
    allowed = EDIT_FIELDS if name == "update_document_details" else TASK_FIELDS
    changes, expected = args.get("changes"), args.get("expected")
    if (not isinstance(changes, dict) or not changes or set(changes) - allowed
            or not isinstance(expected, dict) or set(changes) != set(expected)):
        raise ValueError("Provide supported changes and matching expected values")
    normalized = {}
    for key, value in changes.items():
        if key == "title":
            if not isinstance(value, str) or not 1 <= len(value.strip()) <= 300:
                raise ValueError("Title must be 1–300 characters")
            normalized[key] = value.strip()
        elif key in {"document_date", "action_due_date"}:
            normalized[key] = _date(value)
        elif key == "action_status":
            if not isinstance(value, str) or value not in Document.ActionStatus.values:
                raise ValueError("Invalid action status")
            normalized[key] = value
        elif key == "action_note":
            if not isinstance(value, str) or len(value.strip()) > 500:
                raise ValueError("Action note must be at most 500 characters")
            normalized[key] = value.strip()
        else:
            if not isinstance(value, dict) or not 1 <= len(value) <= 100:
                raise ValueError("Provide up to 100 custom fields by ID")
            if not isinstance(expected[key], dict) or set(expected[key]) != set(value):
                raise ValueError("Provide expected values for the same custom fields")
            canonical, canonical_expected = {}, {}
            for field_id, field_value in value.items():
                try:
                    identifier = str(UUID(field_id))
                except (ValueError, TypeError, AttributeError) as exc:
                    raise ValueError("Invalid custom field ID") from exc
                if identifier in canonical:
                    raise ValueError("Custom field IDs must be distinct")
                canonical[identifier] = field_value
                canonical_expected[identifier] = expected[key][field_id]
            normalized[key] = canonical
            expected = {**expected, key: canonical_expected}
    with transaction.atomic():
        # REST custom-field changes lock definitions before the document. Use the same order.
        fields = {}
        values = {}
        for field_id, value in sorted(normalized.get("custom_fields", {}).items()):
            field = CustomField.objects.select_for_update().filter(owner_id=grant.owner_id, pk=field_id).first()
            if field is None:
                raise ValueError("Custom field not found")
            fields[field_id] = field
            values[field_id] = normalize_value(field.kind, value) if value is not None else None
        document = documents(grant).select_for_update().filter(pk=args["document_id"]).first()
        if document is None:
            raise ValueError("Document not found within this grant")
        before = history.snapshot(document)
        if "custom_fields" in normalized:
            current = {str(item.field_id): field_json(item.field, item.value)["value"]
                       for item in document.custom_values.select_related("field")}
            if any(current.get(key) != expected["custom_fields"][key] for key in fields):
                raise ValueError("Document changed; read it again before saving")
        for key in normalized.keys() - {"custom_fields"}:
            current = getattr(document, key)
            if isinstance(current, date):
                current = iso(current)
            if current != expected[key]:
                raise ValueError("Document changed; read it again before saving")
        changed = []
        extras = []
        for key, value in normalized.items():
            if key == "custom_fields":
                for field_id, field in fields.items():
                    if values[field_id] is None:
                        CustomFieldValue.objects.filter(document=document, field=field).delete()
                    else:
                        CustomFieldValue.objects.update_or_create(document=document, field=field, defaults={"value": values[field_id]})
                continue
            old = getattr(document, key)
            if old != value:
                setattr(document, key, value)
                changed.append(key)
                if key in TASK_FIELDS:
                    extras.append({"field": key, "from": None if key == "action_note" else iso(old) if isinstance(old, date) else old,
                                   "to": "updated" if key == "action_note" else iso(value) if isinstance(value, date) else value})
                if key == "action_status":
                    document.action_completed_at = timezone.now() if value == Document.ActionStatus.DONE else None
                    changed.append("action_completed_at")
            if key == "document_date":
                # Detection must not undo an explicit agent date. The history still identifies the agent.
                document.document_date_origin = Document.DateOrigin.MANUAL
                changed.append("document_date_origin")
        document.agent_managed = True
        document.save(update_fields=[*changed, "agent_managed"])
        event = history.record(document, before, actor_label=grant.name, actor_kind=history.Kind.AGENT, extra=extras)
    if event:
        from .mcp_server import _run_updated_workflows
        _run_updated_workflows(grant, document)
    # A write permission never implicitly grants notes, custom values or processing error text.
    return document, {"document_id": str(document.pk), "updated": bool(event)}


def execute(grant, name, args, documents):
    if name == "upload_document":
        if (set(args) != {"upload_id", "filename", "size", "sha256", "offset", "content_base64"}
                or not isinstance(args.get("content_base64"), str)
                or len(args["content_base64"]) > ((CHUNK_BYTES + 2) // 3) * 4):
            raise ValueError("Each chunk must be at most 512 KiB")
        if not isinstance(args.get("filename"), str) or not 1 <= len(args["filename"]) <= 255:
            raise ValueError("Use a filename without directory components")
        access = get_access_token()
        if access is None:
            raise ValueError("Agent authentication required")
        # Original storage belongs to the API service; MCP keeps its read-only media mount.
        # Never follow redirects with the bearer credential and never accept a client-controlled destination.
        try:
            response = httpx.post(f"{settings.KAIROS_INTERNAL_API_ORIGIN}/api/agent-upload", json=args, timeout=60,
                                  headers={"Authorization": f"Bearer {access.token}",
                                           "Host": httpx.URL(settings.PUBLIC_ORIGIN).netloc.decode()},
                                  follow_redirects=False, trust_env=False)
            payload = response.json()
        except (httpx.HTTPError, ValueError) as exc:
            raise ValueError("Upload service unavailable; retry the identical chunk with the same upload_id") from exc
        if not isinstance(payload, dict) or response.status_code not in (200, 201, 202, 400, 401, 403, 409, 413):
            raise ValueError("Upload service unavailable; retry the identical chunk with the same upload_id")
        document = documents(grant).filter(pk=payload.get("document_id")).first() if payload.get("document_id") else None
        return document, payload
    if name == "create_filing_option":
        kinds = {"tag": Tag, "correspondent": Correspondent, "document_type": DocumentType, "custom_field": CustomField}
        kind, value = args.get("kind"), args.get("name")
        if not isinstance(kind, str) or kind not in kinds or not isinstance(value, str) or not 1 <= len(value.strip()) <= 100:
            raise ValueError("Choose a filing kind and a name of 1–100 characters")
        if kind == "custom_field":
            if not isinstance(args.get("field_type"), str) or args["field_type"] not in CustomField.Kind.values:
                raise ValueError("Choose a custom field type")
        elif "field_type" in args:
            raise ValueError("field_type is only for custom fields")
        # Serialize with the owner's other taxonomy creation paths; resolve existing names without mutation.
        from django.contrib.auth import get_user_model
        with transaction.atomic():
            get_user_model().objects.select_for_update().get(pk=grant.owner_id)
            matches = list(kinds[kind].objects.filter(owner_id=grant.owner_id, name__iexact=value.strip())[:2])
            if len(matches) > 1:
                raise ValueError("Several filing options have this name; choose a different name")
            if matches:
                item = matches[0]
                if kind == "custom_field" and item.kind != args["field_type"]:
                    raise ValueError("An existing custom field has a different type")
            else:
                options = {"kind": args["field_type"]} if kind == "custom_field" else {}
                item = kinds[kind].objects.create(owner_id=grant.owner_id, name=value.strip(), **options)
        return None, {"id": str(item.pk), "name": item.name, "kind": kind, "created": not bool(matches)}
    if name == "list_custom_fields":
        offset = args.get("offset", 0)
        if isinstance(offset, bool) or not isinstance(offset, int) or not 0 <= offset <= 1_000_000:
            raise ValueError("Invalid offset")
        page = list(CustomField.objects.filter(owner_id=grant.owner_id)[offset:offset + 201])
        return None, {"fields": [field_json(field) for field in page[:200]], "next_offset": offset + 200 if len(page) > 200 else None}
    try:
        identifier = UUID(str(args.get("document_id")))
    except (ValueError, TypeError, AttributeError) as exc:
        raise ValueError("Valid document_id required") from exc
    document = documents(grant).filter(pk=identifier).first()
    if document is None:
        raise ValueError("Document not found within this grant")
    if name == "get_document":
        offset = args.get("notes_offset", 0)
        if isinstance(offset, bool) or not isinstance(offset, int) or not 0 <= offset <= 1_000_000:
            raise ValueError("Invalid notes offset")
        return document, details(document, offset)
    if name in {"update_document_details", "set_document_follow_up"}:
        return _update(grant, name, args, documents)
    if name == "add_document_note":
        body = args.get("body")
        note_id = args.get("note_id")
        if not isinstance(body, str) or not 1 <= len(body.strip()) <= 2000:
            raise ValueError("Note must be 1–2000 characters")
        try:
            note_id = UUID(str(note_id))
        except ValueError as exc:
            raise ValueError("Valid note_id required") from exc
        with transaction.atomic():
            document = documents(grant).select_for_update().filter(pk=identifier).first()
            if document is None:
                raise ValueError("Document not found within this grant")
            try:
                with transaction.atomic():
                    note, created = DocumentNote.objects.get_or_create(pk=note_id, defaults={
                        "document": document, "author_id": grant.owner_id, "body": body.strip(),
                    })
            except IntegrityError as exc:
                raise ValueError("This note_id is already in use") from exc
            if note.document_id != document.pk or note.author_id != grant.owner_id or note.body != body.strip():
                raise ValueError("This note_id is already in use")
            document.agent_managed = True
            document.save(update_fields=["agent_managed"])
            if created:
                history.record(document, history.snapshot(document), actor_label=grant.name, actor_kind=history.Kind.AGENT,
                               extra=[{"field": "note_added", "id": str(note_id), "from": None, "to": "added"}])
        return document, {"document_id": str(document.pk), "note_id": str(note_id), "created": created}
    if name == "retry_document_processing":
        from .tasks import processing_stalled, queue_document, release_claim
        with transaction.atomic():
            document = documents(grant).select_for_update().filter(pk=identifier).first()
            if document is None:
                raise ValueError("Document not found within this grant")
            if document.status != Document.Status.FAILED and not processing_stalled(document):
                raise ValueError("Only failed or stalled documents can be retried")
            previous = document.status
            document.status, document.error = Document.Status.PENDING, ""
            document.processing_started_at, document.queued_at = None, None
            document.processing_interruptions = 0
            document.save(update_fields=["status", "error", "processing_started_at", "queued_at", "processing_interruptions"])
            release_claim(document)
            history.record(document, history.snapshot(document), actor_label=grant.name, actor_kind=history.Kind.AGENT,
                           extra=[{"field": "processing", "from": previous, "to": "pending"}])
        try:
            queue_document(document.pk)
        except Exception:
            # The existing scheduler reconciles unsent pending documents.
            pass
        return document, {"document_id": str(document.pk), "status": "pending"}
    raise ValueError("Unknown tool")
