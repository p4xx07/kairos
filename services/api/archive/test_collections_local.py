from datetime import date

import pytest
from django.contrib.auth import get_user_model
from django.utils import timezone

from archive.collections_local import PAGE, backfill, extract, groups
from archive.models import Document, Tag

ENEL = """Enel Energia
Bolletta per la fornitura di energia elettrica
Totale da pagare 1.234,56 €
Consumi fatturati 225 kWh
Scadenza 12/04/2025"""


def test_italian_electricity_bill_and_other_documents():
    facts = extract(ENEL)
    assert "bills" in facts["groups"]
    assert facts["usage"] == {"kWh": "225"}
    assert facts["cents"] == 123456 and facts["due"] == "2025-04-12"
    assert extract("Bolletta gas\nTotale € 42,20\nConsumo del periodo 16,5 Smc")["usage"] == {"Smc": "16.5"}
    assert extract("Fattura acqua Consumo 20 m³")["usage"] == {"m³": "20"}
    assert "payments" in groups("modello F24")
    assert "home" in groups("Contratto di locazione")
    assert "auto" in groups("Bollo auto")
    assert "health" in groups("Referto ospedale")
    assert extract("Passaporto valido fino al 10 marzo 2025")["due"] == "2025-03-10"


def test_no_guesses_from_unrelated_or_conflicting_figures():
    assert extract("Enel Energia - Servizio a tutele graduali. Dal 1 aprile 2027") == {"groups": ["bills"]}
    assert "cents" not in extract("Enel Energia: 12,20 euro. Totale -45,00 €")
    assert "cents" not in extract("Totale € 20,00 Totale 45,00 EUR")
    assert not extract("Consumi 15 kWh. Consumi 33 kWh").get("usage")
    assert "due" not in extract("Ricevuta di pagamento. Scadenza 10/03/2025")
    assert "due" not in extract("Scadenza 10/03/2025 Scadenza 12/04/2025")


@pytest.mark.django_db
def test_existing_archive_isolation_months_paging_and_manual_dates(client):
    owner = get_user_model().objects.create_user("archive")
    other = get_user_model().objects.create_user("other")
    url = "/api/overview?collection="
    assert client.get(url + "bills").status_code == 401
    client.force_login(owner)

    def create(**kw):
        return Document.objects.create(**dict(dict(owner=owner, title="Scan", original_size=10, original_sha256="same",
            document_date=date(2025, 3, 5), extracted_text=ENEL, status="ready"), **kw))

    doc = create()
    create(owner=other)
    create(trashed_at=timezone.now())
    create(is_split_source=True)
    create(status="pending")
    create(action_status="done")
    tag = Tag.objects.create(owner=owner, name="Salute")
    doc.tags.add(tag)
    backfill()
    response = client.get(url + "bills").json()
    assert response["counts"]["bills"] == 2 and response["counts"]["health"] == 1
    assert response["months"] == [{"month": "2025-03", "cents": 123456}]
    assert response["counts"]["deadlines"] == 1
    assert response["items"][0]["usage"]["kWh"] == "225"
    assert backfill() == 0
    doc.action_status, doc.action_due_date = "open", date(2026, 8, 2)
    doc.save(update_fields=["action_status", "action_due_date"])
    assert client.get(url + "deadlines").json()["items"][0]["due"] == "2026-08-02"
    for _ in range(PAGE):
        create(title="Bolletta")
    assert len(client.get(url + f"bills&offset={PAGE}").json()["items"]) == 2


def test_enel_question_labels():
    data = extract("Enel Energia Quanto devo pagare? € 57,90 Entro quando? 20/05/2025 Quanto ho consumato? 85 kWh")
    assert data["due"] == "2025-05-20"
    assert data["cents"] == 5790
    assert data["usage"] == {"kWh": "85"}


def test_two_column_bill_only_uses_an_adjacent_payment_date():
    row = "Quanto e quando pagare? Importo\nEntro il\n68,12 Euro\n18/11/2025"
    facts = extract("Enel Energia " + row + " Data di scadenza del contratto 01/01/2026")
    assert facts["due"] == "2025-11-18" and facts["cents"] == 6812
    assert extract(row + " Deve essere pagata entro la data di scadenza")["due"] == "2025-11-18"
    assert "due" not in extract(row + " Ricevuta di pagamento")
    assert "due" not in extract(row + " Importo entro il 39,00 € 01/02/2025")
    assert "due" not in extract("Importo entro il 68,12 Euro Fattura del 18/11/2025")


@pytest.mark.django_db
def test_final_payment_slip_in_long_bill_is_seen_on_intake_and_backfill():
    owner = get_user_model().objects.create_user("slip")
    text = "Enel Energia Scadenza 10/01/2025 Consumo 245 kWh " + ("note " * 9000)
    text += "IMPORTO ENTRO IL 86,09 Euro 29/11/2025 pagata entro la data di scadenza"
    facts = extract(text)
    assert facts["due"] == "2025-11-29" and facts["cents"] == 8609
    doc = Document.objects.create(owner=owner, title="Scan", original_size=10, extracted_text=text, status="ready")
    assert backfill() == 1
    doc.refresh_from_db()
    assert doc.collection_facts == facts
