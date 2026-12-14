"""Small, offline first-document hints. Never create a vocabulary on the owner's behalf."""
import re
from pathlib import Path

from django.db.models import Q

from .models import Document, DocumentTag, Tag

SCAN = re.compile(r"(?:(?:img|dsc|scan(?:ner)?|scansione|documento?|pdf|photo|foto)[ _.-]*)?[\d_.: ()-]{6,}", re.I)
UTILITY = ("Utilities", "Utenze", "Bollette")
PAYMENT = ("Pagamenti", "Payments", "Bank", "Banca")


def recognize(text):
    header = " ".join(text[:1800].split()).casefold()
    if re.search(r"\benel\s+energia\b", header[:500]):
        if "tutele graduali" in header:
            return "Enel Energia – Servizio a tutele graduali", UTILITY
        if re.search(r"\b(bolletta|fattura)\b", header[:300]):
            return "Enel Energia – Bolletta", UTILITY
        return "Enel Energia – Comunicazione", UTILITY
    if re.search(r"\bm\.?a\.?v\b", header[:400]) and re.search(r"\b(pagamento|versamento|importo|scadenza)\b", header):
        return "Avviso di pagamento MAV", PAYMENT
    if "pagopa" in header and "avviso di pagamento" in header:
        return "Avviso di pagamento pagoPA", ("Pagamenti", "Payments")
    if re.search(r"\b(bolletta|fattura)\b", header[:300]):
        for term, label in (("energia elettrica", "energia elettrica"), ("gas naturale", "gas naturale"), ("servizio idrico", "acqua")):
            if term in header:
                return f"Bolletta – {label}", UTILITY
    return None, ()


def intake_hint(doc, text):
    if doc.status != Document.Status.READY or doc.is_split_source:
        return {}
    label, names = recognize(text)
    if not label:
        return {}
    hint = {}
    if doc.title == Path(doc.original_name).stem and SCAN.fullmatch(doc.title):
        hint["title"] = label
    query = Q()
    for name in names:
        query |= Q(name__iexact=name)
    tags = {t.name.casefold(): t for t in Tag.objects.filter(query, owner_id=doc.owner_id)}
    tag = next((tags[n.casefold()] for n in names if n.casefold() in tags), None)
    if tag and not doc.tag_overrides.filter(tag=tag).exists() and not doc.tag_links.filter(tag=tag).exists():
        hint["tag"] = {"id": str(tag.pk), "name": tag.name}
    return hint


def apply_intake_hint(doc):
    hint = intake_hint(doc, doc.extracted_text)
    if "tag" in hint:
        DocumentTag.objects.get_or_create(document=doc, tag_id=hint["tag"]["id"], defaults={"origin": DocumentTag.Origin.SOURCE})
    if "title" in hint:
        doc.title = hint["title"]
        return ["title"]
    return []
