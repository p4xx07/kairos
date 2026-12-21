from datetime import date

import pytest
from django.contrib.auth import get_user_model

from archive.date_detection import apply_document_details, detect_date
from archive.intake_hints import recognize
from archive.models import Document, Tag, TagOverride

TEXT = "Enel Energia – Servizio a Tutele Graduali\nLegge 5 febbraio 1992\nMilano, 03/12/2025"


@pytest.fixture
def scan(db):
    owner = get_user_model().objects.create_user("test")
    title = "03_12_2026_12_52_23"
    return Document.objects.create(owner=owner, title=title, original_name=title + ".pdf", status="ready",
                                   extracted_text=TEXT, original_size=10)


def test_scan_gets_readable_title_existing_tag_and_date(scan):
    tag = Tag.objects.create(owner=scan.owner, name="Utilities")
    apply_document_details(scan, first_run=True)
    scan.refresh_from_db()
    assert scan.title == "Enel Energia – Servizio a tutele graduali"
    assert scan.document_date == date(2025, 12, 3)
    assert list(scan.tags.all()) == [tag]
    assert scan.original_name == "03_12_2026_12_52_23.pdf"


def test_existing_scan_offers_changes_without_writing(scan, client):
    client.force_login(scan.owner)
    url = f"/api/documents/{scan.pk}/filing-suggestions"
    tag = Tag.objects.create(owner=scan.owner, name="Utenze")
    hint = client.get(url).json()["intake"]
    assert hint["title"].startswith("Enel Energia")
    assert hint["tag"]["id"] == str(tag.pk)
    apply_document_details(scan, first_run=False)
    assert scan.title.startswith("03_") and not scan.tags.exists()
    TagOverride.objects.create(document=scan, tag=tag)
    scan.title = "My energy contract"
    scan.save()
    apply_document_details(scan, first_run=True)
    assert scan.title == "My energy contract" and not scan.tags.exists()
    assert "intake" not in client.get(url).json()


def test_precision():
    assert recognize("M.A.V. Importo da versare")[0] == "Avviso di pagamento MAV"
    assert recognize("Fattura per la fornitura di gas naturale")[0] == "Bolletta – gas naturale"
    assert recognize("A letter about travel")[0] is None
    assert recognize("MAV research")[0] is None
    assert detect_date("Data di nascita: 05/02/1992") is None
