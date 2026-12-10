import json
from datetime import date, timedelta
from pathlib import Path
from unittest.mock import patch

import pytest
from django.contrib.auth import get_user_model
from django.core.files.uploadedfile import SimpleUploadedFile
from django.test import Client, override_settings
from pypdf import PdfReader

from archive import pagopa
from archive.barcodes import BarcodeScan
from archive.ingestion import ingest_document
from archive.models import Document, DocumentAccess, DocumentEvent, PaymentNotice
from archive.payment_notices import apply_payment_due_date, is_generated_follow_up, notice_pdf
from archive.tasks import apply_barcodes

CODE = "302000000000012345"
CREDITOR = "80012345678"
PAYLOAD = f"PAGOPA|002|{CODE}|{CREDITOR}|8200"


# ---- parser -----------------------------------------------------------------------------------------------

def test_parses_a_valid_notice():
    notice = pagopa.parse(PAYLOAD)
    assert notice == pagopa.PaymentNotice(CODE, CREDITOR, 8200)


def test_parser_tolerates_case_and_spaces():
    assert pagopa.parse(f"  pagopa | 002 |{CODE} | {CREDITOR}|8200 \n").amount_cents == 8200
    assert pagopa.parse(f"PagoPA|002|{CODE}|{CREDITOR}|8200").notice_code == CODE


@pytest.mark.parametrize("amount", ["", "0", "000"])
def test_missing_or_zero_amount_is_unknown(amount):
    assert pagopa.parse(f"PAGOPA|002|{CODE}|{CREDITOR}|{amount}").amount_cents is None


def test_amount_field_may_be_absent():
    assert pagopa.parse(f"PAGOPA|002|{CODE}|{CREDITOR}").amount_cents is None


@pytest.mark.parametrize("payload", [
    f"PAGOPA|002|{CODE[:-1]}|{CREDITOR}|8200",  # 17-digit notice code
    f"PAGOPA|002|{CODE}9|{CREDITOR}|8200",  # 19 digits
    f"PAGOPA|002|{CODE}|{CREDITOR[:-1]}|8200",  # 10-digit fiscal code
    f"PAGOPA|002|{CODE}|{CREDITOR}1|8200",
    f"PAGOPA|002|30200000000001234A|{CREDITOR}|8200",  # letters
    f"PAGOPA|002|{CODE}|8001234567X|8200",
    f"PAGOPA|002|{CODE}|{CREDITOR}|82.00",
    f"PAGOPA|002|{CODE}|{CREDITOR}|-8200",
    f"PAGOPA|002|{CODE}|{CREDITOR}|123456789012",  # over 11 digits
    f"PAGOPA|002|{CODE}|{CREDITOR}|8200|extra",  # extra field
    f"PAGOPA|001|{CODE}|{CREDITOR}|8200",  # other version
    f"BOLLETTINO|002|{CODE}|{CREDITOR}|8200",
    f"PAGOPA|002|{'٣' * 18}|{CREDITOR}|8200",  # non-ASCII digits
    "PAGOPA",
    "",
    None,
    42,
    "x" * 300,
])
def test_parser_rejects_anything_else(payload):
    with pytest.raises(ValueError, match="pagoPA"):
        pagopa.parse(payload)
    assert pagopa.try_parse(payload) is None


def test_formatting_helpers():
    assert pagopa.group_notice_code(CODE) == "3020 0000 0000 0123 45"
    assert pagopa.format_amount(8200) == "€82.00"
    assert pagopa.format_amount(123456) == "€1,234.56"
    one = pagopa.parse(PAYLOAD)
    assert pagopa.follow_up_note([one]) == "Pay €82.00 – pagoPA notice 3020 0000 0000 0123 45"
    unknown = pagopa.parse(f"PAGOPA|002|{CODE}|{CREDITOR}|")
    assert pagopa.follow_up_note([unknown]) == "Pay pagoPA notice 3020 0000 0000 0123 45"
    two = pagopa.parse(f"PAGOPA|002|{CODE[:-1]}9|{CREDITOR}|100")
    assert pagopa.follow_up_note([one, two]).startswith("Pay 2 pagoPA notices (€83.00 in total): ")


