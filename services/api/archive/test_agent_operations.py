import base64
import hashlib
import json
from datetime import timedelta
from io import BytesIO
from unittest.mock import patch
from uuid import uuid4

import httpx
import pytest
from asgiref.sync import async_to_sync
from django.contrib.auth import get_user_model
from django.test import Client
from django.utils import timezone
from mcp.server.auth.provider import AccessToken
from pypdf import PdfWriter

from archive.agent_operations import CHUNK_BYTES, TOOLS
from archive.agent_upload import receive
from archive.classification import apply_rules
from archive.mcp_server import _call, _execute, _list_allowed
from archive.models import (AgentAudit, AgentGrant, ClassificationRule, CustomField, CustomFieldValue,
                            Document, DocumentNote, DocumentTag, Tag, Workflow, WorkflowRun)
from archive.workflows import run_for_document

pytestmark = pytest.mark.django_db(transaction=True)


@pytest.fixture
def context(settings, tmp_path):
    settings.MEDIA_ROOT = tmp_path
    owner = get_user_model().objects.create_user("owner", password="secure-password-1")
    other = get_user_model().objects.create_user("other", password="secure-password-2")
    token = "kaia_" + "a" * 43
    grant = AgentGrant.objects.create(owner=owner, name="Importer", token_hash=hashlib.sha256(token.encode()).hexdigest(),
                                      scopes=sorted({scope for scope, _ in TOOLS.values()} | {"documents:search"}),
                                      expires_at=timezone.now() + timedelta(days=1))
    doc = Document.objects.create(owner=owner, title="Invoice", original_name="invoice.pdf", original_path="originals/x.pdf",
                                  original_mime="application/pdf", original_sha256="0" * 64, original_size=10, status="ready")
    return owner, other, grant, token, doc


def pdf_bytes():
    stream = BytesIO()
    writer = PdfWriter()
    writer.add_blank_page(width=200, height=200)
    writer.write(stream)
    return stream.getvalue()


def upload_args(data=None, **changes):
    data = pdf_bytes() if data is None else data
    args = {"upload_id": str(uuid4()), "filename": "invoice.pdf", "size": len(data),
            "sha256": hashlib.sha256(data).hexdigest(), "offset": 0,
            "content_base64": base64.b64encode(data).decode()}
    return {**args, **changes}


def call(grant, name, args):
    with patch("archive.mcp_server._grant", return_value=grant):
        return async_to_sync(_call)(name, args)


def test_scope_listing_and_every_new_tool_denied_to_legacy_agent(context):
    _, _, grant, _, doc = context
    grant.scopes = ["documents:search"]
    with patch("archive.mcp_server._grant", return_value=grant):
        assert [item.name for item in async_to_sync(_list_allowed)()] == ["search_documents"]
    for name in TOOLS:
        response = call(grant, name, {"document_id": str(doc.pk)})
        assert response.is_error
        assert response.structured_content["error"] == "Tool is not permitted for this agent"
    assert AgentAudit.objects.filter(grant=grant, outcome="denied").count() == len(TOOLS)


def test_new_scopes_available_in_owner_grant_creation(context):
    owner, _, _, _, _ = context
    client = Client()
    client.force_login(owner)
    scopes = sorted({scope for scope, _ in TOOLS.values()})
    response = client.post("/api/agents", json.dumps({"name": "New agent", "password": "secure-password-1", "scopes": scopes}),
                           content_type="application/json")
    assert response.status_code == 201
    assert response.json()["scopes"] == scopes


