"""pagoPA payment notices on documents: automatic detection, a document made from a QR code, and Mark paid.

See archive/pagopa.py for the QR payload. A notice found on a scan (or entered from its QR code) gives the
document a "to do" follow-up when it has none; marking every notice paid completes that follow-up. A follow-up
a person set is never replaced.
"""

import logging
import re

from django.contrib.auth import get_user_model
from django.core.files.uploadedfile import SimpleUploadedFile
from django.db import IntegrityError, transaction
from django.db.models import F
from django.http import JsonResponse
from django.utils import timezone
from django.views.decorators.http import require_http_methods

from .client_headers import client_header
from . import access as document_access
from . import history
from . import pagopa
from .models import Document, PaymentNotice

logger = logging.getLogger(__name__)
DOCUMENT_RELATIONS = ("owner", "duplicate_of", "correspondent", "document_type", "email", "split_parent", "storage_path")


def notice_json(notice):
    return {
        "id": str(notice.id),
        "notice_code": notice.notice_code,
        "creditor_fiscal_code": notice.creditor_fiscal_code,
        "amount_cents": notice.amount_cents,
        "source": notice.source,
        "paid_at": notice.paid_at.isoformat() if notice.paid_at else None,
        "created_at": notice.created_at.isoformat(),
    }


def notices_json(document):
    return [notice_json(notice) for notice in PaymentNotice.objects.filter(document=document)]


def _found_change(notice):
    return {"field": "payment_notice", "name": pagopa.group_notice_code(notice.notice_code), "from": None, "to": "found"}


def _open_follow_up(document_id, notices):
    """Give a document without a follow-up a "to do" one for these notices; the history changes, or []."""
    note = pagopa.follow_up_note(notices)
    changed = Document.objects.filter(pk=document_id, action_status=Document.ActionStatus.NONE).update(
        action_status=Document.ActionStatus.OPEN, action_note=note, action_completed_at=None)
    return [{"field": "action_status", "from": Document.ActionStatus.NONE, "to": Document.ActionStatus.OPEN}] if changed else []


_GENERATED_NOTE = re.compile(r"^Pay (?:\S+ – )?pagoPA notice \d|^Pay \d+ pagoPA notices")


def is_generated_follow_up(note):
    """True when a follow-up note is still one Kairos wrote for pagoPA notices (see pagopa.follow_up_note)."""
    return bool(note) and bool(_GENERATED_NOTE.match(note))


def record_scanned_notices(document, codes):
    """Record the pagoPA notices among a scan's barcode texts; return history changes for the new ones.

    Runs inside the barcode filing transaction, with the document row locked.
    """
    parsed = []
    for code in codes:
        notice = pagopa.try_parse(code)
        if notice and notice.notice_code not in {item.notice_code for item in parsed}:
            parsed.append(notice)
    created = []
    for notice in parsed:
        row, new = PaymentNotice.objects.get_or_create(
            document_id=document.pk, notice_code=notice.notice_code,
            defaults={"creditor_fiscal_code": notice.creditor_fiscal_code, "amount_cents": notice.amount_cents,
                      "source": PaymentNotice.Source.BARCODE})
        if new:
            created.append(row)
    if not created:
        return []
    # Only notices seen for the first time open a follow-up: reprocessing never reopens one a person cleared.
    return [_found_change(row) for row in created] + _open_follow_up(document.pk, created)


def apply_payment_due_date(document):
    """After text recognition: date the follow-up Kairos opened for a notice from an explicit due date in the text.

    Only while the follow-up is still exactly the one Kairos wrote (open, no due date, the generated note).
    """
    from .attention_suggestions import suggest_attention

    with transaction.atomic():
        locked = Document.objects.select_for_update().filter(pk=document.pk, trashed_at__isnull=True).first()
        if locked is None or locked.action_status != Document.ActionStatus.OPEN or locked.action_due_date is not None:
            return
        notices = list(PaymentNotice.objects.filter(document=locked, paid_at__isnull=True))
        if not notices or locked.action_note != pagopa.follow_up_note(notices):
            return
        suggestion = suggest_attention(locked.title, locked.extracted_text)
        if not suggestion or suggestion["kind"] != "payment":
            return
        from datetime import date

        locked.action_due_date = date.fromisoformat(suggestion["date"])
        locked.save(update_fields=["action_due_date"])