def test_generated_pdf_is_valid_and_searchable(tmp_path):
    path = tmp_path / "notice.pdf"
    path.write_bytes(notice_pdf(pagopa.parse(PAYLOAD), "Tari (2026)", date(2026, 12, 9)))
    reader = PdfReader(path)
    assert len(reader.pages) == 1
    text = reader.pages[0].extract_text()
    assert "Avviso pagoPA" in text and "3020 0000 0000 0123 45" in text and CODE in text and CREDITOR in text
    assert "82,00" in text and "Tari (2026)" in text and "09/12/2026" in text and "2026-12-09" in text


# ---- automatic detection ---------------------------------------------------------------------------------

def _document(owner, name="bill", **fields):
    return Document.objects.create(owner=owner, title=name, original_name=f"{name}.png", original_path=f"originals/{name}.png",
                                   original_mime="image/png", original_sha256="a" * 64, original_size=1, **fields)


def _scan(*codes):
    return patch("archive.barcodes.scan_image", return_value=BarcodeScan(pages=1, scanned=1, codes=list(codes)))


@pytest.mark.django_db
def test_scanned_notice_is_recorded_and_opens_a_follow_up():
    owner = get_user_model().objects.create_user("owner", password="secure-password-1")
    document = _document(owner)
    with _scan("SOMETHING-ELSE", PAYLOAD):
        apply_barcodes(document, Path("unused.png"), Path("unused.pdf"), Path("."))
    notice = PaymentNotice.objects.get(document=document)
    assert (notice.notice_code, notice.creditor_fiscal_code, notice.amount_cents, notice.source) == (CODE, CREDITOR, 8200, "barcode")
    document.refresh_from_db()
    assert document.action_status == "open" and document.action_note == "Pay €82.00 – pagoPA notice 3020 0000 0000 0123 45"
    event = DocumentEvent.objects.get(document=document, action="filed_automatically")
    assert event.actor_kind == "barcodes"
    assert {"field": "action_status", "from": "none", "to": "open"} in event.changes
    # Reprocessing finds the same notice: nothing new, and a cleared follow-up stays cleared.
    Document.objects.filter(pk=document.pk).update(action_status="none", action_note="")
    with _scan(PAYLOAD):
        apply_barcodes(document, Path("unused.png"), Path("unused.pdf"), Path("."))
    document.refresh_from_db()
    assert document.action_status == "none" and PaymentNotice.objects.filter(document=document).count() == 1


@pytest.mark.django_db
def test_scanned_notice_never_replaces_a_follow_up_a_person_set():
    owner = get_user_model().objects.create_user("owner", password="secure-password-1")
    document = _document(owner, action_status="open", action_note="Ask the accountant", action_due_date=date(2027, 1, 5))
    with _scan(PAYLOAD):
        apply_barcodes(document, Path("unused.png"), Path("unused.pdf"), Path("."))
    document.refresh_from_db()
    assert (document.action_note, document.action_due_date) == ("Ask the accountant", date(2027, 1, 5))
    assert PaymentNotice.objects.filter(document=document).exists()


@pytest.mark.django_db
@override_settings(RIPIANO_BARCODES=False)
def test_detection_respects_the_barcode_setting(tmp_path):
    from archive.test_barcodes import page, pdf, process

    owner = get_user_model().objects.create_user("owner", password="secure-password-1")
    with override_settings(MEDIA_ROOT=tmp_path), patch("archive.ingestion.process_document.delay"), \
            patch("archive.barcodes.scan_pdf", side_effect=AssertionError("barcodes are off")):
        document = ingest_document(owner, SimpleUploadedFile("bill.pdf", pdf(page("Bill"))))
        process(str(document.id))
    assert not PaymentNotice.objects.exists()


@pytest.mark.django_db
def test_real_qr_code_on_a_scan_is_read(tmp_path):
    from archive.test_barcodes import HAS_ZBAR, page, pdf, process

    if not HAS_ZBAR:
        pytest.skip("install the zbar library to read barcodes")
    owner = get_user_model().objects.create_user("owner", password="secure-password-1")
    with override_settings(MEDIA_ROOT=tmp_path), patch("archive.ingestion.process_document.delay"):
        document = ingest_document(owner, SimpleUploadedFile("bill.pdf", pdf(page("Avviso di pagamento", PAYLOAD))))
        process(str(document.id))
    document.refresh_from_db()
    assert PaymentNotice.objects.get(document=document).notice_code == CODE
    assert document.action_status == "open"


