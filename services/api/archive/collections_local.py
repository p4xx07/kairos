"""Owner-only, deterministic document collections. Store facts, never OCR excerpts."""
import re
from collections import Counter, defaultdict
from decimal import Decimal

from django.db.models.functions import Right, Substr
from django.utils import timezone

from .attention_suggestions import PAID_RECEIPT, _dates_after_labels
from .models import Document, DocumentTag, PaymentNotice

LIMIT = 24000
TAIL = 16000
PAGE = 12
PATTERNS = {
    "bills": r"bollett[ae]|utilities|utenze|utility bills?|bills?|enel(?: energia)?|a2a energia|eni plenitude|servizio elettrico nazionale|fornitura (?:di )?(?:gas|energia|acqua)|energia elettrica|servizio idrico|fattura (?:luce|gas|internet|telefonica)|electricity|gas supply|water supply",
    "payments": r"pagamenti?|payments?|pago\s?pa|m\.?a\.?v|avviso di pagamento|f\s?24|tari|imu|bonifico|bollettino postale|ricevuta di pagamento|payment receipt|quietanza|da pagare|fattur[ae]|invoices?",
    "home": r"casa|home|affitto|locazione|condomin\w*|mutuo|rogito|catastale|assicurazione abitazione|mortgage|lease agreement|rent or mortgage|home insurance",
    "auto": r"auto|autoveicolo|targa|r\.?c\.?a|rc auto|assicurazione auto|bollo auto|tassa automobilistica|revisione auto|revisione veicol\w*|patente|car insurance|vehicles?|vehicle tax|car service",
    "health": r"salute|health|refert[oi]|farmacia|farmacie|visita medica|ospedale|sanitari[oa]|prescrizione medica|analisi del sangue|medical reports?|pharmacy|hospital|blood test",
}
RULES = {key: re.compile(r"\b(?:" + pattern + r")\b", re.I) for key, pattern in PATTERNS.items()}
GROUPS = (*RULES, "deadlines")
# In two-column bills both headers precede both values in the OCR stream.
# Only skip an explicitly denominated amount, never an arbitrary run of text.
BILL_ROW = re.compile(
    r"\bimporto\s+entro\s+il\s*[:\-]?\s*(\d{1,3}(?:\.\d{3})+,\d{2}|\d{1,7}[.,]\d{2})\s*(?:€|eur(?:o)?\b)\s*",
    re.I,
)
DUE = re.compile(r"\b(?:data (?:di )?scadenza(?: (?:del )?pagamento)?|scadenza(?: (?:del )?pagamento)?|quando scade|entro quando(?: devo pagare)?|scade il|(?:pagare|pagamento|versare|pagata|pagato) entro|entro il|da pagare entro|termine di pagamento|valido fino al|valida fino al|rinnovo il|payment due|due date|pay by|expires? on)\b\s*[?:\-]?\s*", re.I)
TOTAL = re.compile(r"\b(?:totale(?: (?:da pagare|bolletta|fattura|documento|complessivo))?|importo (?:totale(?: da pagare)?|da pagare|dovuto)|quanto (?:devo pagare|pagare|pago)|amount due|total due)\s*[?:]?\s*(?:€|eur(?:o)?)?\s*(\d{1,3}(?:\.\d{3})+,\d{2}|\d{1,7}[.,]\d{2}|\d{1,7})\s*(?:€|eur(?:o)?\b)", re.I)
PREFIX = re.compile(r"\b(?:totale(?: da pagare| bolletta| fattura)?|importo (?:totale|da pagare|dovuto)|quanto (?:devo pagare|pagare|pago)|amount due|total due)\s*[?:]?\s*(?:€|eur(?:o)?)\s*(\d{1,3}(?:\.\d{3})+,\d{2}|\d{1,7}[.,]\d{2}|\d{1,7})(?![\d.,])", re.I)
USAGE = re.compile(r"\b(?:consum[oi]|quanto ho consumato\??|consumo di energia|consumi di energia|consumo gas|consumo luce|consumo totale|total consumption|consumption|usage)(?: (?:del periodo|nel periodo|del mese|fatturat[oi](?: nel periodo)?|in bolletta|rilevat[oi]|di periodo|totale|effettiv[oi]))?\s*[:=]?\s*(\d{1,3}(?:\.\d{3})+|\d{1,7})(,\d{1,3}|\.\d{1,2})?\s*(kwh|smc|m³|m3)\b", re.I)


def groups(text):
    text = text.replace("_", " ")
    return {key for key, pattern in RULES.items() if pattern.search(text)}