def test_upload_chunks_retry_restart_and_integrity(context, settings):
    owner, _, grant, _, _ = context
    data = pdf_bytes()
    first = upload_args(data, content_base64=base64.b64encode(data[:100]).decode())
    saved, response = receive(grant, first)
    assert saved is None and response["next_offset"] == 100
    assert receive(grant, first)[1] == response
    with pytest.raises(ValueError, match="out of order"):
        receive(grant, {**first, "offset": 120})
    with pytest.raises(ValueError, match="differs"):
        receive(grant, {**first, "content_base64": base64.b64encode(b"wrong").decode()})
    final = {**first, "offset": 100, "content_base64": base64.b64encode(data[100:]).decode()}
    with patch("archive.agent_upload._queue") as queued:
        saved, response = receive(grant, final)
    assert saved.owner_id == owner.pk and saved.source == "agent" and saved.agent_managed
    assert response["status"] == "pending" and response["next_offset"] == len(data)
    assert (settings.MEDIA_ROOT / saved.original_path).read_bytes() == data
    assert saved.events.get().actor_kind == "agent" and saved.events.get().actor_label == grant.name
    queued.assert_called_once_with(saved.pk)
    assert not list((settings.MEDIA_ROOT / "agent-uploads" / str(grant.pk)).glob("*.part"))
    replay, response = receive(grant, final)
    assert replay.pk == saved.pk and response["replayed"]
    assert Document.objects.filter(source="agent").count() == 1
    with pytest.raises(ValueError, match="different file"):
        receive(grant, {**final, "sha256": "0" * 64})
    with pytest.raises(ValueError, match="different bytes"):
        receive(grant, {**final, "content_base64": base64.b64encode(b"bad").decode()})


def test_upload_scoped_and_cross_agent_ids_do_not_collide(context):
    owner, _, grant, _, _ = context
    tag = Tag.objects.create(owner=owner, name="Project")
    grant.filter_tag = tag
    grant.save()
    with patch("archive.agent_upload._queue"):
        doc, _ = receive(grant, upload_args())
    assert DocumentTag.objects.filter(document=doc, tag=tag, origin="model").exists()
    reader = AgentGrant.objects.create(owner=owner, name="Reader", token_hash="b" * 64, filter_tag=tag, scopes=["documents:search"])
    with pytest.raises(ValueError, match="guards another agent"):
        receive(grant, upload_args())
    reader.delete()
    DocumentTag.objects.filter(document=doc).delete()
    with pytest.raises(ValueError, match="no longer within"):
        receive(grant, upload_args(upload_id=doc.source_ref.split(":")[1]))


@pytest.mark.parametrize("changes", [
    {"filename": "../secret.pdf"}, {"filename": "x\\y.pdf"}, {"size": True}, {"size": 0},
    {"offset": True}, {"sha256": []}, {"content_base64": "not base64"},
    {"content_base64": base64.b64encode(b"x" * (CHUNK_BYTES + 1)).decode()},
])
def test_upload_invalid_inputs_never_create_documents(context, changes):
    _, _, grant, _, _ = context
    with pytest.raises(ValueError):
        receive(grant, upload_args(**changes))
    assert not Document.objects.filter(source="agent").exists()


def test_checksum_invalid_format_and_quota(context):
    _, _, grant, _, _ = context
    with pytest.raises(ValueError, match="checksum"):
        receive(grant, upload_args(sha256="0" * 64))
    with pytest.raises(ValueError):
        receive(grant, upload_args(b"invalid file", filename="test.txt"))
    for _ in range(4):
        receive(grant, upload_args(content_base64=base64.b64encode(b"%PDF-").decode()))
    with pytest.raises(ValueError, match="maximum 4"):
        receive(grant, upload_args(content_base64=base64.b64encode(b"%PDF-").decode()))


def test_storage_endpoint_requires_live_upload_agent_not_session(context):
    owner, _, grant, token, _ = context
    client = Client(enforce_csrf_checks=True)
    client.force_login(owner)
    assert client.post("/api/agent-upload", json.dumps(upload_args()), content_type="application/json").status_code == 401
    grant.scopes = ["documents:search"]
    grant.save()
    response = client.post("/api/agent-upload", json.dumps(upload_args()), content_type="application/json", HTTP_AUTHORIZATION=f"Bearer {token}")
    assert response.status_code == 403
    grant.scopes = ["documents:upload"]
    grant.save()
    args = upload_args()
    with patch("archive.agent_upload._queue"):
        response = client.post("/api/agent-upload", json.dumps(args), content_type="application/json", HTTP_AUTHORIZATION=f"Bearer {token}")
    assert response.status_code == 202, response.content
    assert AgentAudit.objects.filter(grant=grant, action="receive_upload_chunk", document_id=response.json()["document_id"]).exists()
    grant.revoked_at = timezone.now()
    grant.save()
    assert client.post("/api/agent-upload", json.dumps(args), content_type="application/json", HTTP_AUTHORIZATION=f"Bearer {token}").status_code == 401