@pytest.mark.django_db
def test_due_date_from_the_text_dates_only_ripianos_own_follow_up():
    owner = get_user_model().objects.create_user("owner", password="secure-password-1")
    due = date.today() + timedelta(days=30)
    text = f"Avviso di pagamento pagoPA\nScadenza: {due.strftime('%d/%m/%Y')}\n"
    document = _document(owner, extracted_text=text)
    with _scan(PAYLOAD):
        apply_barcodes(document, Path("unused.png"), Path("unused.pdf"), Path("."))
    apply_payment_due_date(document)
    document.refresh_from_db()
    assert document.action_due_date == due
    # A note a person rewrote is theirs: no date is added.
    edited = _document(owner, name="edited", extracted_text=text)
    with _scan(PAYLOAD):
        apply_barcodes(edited, Path("unused.png"), Path("unused.pdf"), Path("."))
    Document.objects.filter(pk=edited.pk).update(action_note="Paid by bank transfer?")
    apply_payment_due_date(edited)
    edited.refresh_from_db()
    assert edited.action_due_date is None


# ---- API --------------------------------------------------------------------------------------------------

def _post(client, path, body=None, **extra):
    return client.post(path, json.dumps(body) if body is not None else "", content_type="application/json", **extra)


@pytest.mark.django_db
def test_create_document_from_qr_and_mark_it_paid(tmp_path):
    owner = get_user_model().objects.create_user("owner", password="secure-password-1")
    client = Client()
    client.force_login(owner)
    with override_settings(MEDIA_ROOT=tmp_path), patch("archive.ingestion.process_document.delay") as queued:
        created = _post(client, "/api/payment-notices", {"payload": PAYLOAD, "title": "TARI 2026"})
        assert created.status_code == 201, created.content
        data = created.json()
        assert queued.called
        assert data["title"] == "TARI 2026" and data["status"] == "pending"
        assert data["action_status"] == "open" and data["action_note"].startswith("Pay €82.00")
        [notice] = data["payment_notices"]
        assert notice["notice_code"] == CODE and notice["creditor_fiscal_code"] == CREDITOR
        assert notice["amount_cents"] == 8200 and notice["source"] == "manual_qr" and notice["paid_at"] is None
        document = Document.objects.get(pk=data["id"])
        assert document.original_mime == "application/pdf" and document.source == "web"
        assert "Avviso pagoPA" in PdfReader(tmp_path / document.original_path).pages[0].extract_text()

        # The same notice again returns the existing document.
        again = _post(client, "/api/payment-notices", {"payload": PAYLOAD.lower()})
        assert again.status_code == 200 and again.json()["id"] == data["id"]
        assert Document.objects.count() == 1

        detail = client.get(f"/api/documents/{data['id']}").json()
        assert detail["payment_notices"][0]["id"] == notice["id"]

        paid = _post(client, f"/api/documents/{data['id']}/payment-notices/{notice['id']}/paid")
        assert paid.status_code == 200
        body = paid.json()
        assert body["payment_notices"][0]["paid_at"] and body["action_status"] == "done" and body["action_completed_at"]
        # Repeating is harmless.
        assert _post(client, f"/api/documents/{data['id']}/payment-notices/{notice['id']}/paid").json()["action_status"] == "done"

        undone = client.delete(f"/api/documents/{data['id']}/payment-notices/{notice['id']}/paid")
        assert undone.status_code == 200
        assert undone.json()["payment_notices"][0]["paid_at"] is None and undone.json()["action_status"] == "open"
        _post(client, f"/api/documents/{data['id']}/payment-notices/{notice['id']}/paid")
        reopened = _post(client, f"/api/documents/{data['id']}/payment-notices/{notice['id']}/paid", {"paid": False})
        assert reopened.json()["payment_notices"][0]["paid_at"] is None
        changes = [change for event in DocumentEvent.objects.filter(document_id=data["id"]) for change in event.changes]
        assert {"field": "payment_notice", "name": "3020 0000 0000 0123 45", "from": "unpaid", "to": "paid"} in changes

        # Trashed: adding it again is refused rather than duplicated.
        Document.objects.filter(pk=data["id"]).update(trashed_at="2026-12-01T00:00:00Z")
        trashed = _post(client, "/api/payment-notices", {"payload": PAYLOAD}, HTTP_ACCEPT_LANGUAGE="it")
        assert trashed.status_code == 409 and "Cestino" in trashed.json()["error"]