def extract(text, *, tail=None):
    text = text or ""
    # The detachable payment slip is often the last page. Never join arbitrary
    # numbers at the cut between samples, or count unrelated totals in the tail.
    if tail is None:
        tail = text[LIMIT - 201:][-TAIL:]
    text = " ".join(text[:LIMIT].split())
    slip = " ".join(tail.split())
    categories = groups(text[:3000])
    result = {"groups": sorted(categories)}
    today = timezone.localdate()
    dates = _dates_after_labels(text, BILL_ROW, today, include_past=True)
    dates.update(_dates_after_labels(slip, BILL_ROW, today, include_past=True))
    # Prefer the date paired with the explicit payment amount to incidental dates.
    structured = bool(dates)
    if not structured:
        dates = _dates_after_labels(text, DUE, today, include_past=True)
    # "Deve essere pagata entro ..." is an instruction, not a receipt.
    receipt_text = re.sub(r"\bpagat[oa]\s+entro\b", "", text, flags=re.I)
    if structured:
        # General advice and previous bills can mention past payments. Check the
        # actual payment table and document heading for evidence of a receipt.
        receipt_text = receipt_text[:350] + " " + " ".join(
            match.group(0) for match in re.finditer(r"importo entro il.{0,110}", receipt_text, re.I)
        )
    if len(dates) == 1 and not PAID_RECEIPT.search(receipt_text):
        result["due"] = dates.pop().isoformat()
    amounts = set()
    for pattern, sample in ((TOTAL, text), (PREFIX, text), (BILL_ROW, text), (BILL_ROW, slip)):
        for value in pattern.findall(sample):
            if "," in value:
                value = value.replace(".", "").replace(",", ".")
            amounts.add(int(Decimal(value) * 100))
    if len(amounts) == 1:
        result["cents"] = amounts.pop()
    readings = defaultdict(set)
    for number, fraction, unit in USAGE.findall(text):
        key = {"kwh": "kWh", "smc": "Smc", "m3": "m³", "m³": "m³"}[unit.lower()]
        readings[key].add(Decimal(number.replace(".", "") + fraction.replace(",", ".")))
    if readings:
        result["usage"] = {unit: str(next(iter(values))) for unit, values in readings.items() if len(values) == 1}
    return result


def backfill(limit=100):
    """Bound memory and never overwrite a newer OCR result."""
    pending = Document.objects.filter(status="ready", collection_facts__isnull=True, trashed_at=None, is_split_source=False)
    batch = pending.annotate(
        sample=Substr("extracted_text", 1, LIMIT), tail=Right(Substr("extracted_text", LIMIT - 200), TAIL),
    ).order_by("-created_at").values("id", "processed_at", "sample", "tail")[:limit]
    for row in batch:
        pending.filter(id=row["id"], processed_at=row["processed_at"]).update(collection_facts=extract(row["sample"], tail=row["tail"]))
    return len(batch)


def dashboard(documents, requested, offset):
    ready = documents.filter(status="ready")
    today = timezone.localdate().isoformat()
    tags = defaultdict(set)
    for pk, name in DocumentTag.objects.filter(document__in=ready).values_list("document_id", "tag__name").iterator():
        tags[pk].update(groups(name))
    notices = defaultdict(list)
    for pk, cents, paid in PaymentNotice.objects.filter(document__in=ready).values_list("document_id", "amount_cents", "paid_at"):
        notices[pk].append((cents, paid))
    counts = Counter(dict.fromkeys(GROUPS, 0))
    months = Counter()
    seen = set()
    items = []
    remaining = documents.filter(status__in=["pending", "processing"]).count()
    selected = requested if requested in GROUPS else "bills"
    rows = ready.order_by("-created_at", "-id").values_list(
        "id", "title", "correspondent__name", "document_type__name", "collection_facts", "document_date",
        "action_status", "action_due_date", "original_sha256")
    for pk, title, sender, kind, facts, issued, status, manual_due, digest in rows.iterator(chunk_size=500):
        if facts is None:
            remaining += 1
            facts = {}
        matched = groups(" ".join(filter(None, (title, sender, kind)))) | tags.get(pk, set()) | set(facts.get("groups", []))
        due = facts.get("due")
        cents = facts.get("cents")
        if pk in notices:
            matched.add("payments")
            if len(notices[pk]) == 1 and cents is None:
                cents = notices[pk][0][0]
            if all(paid for _, paid in notices[pk]):
                due = None
        if status == "done":
            due = None
        elif status == "open" and manual_due:
            due = manual_due.isoformat()
        if due:
            matched.add("deadlines")
        counts.update(matched)
        if "bills" in matched and cents is not None and issued and digest not in seen:
            months[issued.isoformat()[:7]] += cents
            if digest:
                seen.add(digest)
        if selected in matched:
            items.append({"id": pk, "title": title, "date": issued.isoformat() if issued else None,
                          "due": due, "cents": cents, "usage": facts.get("usage", {})})
    if selected == "deadlines":
        items.sort(key=lambda item: item["due"])
    elif selected == "bills":
        items.sort(key=lambda item: item["date"] or "", reverse=True)
    offset = min(offset, max(0, (len(items) - 1) // PAGE * PAGE))
    return {"counts": counts, "selected": selected, "offset": offset, "page_size": PAGE, "remaining": remaining,
            "items": items[offset:offset + PAGE], "today": today,
            "months": [{"month": key, "cents": months[key]} for key in sorted(months)[-12:]]}