def _pdf_text(value):
    raw = value.encode("cp1252", "replace")
    return raw.replace(b"\\", b"\\\\").replace(b"(", b"\\(").replace(b")", b"\\)")


def notice_pdf(notice, title, today):
    """A one-page PDF summarising a notice entered from its QR code (standard Helvetica, no extra tools)."""
    amount = (f"€ {notice.amount_cents // 100:,}".replace(",", ".") + f",{notice.amount_cents % 100:02d}"
              if notice.amount_cents else "non indicato (not given)")
    lines = [
        (22, "Avviso pagoPA"),
        (12, title if title != "Avviso pagoPA" else ""),
        (12, ""),
        (13, f"Importo (amount): {amount}"),
        (13, f"Codice avviso (notice code): {pagopa.group_notice_code(notice.notice_code)}"),
        (10, f"({notice.notice_code})"),
        (13, f"Codice fiscale ente creditore (creditor fiscal code): {notice.creditor_fiscal_code}"),
        (12, ""),
        (10, f"Creato dal codice QR il {today.strftime('%d/%m/%Y')} - created from the QR code on {today.isoformat()}"),
    ]
    content = bytearray(b"BT\n")
    y = 780
    for size, text in lines:
        if text:
            content += b"/F1 %d Tf 1 0 0 1 56 %d Tm (" % (size, y) + _pdf_text(text) + b") Tj\n"
        y -= size + 12
    content += b"ET\n"
    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
        b"<< /Length %d >>\nstream\n" % len(content) + bytes(content) + b"endstream",
        b"<< /Title (" + _pdf_text(title) + b") /Producer (Kairos) >>",
    ]
    output = bytearray(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n")
    offsets = []
    for number, body in enumerate(objects, start=1):
        offsets.append(len(output))
        output += b"%d 0 obj\n" % number + body + b"\nendobj\n"
    xref = len(output)
    output += b"xref\n0 %d\n0000000000 65535 f \n" % (len(objects) + 1)
    output += b"".join(b"%010d 00000 n \n" % offset for offset in offsets)
    output += b"trailer\n<< /Size %d /Root 1 0 R /Info 6 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (len(objects) + 1, xref)
    return bytes(output)


def _document_payload(document_id, access="owner", status=200):
    from .views import _document_json

    document = Document.objects.select_related(*DOCUMENT_RELATIONS).prefetch_related("tag_links__tag", "physical_copies__location").get(pk=document_id)
    payload = _document_json(document, access=access)
    payload["payment_notices"] = notices_json(document)
    return JsonResponse(payload, status=status)


def _existing_notice(owner, notice_code):
    """The owner's document that already holds this notice: a live one first; None when there is none."""
    return (PaymentNotice.objects.filter(document__owner=owner, notice_code=notice_code)
            .select_related("document").order_by(F("document__trashed_at").asc(nulls_first=True), "created_at").first())


def _known_answer(existing):
    if existing.document.trashed_at:
        return JsonResponse({"error": "This payment notice is in Trash. Restore its document instead of adding it again."}, status=409)
    return _document_payload(existing.document_id)


@require_http_methods(["POST"])
def create_from_qr(request):
    """POST /api/payment-notices {"payload": "<QR text>", "title"?: str}: a document made from the QR code alone."""
    from .views import _payload, _unauthorized

    unauthorized = _unauthorized(request)
    if unauthorized:
        return unauthorized
    body = _payload(request)
    if body is None:
        return JsonResponse({"error": "Invalid JSON"}, status=400)
    try:
        notice = pagopa.parse(body.get("payload"))
    except ValueError:
        return JsonResponse({"error": pagopa.INVALID_PAYLOAD}, status=400)
    title = body.get("title")
    if title is None or title == "":
        title = "Avviso pagoPA"
    elif not isinstance(title, str) or not title.strip() or len(title.strip()) > 300:
        return JsonResponse({"error": "Title must be 1–300 characters"}, status=400)
    title = title.strip()
    existing = _existing_notice(request.user, notice.notice_code)
    if existing:
        return _known_answer(existing)
    from .ingestion import ingest_document
    from .storage import InvalidDocument
    from .tasks import queue_document

    source = Document.Source.ANDROID if client_header(request, "Client") == "android" else Document.Source.WEB
    today = timezone.localdate()
    upload = SimpleUploadedFile(f"avviso-pagopa-{notice.notice_code}.pdf", notice_pdf(notice, title, today), "application/pdf")
    try:
        with transaction.atomic():
            # One create per person at a time: web and Android use different sources, so the source reference
            # alone cannot make their concurrent requests for the same notice collide.
            get_user_model().objects.select_for_update().filter(pk=request.user.pk).first()
            if _existing_notice(request.user, notice.notice_code):
                raise IntegrityError("payment notice already recorded")
            # The source reference makes a repeated or concurrent request for the same notice collide here.
            document = ingest_document(request.user, upload, source=source, source_ref=f"pagopa:{notice.notice_code}",
                                       title=title, queue=False)
            row = PaymentNotice.objects.create(
                document=document, notice_code=notice.notice_code, creditor_fiscal_code=notice.creditor_fiscal_code,
                amount_cents=notice.amount_cents, source=PaymentNotice.Source.MANUAL_QR)
            changes = [_found_change(row)] + _open_follow_up(document.pk, [row])
            history.log(document, history.Action.UPDATED, actor_user=request.user, changes=changes)
    except IntegrityError:
        existing = _existing_notice(request.user, notice.notice_code)
        if existing:
            return _known_answer(existing)
        raise
    except InvalidDocument as exc:
        return JsonResponse({"error": str(exc)}, status=400)
    try:
        queue_document(document.id)
    except Exception:  # noqa: BLE001 - the scheduler queues a pending document later
        logger.exception("Queue unavailable; pending document will be reconciled")
    return _document_payload(document.id, status=201)


@require_http_methods(["POST", "DELETE"])
def mark_paid(request, document_id, notice_id):
    """POST …/payment-notices/<id>/paid marks a notice paid ({"paid": false} undoes it); DELETE undoes it."""
    from .views import _payload, _unauthorized

    unauthorized = _unauthorized(request)
    if unauthorized:
        return unauthorized
    paid = request.method == "POST"
    if paid and request.body:
        body = _payload(request)
        if body is None:
            return JsonResponse({"error": "Invalid JSON"}, status=400)
        if "paid" in body:
            if not isinstance(body["paid"], bool):
                return JsonResponse({"error": "Paid must be true or false"}, status=400)
            paid = body["paid"]
    with transaction.atomic():
        document, level = document_access.readable(request.user, document_id, Document.objects.select_for_update())
        notice = PaymentNotice.objects.filter(pk=notice_id, document_id=document_id).first() if document else None
        if notice is None:
            return JsonResponse({"error": "Payment notice not found"}, status=404)
        if level == document_access.VIEW:
            return JsonResponse({"error": "You can view this document but not change it"}, status=403)
        if paid == (notice.paid_at is not None):
            return _document_payload(document.pk, access=level)
        notice.paid_at = timezone.now() if paid else None
        notice.save(update_fields=["paid_at"])
        changes = [{"field": "payment_notice", "name": pagopa.group_notice_code(notice.notice_code),
                    "from": "unpaid" if paid else "paid", "to": "paid" if paid else "unpaid"}]
        all_paid = not PaymentNotice.objects.filter(document=document, paid_at__isnull=True).exists()
        # Only the follow-up Kairos opened for the notices follows Mark paid; a person's own follow-up is left alone.
        generated = is_generated_follow_up(document.action_note)
        if paid and all_paid and generated and document.action_status == Document.ActionStatus.OPEN:
            document.action_status, document.action_completed_at = Document.ActionStatus.DONE, timezone.now()
            document.save(update_fields=["action_status", "action_completed_at"])
            changes.append({"field": "action_status", "from": Document.ActionStatus.OPEN, "to": Document.ActionStatus.DONE})
        elif not paid and generated and document.action_status == Document.ActionStatus.DONE:
            document.action_status, document.action_completed_at = Document.ActionStatus.OPEN, None
            document.save(update_fields=["action_status", "action_completed_at"])
            changes.append({"field": "action_status", "from": Document.ActionStatus.DONE, "to": Document.ActionStatus.OPEN})
        history.log(document, history.Action.UPDATED, actor_user=request.user, changes=changes)
    return _document_payload(document.pk, access=level)