@pytest.mark.django_db
def test_a_notice_already_found_on_a_scan_is_not_duplicated(tmp_path):
    owner = get_user_model().objects.create_user("owner", password="secure-password-1")
    scanned = _document(owner)
    PaymentNotice.objects.create(document=scanned, notice_code=CODE, creditor_fiscal_code=CREDITOR, amount_cents=8200)
    client = Client()
    client.force_login(owner)
    with override_settings(MEDIA_ROOT=tmp_path), patch("archive.ingestion.process_document.delay"):
        response = _post(client, "/api/payment-notices", {"payload": PAYLOAD})
    assert response.status_code == 200 and response.json()["id"] == str(scanned.id)
    # Another person may add the same notice to their own archive.
    other = get_user_model().objects.create_user("other", password="secure-password-2")
    client.force_login(other)
    with override_settings(MEDIA_ROOT=tmp_path), patch("archive.ingestion.process_document.delay"):
        assert _post(client, "/api/payment-notices", {"payload": PAYLOAD}).status_code == 201


def test_generated_follow_up_notes_are_recognised():
    one = PaymentNotice(notice_code=CODE, amount_cents=8200)
    unknown = PaymentNotice(notice_code=CODE, amount_cents=None)
    assert is_generated_follow_up(pagopa.follow_up_note([one]))
    assert is_generated_follow_up(pagopa.follow_up_note([unknown]))
    assert is_generated_follow_up(pagopa.follow_up_note([one, PaymentNotice(notice_code="302000000000099999", amount_cents=100)]))
    for note in ("", "Ask the accountant", "Pay the plumber", "Payment pagoPA notice 1"):
        assert not is_generated_follow_up(note)


@pytest.mark.django_db
def test_mark_paid_leaves_a_follow_up_a_person_set_alone(tmp_path):
    owner = get_user_model().objects.create_user("owner", password="secure-password-1")
    document = _document(owner, action_status="open", action_note="Ask the accountant")
    notice = PaymentNotice.objects.create(document=document, notice_code=CODE, creditor_fiscal_code=CREDITOR, amount_cents=8200)
    client = Client()
    client.force_login(owner)
    path = f"/api/documents/{document.id}/payment-notices/{notice.id}/paid"
    with override_settings(MEDIA_ROOT=tmp_path):
        paid = _post(client, path)
        assert paid.status_code == 200 and paid.json()["payment_notices"][0]["paid_at"]
        assert paid.json()["action_status"] == "open" and paid.json()["action_note"] == "Ask the accountant"
        # A follow-up the person already completed is not reopened by Undo either.
        Document.objects.filter(pk=document.pk).update(action_status="done")
        undone = client.delete(path)
        assert undone.json()["payment_notices"][0]["paid_at"] is None and undone.json()["action_status"] == "done"


@pytest.mark.django_db
def test_create_from_qr_rechecks_inside_the_transaction(tmp_path):
    """A notice recorded by another request after the first check (e.g. web and phone at once) is not duplicated."""
    owner = get_user_model().objects.create_user("owner", password="secure-password-1")
    scanned = _document(owner)
    client = Client()
    client.force_login(owner)
    from archive import payment_notices
    real = payment_notices._existing_notice
    calls = []

    def racing(user, code):
        calls.append(code)
        if len(calls) == 1:
            found = real(user, code)
            PaymentNotice.objects.create(document=scanned, notice_code=CODE, creditor_fiscal_code=CREDITOR, amount_cents=8200)
            return found
        return real(user, code)

    with override_settings(MEDIA_ROOT=tmp_path), patch("archive.ingestion.process_document.delay"), \
            patch.object(payment_notices, "_existing_notice", side_effect=racing):
        response = _post(client, "/api/payment-notices", {"payload": PAYLOAD}, HTTP_X_RIPIANO_CLIENT="android")
    assert response.status_code == 200 and response.json()["id"] == str(scanned.id)
    assert Document.objects.filter(owner=owner).count() == 1