def test_upload_mcp_forwards_only_to_api_without_redirects(context):
    _, _, grant, token, _ = context
    args = upload_args()
    access = AccessToken(token=token, client_id=str(grant.pk), scopes=grant.scopes)
    with patch("archive.agent_operations.get_access_token", return_value=access), patch("archive.agent_operations.httpx.post") as post:
        post.return_value = httpx.Response(200, json={"status": "uploading", "next_offset": 12})
        assert not call(grant, "upload_document", args).is_error
        assert post.call_args.args == ("http://api:8000/api/agent-upload",)
        assert post.call_args.kwargs["follow_redirects"] is False
        assert post.call_args.kwargs["headers"]["Authorization"] == f"Bearer {token}"


def test_all_document_tools_enforce_owner_tag_and_trash_scope(context):
    owner, other, grant, _, doc = context
    tag = Tag.objects.create(owner=owner, name="Project")
    grant.filter_tag = tag
    foreign = Document.objects.create(owner=other, title="Other", original_name="other.pdf", original_path="other",
                                      original_mime="application/pdf", original_sha256="1" * 64, original_size=1)
    for target in [doc, foreign]:
        for name in ["get_document", "update_document_details", "set_document_follow_up", "add_document_note", "retry_document_processing"]:
            assert call(grant, name, {"document_id": str(target.pk)}).is_error
    DocumentTag.objects.create(document=doc, tag=tag)
    assert not call(grant, "get_document", {"document_id": str(doc.pk)}).is_error
    doc.trashed_at = timezone.now()
    doc.save()
    assert call(grant, "get_document", {"document_id": str(doc.pk)}).is_error


def test_details_edits_custom_values_followups_and_notes(context):
    owner, other, grant, _, doc = context
    field = CustomField.objects.create(owner=owner, name="Amount", kind="number")
    foreign = CustomField.objects.create(owner=other, name="Secret", kind="text")
    changes = {"title": "Power invoice", "document_date": "2026-12-01", "custom_fields": {str(field.pk): 12.5}}
    args = {"document_id": str(doc.pk), "changes": changes,
            "expected": {"title": doc.title, "document_date": None, "custom_fields": {str(field.pk): None}}}
    assert not call(grant, "update_document_details", args).is_error
    doc.refresh_from_db()
    assert doc.title == "Power invoice" and doc.agent_managed
    assert doc.document_date.isoformat() == "2026-12-01"
    assert CustomFieldValue.objects.get(document=doc, field=field).value == "12.5"
    assert call(grant, "update_document_details", args).is_error  # stale snapshot
    bad = {"document_id": str(doc.pk), "changes": {"custom_fields": {str(foreign.pk): "leak"}},
           "expected": {"custom_fields": {str(foreign.pk): None}}}
    assert call(grant, "update_document_details", bad).is_error
    task = {"document_id": str(doc.pk), "changes": {"action_status": "open", "action_due_date": "2027-01-01", "action_note": "Pay it"},
            "expected": {"action_status": "none", "action_due_date": None, "action_note": ""}}
    assert not call(grant, "set_document_follow_up", task).is_error
    assert call(grant, "update_document_details", task).is_error  # permissions are separate
    assert call(grant, "set_document_follow_up", args).is_error
    note = {"document_id": str(doc.pk), "note_id": str(uuid4()), "body": "Original kept in project"}
    assert call(grant, "add_document_note", note).structured_content["created"]
    assert call(grant, "add_document_note", note).structured_content["created"] is False
    assert call(grant, "add_document_note", {**note, "body": "different"}).is_error
    assert DocumentNote.objects.filter(document=doc).count() == 1
    result = call(grant, "get_document", {"document_id": str(doc.pk)}).structured_content
    assert result["notes"][0]["body"] == note["body"]
    assert result["custom_fields"] == {str(field.pk): "12.5"}
    assert result["action_due_date"] == "2027-01-01" and result["processing"]["problem"] is None
    grant.scopes = ["documents:edit"]
    assert call(grant, "get_document", {"document_id": str(doc.pk)}).is_error
    assert all("notes" not in item.changes[0] for item in doc.events.all())