@pytest.mark.django_db
def test_create_from_qr_validates_and_works_with_api_tokens(tmp_path):
    owner = get_user_model().objects.create_user("owner", password="secure-password-1")
    anonymous = Client()
    assert _post(anonymous, "/api/payment-notices", {"payload": PAYLOAD}).status_code == 401
    client = Client()
    client.force_login(owner)
    bad = _post(client, "/api/payment-notices", {"payload": "https://example.com"})
    assert bad.status_code == 400 and bad.json()["error"] == pagopa.INVALID_PAYLOAD
    italian = _post(client, "/api/payment-notices", {"payload": "nope"}, HTTP_ACCEPT_LANGUAGE="it")
    assert italian.json()["error"] != pagopa.INVALID_PAYLOAD
    assert _post(client, "/api/payment-notices", {"payload": PAYLOAD, "title": " "}).status_code == 400
    assert _post(client, "/api/payment-notices", {"payload": PAYLOAD, "title": "x" * 301}).status_code == 400
    assert client.post("/api/payment-notices", "{", content_type="application/json").status_code == 400
    token = client.post("/api/account/tokens", {"name": "Phone", "expires_in_days": 30, "password": "secure-password-1"},
                        content_type="application/json").json()["token"]
    with override_settings(MEDIA_ROOT=tmp_path), patch("archive.ingestion.process_document.delay"):
        response = _post(Client(), "/api/payment-notices", {"payload": PAYLOAD}, HTTP_AUTHORIZATION=f"Token {token}",
                         HTTP_X_RIPIANO_CLIENT="android")
    assert response.status_code == 201
    assert Document.objects.get(pk=response.json()["id"]).source == "android"


@pytest.mark.django_db
def test_mark_paid_follows_document_access(tmp_path):
    owner = get_user_model().objects.create_user("owner", password="secure-password-1")
    editor = get_user_model().objects.create_user("editor", password="secure-password-2")
    viewer = get_user_model().objects.create_user("viewer", password="secure-password-3")
    stranger = get_user_model().objects.create_user("stranger", password="secure-password-4")
    document = _document(owner)
    first = PaymentNotice.objects.create(document=document, notice_code=CODE, creditor_fiscal_code=CREDITOR)
    second = PaymentNotice.objects.create(document=document, notice_code=CODE[:-1] + "9", creditor_fiscal_code=CREDITOR)
    Document.objects.filter(pk=document.pk).update(action_status="open", action_note=pagopa.follow_up_note([first, second]))
    DocumentAccess.objects.create(document=document, user=editor, level="edit")
    DocumentAccess.objects.create(document=document, user=viewer, level="view")
    path = f"/api/documents/{document.id}/payment-notices/{first.id}/paid"
    client = Client()
    client.force_login(stranger)
    assert _post(client, path).status_code == 404
    client.force_login(viewer)
    assert _post(client, path).status_code == 403
    assert client.get(f"/api/documents/{document.id}").json()["payment_notices"][0]["notice_code"] == CODE
    client.force_login(editor)
    response = _post(client, path)
    assert response.status_code == 200 and response.json()["access"] == "edit"
    # One of two notices paid: the follow-up stays open.
    assert response.json()["action_status"] == "open"
    response = _post(client, f"/api/documents/{document.id}/payment-notices/{second.id}/paid")
    assert response.json()["action_status"] == "done"
    assert _post(client, path, {"paid": "yes"}).status_code == 400
    assert _post(client, f"/api/documents/{document.id}/payment-notices/{owner.pk:08d}-0000-0000-0000-000000000000/paid").status_code == 404


@pytest.mark.django_db
def test_single_document_export_lists_payment_notices(tmp_path):
    import zipfile
    from io import BytesIO

    owner = get_user_model().objects.create_user("owner", password="secure-password-1")
    client = Client()
    client.force_login(owner)
    with override_settings(MEDIA_ROOT=tmp_path), patch("archive.ingestion.process_document.delay"):
        document_id = _post(client, "/api/payment-notices", {"payload": PAYLOAD}).json()["id"]
        response = client.get(f"/api/documents/{document_id}/export")
        assert response.status_code == 200
        bundle = zipfile.ZipFile(BytesIO(b"".join(response.streaming_content)))
    manifest = json.loads(bundle.read("manifest.json"))
    [notice] = manifest["document"]["payment_notices"]
    assert notice["notice_code"] == CODE and notice["amount_cents"] == 8200 and notice["paid_at"] is None


@pytest.mark.django_db
def test_portable_export_includes_payment_notices(tmp_path):
    from archive.portable import export_archive

    owner = get_user_model().objects.create_user("owner", password="secure-password-1")
    client = Client()
    client.force_login(owner)
    with override_settings(MEDIA_ROOT=tmp_path / "media"), patch("archive.ingestion.process_document.delay"):
        _post(client, "/api/payment-notices", {"payload": PAYLOAD})
        counts, _ = export_archive(str(tmp_path / "export"))
    assert counts.get("archive.PaymentNotice") == 1