def test_invalid_edits_are_atomic_and_write_result_does_not_disclose_other_fields(context):
    _, _, grant, _, doc = context
    body = {"document_id": str(doc.pk), "changes": {"title": "Changed", "document_date": "bad"},
            "expected": {"title": doc.title, "document_date": None}}
    assert call(grant, "update_document_details", body).is_error
    doc.refresh_from_db()
    assert doc.title == "Invoice"
    good = {"document_id": str(doc.pk), "changes": {"title": "Changed"}, "expected": {"title": doc.title}}
    result = call(grant, "update_document_details", good).structured_content
    assert set(result) == {"document_id", "updated"}


def test_create_options_reuses_names_and_never_changes_existing_types(context):
    _, other, grant, _, _ = context
    Tag.objects.create(owner=other, name="Project")
    first = call(grant, "create_filing_option", {"kind": "tag", "name": "Project"}).structured_content
    second = call(grant, "create_filing_option", {"kind": "tag", "name": "PROJECT"}).structured_content
    assert first["created"] and not second["created"] and first["id"] == second["id"]
    assert call(grant, "create_filing_option", {"kind": "custom_field", "name": "Amount", "field_type": "number"}).structured_content["created"]
    assert call(grant, "create_filing_option", {"kind": "custom_field", "name": "Amount", "field_type": "text"}).is_error
    assert call(grant, "list_custom_fields", {}).structured_content["fields"][0]["kind"] == "number"


def test_retry_preserves_original_and_rejects_ready_and_running(context):
    _, _, grant, _, doc = context
    assert call(grant, "retry_document_processing", {"document_id": str(doc.pk)}).is_error
    doc.status, doc.error = "failed", "OCR failed"
    doc.save()
    with patch("archive.tasks.queue_document") as queue:
        response = call(grant, "retry_document_processing", {"document_id": str(doc.pk)})
    assert not response.is_error
    queue.assert_called_once_with(doc.pk)
    doc.refresh_from_db()
    assert doc.status == "pending" and not doc.error and doc.original_path == "originals/x.pdf"
    assert call(grant, "retry_document_processing", {"document_id": str(doc.pk)}).is_error


def test_agent_input_does_not_share_later_or_assign_other_agent_filter(context):
    owner, _, grant, _, doc = context
    guard = Tag.objects.create(owner=owner, name="Private reader")
    AgentGrant.objects.create(owner=owner, name="Other agent", token_hash="b" * 64, filter_tag=guard)
    flow = Workflow.objects.create(owner=owner, name="Send invoices", trigger="added", webhook_url="https://example.com/hook")
    flow.add_tags.add(guard)
    doc.agent_managed = True
    doc.save()
    grant.delete()  # provenance protection must survive grant deletion
    with patch("archive.tasks.send_workflow_notifications.delay") as notify:
        runs = run_for_document(doc, "added")
    assert runs[0].held_back and not notify.called
    assert not DocumentTag.objects.filter(document=doc, tag=guard).exists()
    rule = ClassificationRule.objects.create(owner=owner, tag=guard, pattern="Invoice")
    apply_rules(doc)
    assert not DocumentTag.objects.filter(document=doc, tag=guard).exists()
    # A person's explicit Run now can release the held outbound action.
    from archive.workflows import run_workflow
    with patch("archive.tasks.send_workflow_notifications.delay") as notify:
        approved = run_workflow(flow, doc, "added", confirmed=True)
    assert not approved.held_back and notify.called


def test_uppercase_field_id_cannot_bypass_stale_value_check(context):
    owner, _, grant, _, doc = context
    field = CustomField.objects.create(owner=owner, name="Amount", kind="number")
    CustomFieldValue.objects.create(document=doc, field=field, value="100")
    key = str(field.pk).upper()
    result = call(grant, "update_document_details", {"document_id": str(doc.pk),
        "changes": {"custom_fields": {key: 20}}, "expected": {"custom_fields": {key: None}}})
    assert result.is_error and "changed" in result.structured_content["error"]
    assert CustomFieldValue.objects.get(document=doc, field=field).value == "100"


def test_scheduled_cleanup_expires_deleted_grant_staging_and_keeps_recent_retries(context, settings):
    import os
    import time
    from archive.agent_upload import cleanup_expired_uploads
    _, _, grant, _, _ = context
    args = upload_args(content_base64=base64.b64encode(b"%PDF-").decode())
    receive(grant, args)
    folder = settings.MEDIA_ROOT / "agent-uploads" / str(grant.pk)
    partial = next(folder.glob("*.part"))
    old = time.time() - 90000
    os.utime(partial, (old, old))
    cleanup_expired_uploads()  # metadata is recent: the old first chunk is still needed
    assert partial.exists()
    metadata = next(folder.glob("*.json"))
    os.utime(metadata, (old, old))
    grant.delete()
    cleanup_expired_uploads()
    assert not folder.exists()


def test_upload_retry_recovers_an_interrupted_partial_chunk_write(context, settings):
    _, _, grant, _, _ = context
    data = pdf_bytes()
    args = upload_args(data, content_base64=base64.b64encode(data[:100]).decode())
    receive(grant, args)
    partial = next((settings.MEDIA_ROOT / "agent-uploads" / str(grant.pk)).glob("*.part"))
    with partial.open("ab") as stream:
        stream.write(data[100:120])  # process stopped in the middle of the next write
    final = {**args, "offset": 100, "content_base64": base64.b64encode(data[100:]).decode()}
    with patch("archive.agent_upload._queue"):
        saved, result = receive(grant, final)
    assert result["document_id"] == str(saved.pk)
    assert (settings.MEDIA_ROOT / saved.original_path).read_bytes() == data


def test_barcode_guard_reads_provenance_after_concurrent_agent_edit(context):
    from pathlib import Path
    from archive.barcodes import BarcodeScan
    from archive.tasks import apply_barcodes
    owner, _, _, _, doc = context
    tag = Tag.objects.create(owner=owner, name="Restricted", barcode_value="restricted-code")
    AgentGrant.objects.create(owner=owner, name="Reader", token_hash="e" * 64, filter_tag=tag)
    assert doc.agent_managed is False  # worker's older object
    Document.objects.filter(pk=doc.pk).update(agent_managed=True)
    scan = BarcodeScan(pages=1, codes=["restricted-code"])
    with patch("archive.barcodes.scan_pdf", return_value=scan):
        apply_barcodes(doc, Path("unused.pdf"), Path("unused.pdf"), Path("."))
    assert not DocumentTag.objects.filter(document=doc, tag=tag).exists()


def test_automatic_intake_hint_cannot_add_another_agent_filter(context):
    from archive.intake_hints import apply_intake_hint
    owner, _, _, _, doc = context
    tag = Tag.objects.create(owner=owner, name="Utilities")
    AgentGrant.objects.create(owner=owner, name="Reader", token_hash="e" * 64, filter_tag=tag)
    doc.agent_managed = True
    doc.extracted_text = "Enel Energia bolletta energia elettrica"
    doc.save()
    apply_intake_hint(doc)
    assert not DocumentTag.objects.filter(document=doc, tag=tag).exists()
