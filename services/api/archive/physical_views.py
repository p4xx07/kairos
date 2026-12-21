import io
import json
import re
from uuid import UUID

import segno
from django.conf import settings
from django.contrib.auth import get_user_model
from django.db import transaction
from django.db.models import Count, Q
from django.db.models.deletion import ProtectedError
from django.http import HttpResponse, JsonResponse
from django.utils import timezone
from django.utils.html import escape
from django.views.decorators.http import require_http_methods

from .api_language import display, wants_italian
from .models import Document, Location, Movement, PaperCategory, PaperStickerAlias, PhysicalCopy

DEFAULT_PAPER_CATEGORIES = (
    ("MED", "Medical"), ("HOM", "Home"), ("FIN", "Finance and taxes"),
    ("AUT", "Vehicles"), ("PER", "Personal"), ("EVT", "Events and travel"), ("VAR", "Other"),
)


def _ensure_paper_categories(owner):
    for prefix, name in DEFAULT_PAPER_CATEGORIES:
        PaperCategory.objects.get_or_create(owner=owner, prefix=prefix, defaults={"name": name})


def paper_category_json(category):
    return {"id": str(category.id), "prefix": category.prefix, "name": category.name}



def _body(request):
    try:
        value = json.loads(request.body)
        return value if isinstance(value, dict) else None
    except (json.JSONDecodeError, UnicodeDecodeError):
        return None


def _unauthorized(request):
    if not request.user.is_authenticated:
        return JsonResponse({"error": "Sign in required"}, status=401)
    return None


def location_path(location):
    names = []
    while location:
        names.append(location.name)
        location = location.parent
    return list(reversed(names))


def location_json(location):
    return {
        "id": str(location.id), "name": location.name,
        "sticker_code": location.sticker_code,
        "parent_id": str(location.parent_id) if location.parent_id else None,
        "path": location_path(location), "description": location.description,
    }


def copy_json(copy):
    return {
        "id": str(copy.id), "document_id": str(copy.document_id),
        "sticker_code": copy.sticker_code,
        "category_prefix": copy.paper_category.prefix if copy.paper_category_id else None,
        "category_name": copy.paper_category.name if copy.paper_category_id else None,
        "location_id": str(copy.location_id) if copy.location_id else None,
        "location_path": location_path(copy.location),
        "missing_at": copy.missing_at.isoformat() if copy.missing_at else None,
        "reserved_at": copy.reserved_at.isoformat() if copy.reserved_at else None,
        "created_at": copy.created_at.isoformat(),
    }


def _location(owner, raw_id):
    if raw_id is None:
        return None
    try:
        return Location.objects.filter(pk=UUID(str(raw_id)), owner=owner).first()
    except ValueError:
        return None


def _path_parts(value):
    if not isinstance(value, str) or len(value) > 1200:
        return None
    parts = [part.strip() for part in value.strip().strip("/").split("/")]
    if not 1 <= len(parts) <= 12 or any(not part or len(part) > 100 for part in parts):
        return None
    return parts


def _ensure_path(owner, parts, parent=None):
    """Reuse matching siblings and create missing levels under the owner row lock."""
    get_user_model().objects.select_for_update().get(pk=owner.pk)
    for name in parts:
        location = Location.objects.filter(owner=owner, parent=parent, name__iexact=name).order_by("created_at", "id").first()
        parent = location or Location.objects.create(owner=owner, parent=parent, name=name)
    return parent


def _locked_copy(owner, copy_id):
    """Lock parent before copy, matching the document Trash lock order."""
    document_id = PhysicalCopy.objects.filter(pk=copy_id, document__owner=owner).values_list("document_id", flat=True).first()
    if document_id is None or not Document.objects.select_for_update().filter(pk=document_id, owner=owner, trashed_at__isnull=True).exists():
        return None
    return PhysicalCopy.objects.select_for_update(of=("self",)).filter(pk=copy_id, document_id=document_id).first()


@transaction.atomic
@require_http_methods(["GET", "POST"])
def locations(request):
    unauthorized = _unauthorized(request)
    if unauthorized:
        return unauthorized
    if request.method == "GET":
        return JsonResponse({"locations": [location_json(item) for item in Location.objects.filter(owner=request.user).select_related("parent__parent")]})
    body = _body(request)
    if body is None:
        return JsonResponse({"error": "Invalid JSON"}, status=400)
    if "path" in body:
        parts = _path_parts(body["path"])
        if parts is None:
            return JsonResponse({"error": "Use 1 to 12 location names separated by /"}, status=400)
        parent = _location(request.user, body.get("parent_id"))
        if body.get("parent_id") and parent is None:
            return JsonResponse({"error": "Parent location not found"}, status=400)
        location = _ensure_path(request.user, parts, parent)
        return JsonResponse(location_json(location), status=201)
    name = body.get("name", "")
    description = body.get("description", "")
    if not isinstance(name, str) or not name.strip() or len(name.strip()) > 100 or not isinstance(description, str) or len(description) > 500:
        return JsonResponse({"error": "Invalid location name or description"}, status=400)
    parent = _location(request.user, body.get("parent_id"))
    if body.get("parent_id") and parent is None:
        return JsonResponse({"error": "Parent location not found"}, status=400)
    get_user_model().objects.select_for_update().get(pk=request.user.pk)
    if Location.objects.filter(owner=request.user, parent=parent, name__iexact=name.strip()).exists():
        return JsonResponse({"error": "Location already exists here"}, status=409)
    location = Location.objects.create(owner=request.user, name=name.strip(), description=description.strip(), parent=parent)
    return JsonResponse(location_json(location), status=201)


@require_http_methods(["GET", "POST"])
def paper_categories(request):
    unauthorized = _unauthorized(request)
    if unauthorized:
        return unauthorized
    if request.method == "GET":
        _ensure_paper_categories(request.user)
        return JsonResponse({"categories": [paper_category_json(item) for item in PaperCategory.objects.filter(owner=request.user)]})
    body = _body(request)
    if body is None:
        return JsonResponse({"error": "Invalid JSON"}, status=400)
    prefix = body.get("prefix")
    name = body.get("name")
    if not isinstance(prefix, str) or not re.fullmatch(r"[A-Z]{3,5}", prefix) or prefix in {"ASN", "TAG"}:
        return JsonResponse({"error": "Use a unique 3–5 letter uppercase paper prefix"}, status=400)
    if not isinstance(name, str) or not name.strip() or len(name.strip()) > 100:
        return JsonResponse({"error": "Use a category name of at most 100 characters"}, status=400)
    _ensure_paper_categories(request.user)
    category, created = PaperCategory.objects.get_or_create(owner=request.user, prefix=prefix, defaults={"name": name.strip()})
    if not created:
        return JsonResponse({"error": "This paper prefix is already in use"}, status=409)
    return JsonResponse(paper_category_json(category), status=201)


@require_http_methods(["PATCH"])
def paper_category_detail(request, category_id):
    unauthorized = _unauthorized(request)
    if unauthorized:
        return unauthorized
    category = PaperCategory.objects.filter(pk=category_id, owner=request.user).first()
    if category is None:
        return JsonResponse({"error": "Paper category not found"}, status=404)
    body = _body(request)
    name = body.get("name") if body is not None else None
    if not isinstance(name, str) or not name.strip() or len(name.strip()) > 100 or "prefix" in body:
        return JsonResponse({"error": "Choose a name; printed prefixes cannot be changed"}, status=400)
    category.name = name.strip()
    category.save(update_fields=["name"])
    return JsonResponse(paper_category_json(category))


def _descendant_ids(owner, root_id):
    children = {}
    for child_id, parent_id in Location.objects.filter(owner=owner).values_list("id", "parent_id"):
        children.setdefault(parent_id, []).append(child_id)
    ids, pending = set(), [root_id]
    while pending:
        current = pending.pop()
        if current not in ids:
            ids.add(current)
            pending.extend(children.get(current, []))
    return ids


def _update_location(request, location_id):
    body = _body(request)
    if body is None:
        return JsonResponse({"error": "Invalid JSON"}, status=400)
    if "name" not in body and "parent_id" not in body:
        return JsonResponse({"error": "Choose a new name or parent location"}, status=400)
    name = body.get("name")
    if "name" in body and (not isinstance(name, str) or not name.strip() or len(name.strip()) > 100):
        return JsonResponse({"error": "Invalid location name or description"}, status=400)
    with transaction.atomic():
        # Lock every location of this owner so two concurrent moves cannot create a cycle.
        list(Location.objects.select_for_update().filter(owner=request.user).values_list("id", flat=True))
        location = Location.objects.filter(pk=location_id, owner=request.user).first()
        if location is None:
            return JsonResponse({"error": "Location not found"}, status=404)
        parent = location.parent
        if "parent_id" in body:
            raw_parent = body["parent_id"]
            parent = _location(request.user, raw_parent) if raw_parent not in (None, "") else None
            if raw_parent not in (None, "") and parent is None:
                return JsonResponse({"error": "Parent location not found"}, status=400)
            if parent is not None and parent.id in _descendant_ids(request.user, location.id):
                return JsonResponse({"error": "A location cannot go inside itself or a location it contains"}, status=400)
        new_name = name.strip() if "name" in body else location.name
        if Location.objects.filter(owner=request.user, parent=parent, name__iexact=new_name).exclude(pk=location.id).exists():
            return JsonResponse({"error": "Location already exists here"}, status=409)
        # Paper copies keep their location id and movement history; only the displayed path changes.
        location.name = new_name
        location.parent = parent
        location.save(update_fields=["name", "parent"])
    return JsonResponse(location_json(location))


@require_http_methods(["PATCH", "DELETE"])
def location_detail(request, location_id):
    unauthorized = _unauthorized(request)
    if unauthorized:
        return unauthorized
    if request.method == "PATCH":
        return _update_location(request, location_id)
    with transaction.atomic():
        location = Location.objects.select_for_update().filter(pk=location_id, owner=request.user).first()
        if location is None:
            return JsonResponse({"error": "Location not found"}, status=404)
        if location.children.exists():
            return JsonResponse({"error": "Move or delete the locations inside this one first"}, status=409)
        stored = location.physical_copies.all()
        if stored.filter(document__trashed_at__isnull=True).exists():
            return JsonResponse({"error": "Move the paper copies stored here to another location first"}, status=409)
        if stored.exists():
            return JsonResponse({"error": "Paper copies of documents in Trash are still recorded here. Restore and move them, or empty Trash, first"}, status=409)
        try:
            location.delete()
        except ProtectedError:
            return JsonResponse({"error": "Move copies or child locations first"}, status=409)
    return JsonResponse({"deleted": True})


def _code_filter(typed, prefix, field="sticker_code"):
    """Match a sticker code as printed, or typed without its "R-" / "L-" prefix or the hyphen ("MUD3PLDT", "RMUD3PLDT")."""
    typed = typed.strip()
    bare = typed.replace("-", "").replace(" ", "")
    choices = Q(**{f"{field}__iexact": typed}) | Q(**{f"{field}__iexact": prefix + bare})
    if bare[:1].casefold() == prefix[0].casefold():
        choices |= Q(**{f"{field}__iexact": prefix + bare[1:]})
    return choices


def _paper_code_candidates(typed):
    """Try the printed/current format first; a bare MED number must not resolve to R-MED… by accident."""
    text = typed.strip().upper()
    bare = re.sub(r"[\s-]", "", text)
    choices = [text]
    match = re.fullmatch(r"([A-Z]{3,5})([0-9]{1,18})", bare)
    if match:
        choices.append(f"{match[1]}-{int(match[2]):05d}")
    choices.append("R-" + bare)
    if bare.startswith("R"):
        choices.append("R-" + bare[1:])
    return list(dict.fromkeys(choices))


@require_http_methods(["GET"])
def location_lookup(request, sticker_code):
    unauthorized = _unauthorized(request)
    if unauthorized:
        return unauthorized
    location = Location.objects.filter(_code_filter(sticker_code, "L-"), owner=request.user).select_related("parent__parent").first()
    if location is None:
        return JsonResponse({"error": "Location sticker not found"}, status=404)
    ids = _descendant_ids(request.user, location.id)
    copies = PhysicalCopy.objects.filter(location_id__in=ids, document__owner=request.user, document__trashed_at__isnull=True)
    counts = copies.aggregate(
        total=Count("id", filter=Q(missing_at__isnull=True)),
        missing_count=Count("id", filter=Q(missing_at__isnull=False)),
    )
    present = copies.filter(missing_at__isnull=True).select_related("document", "paper_category", "location__parent__parent").order_by("sticker_code")
    missing = copies.filter(missing_at__isnull=False).select_related("document", "paper_category", "location__parent__parent").order_by("sticker_code")
    cursor = request.GET.get("cursor", "")
    missing_cursor = request.GET.get("missing_cursor", "")
    if any(value and not re.fullmatch(r"(?:R-[A-Z0-9]{8}|[A-Z]{3,5}-[0-9]{5,})", value) for value in (cursor, missing_cursor)):
        return JsonResponse({"error": "Invalid container page cursor"}, status=400)
    if cursor:
        present = present.filter(sticker_code__gt=cursor)
    if missing_cursor:
        missing = missing.filter(sticker_code__gt=missing_cursor)
    page = list(present[:51])
    visible = page[:50]
    missing_page = list(missing[:51])
    missing_visible = missing_page[:50]
    return JsonResponse({
        "location": location_json(location),
        "copies": [{"copy": copy_json(copy), "document": {"id": str(copy.document_id), "title": copy.document.title}} for copy in visible],
        "next_cursor": visible[-1].sticker_code if len(page) > 50 else None,
        "missing_copies": [{"copy": copy_json(copy), "document": {"id": str(copy.document_id), "title": copy.document.title}} for copy in missing_visible],
        "missing_next_cursor": missing_visible[-1].sticker_code if len(missing_page) > 50 else None,
        **counts,
    })


LABEL_PATH_LIMIT = 60
DEFAULT_NOTES = set(Movement.Kind.labels)

# Sticker sheet geometry: 70 x 40 mm, 3 mm padding, 30 mm QR code, 3 mm gap -> 31 mm wide text column.
# The code never wraps: its font size is computed from Arial Bold advance widths so it fits the column.
LABEL_CSS = (
    "@page{size:70mm 40mm;margin:0}"
    "body{margin:0;font-family:Arial,Helvetica,sans-serif;color:#183e32}"
    ".label{box-sizing:border-box;width:70mm;height:40mm;padding:3mm;display:flex;gap:3mm;border:1px solid #bbb;overflow:hidden}"
    "svg{width:30mm;height:30mm;flex:none}"
    ".text{flex:1;min-width:0;display:flex;flex-direction:column;overflow:hidden}"
    ".brand{font-size:7pt;line-height:1.2;font-weight:bold}"
    "h1{font-size:10pt;line-height:1.2;margin:1mm 0 .5mm;overflow:hidden;overflow-wrap:anywhere;"
    "display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:3;line-clamp:3}"
    ".code{line-height:1.2;font-weight:bold;letter-spacing:.02em;white-space:nowrap;flex:none}"
    ".path{font-size:7pt;line-height:1.25;margin-top:1.5mm;overflow:hidden;overflow-wrap:anywhere;"
    "display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:3;line-clamp:3}"
    "@media print{.label{border:0}}"
)


# Arial/Helvetica Bold advance widths (1/1000 em) for sticker code characters; unknown characters count as "W".
_CODE_WIDTHS = {"-": 333, **{digit: 556 for digit in "0123456789"}, **dict(zip(
    "ABCDEFGHIJKLMNOPQRSTUVWXYZ",
    (722, 722, 722, 722, 667, 611, 778, 722, 278, 556, 722, 611, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611),
))}
LABEL_CODE_WIDTH_MM = 29.0  # 31 mm column minus a safety margin for font substitution


def code_font_pt(code, width_mm=LABEL_CODE_WIDTH_MM, max_pt=12.0):
    ems = sum(_CODE_WIDTHS.get(char, 944) for char in code.upper()) / 1000 + 0.02 * len(code)
    return round(min(max_pt, width_mm / (ems * 0.3528)), 1) if ems else max_pt


def label_path(names, limit=LABEL_PATH_LIMIT):
    """Join a location path for a sticker, dropping outer locations first so the innermost stay readable."""
    if not names:
        return ""
    kept = [names[-1]]
    for name in reversed(names[:-1]):
        if len(" / ".join([name, *kept])) + 4 > limit:
            break
        kept.insert(0, name)
    text = " / ".join(kept)
    if len(text) > limit:
        text = text[-(limit - 1):]
        return "…" + text
    return ("… / " if len(kept) < len(names) else "") + text


def _label_html(title, brand, svg, heading, code, path_names, lang="en"):
    return (
        f'<!doctype html><html lang="{lang}"><meta charset="utf-8"><title>{escape(title)}</title>'
        f"<style>{LABEL_CSS}</style>"
        f'<div class="label">{svg}<div class="text"><div class="brand">{escape(brand)}</div>'
        f'<h1>{escape(heading[:120])}</h1><div class="code" style="font-size:{code_font_pt(code)}pt">{escape(code)}</div>'
        f'<div class="path">{escape(label_path(path_names))}</div></div></div></html>'
    )


@require_http_methods(["GET"])
def location_label(request, location_id):
    unauthorized = _unauthorized(request)
    if unauthorized:
        return unauthorized
    location = Location.objects.filter(pk=location_id, owner=request.user).select_related("parent__parent").first()
    if location is None:
        return JsonResponse({"error": "Location not found"}, status=404)
    address = f"{settings.PUBLIC_ORIGIN.rstrip('/')}/?location={location.sticker_code}"
    qr = segno.make_qr(address, error="m")
    output = io.BytesIO()
    qr.save(output, kind="svg", scale=3, border=2, dark="#183e32")
    svg = output.getvalue().decode("utf-8")
    html = _label_html(display(request, "Kairos location {0}", location.sticker_code), "kairos · " + display(request, "location"), svg, location.name,
                       location.sticker_code, location_path(location), lang="it" if wants_italian(request) else "en")
    response = HttpResponse(html, content_type="text/html; charset=utf-8")
    response["Content-Security-Policy"] = "default-src 'none'; style-src 'unsafe-inline'"
    return response


@transaction.atomic
@require_http_methods(["GET", "POST"])
def document_copies(request, document_id):
    unauthorized = _unauthorized(request)
    if unauthorized:
        return unauthorized
    queryset = Document.objects.select_for_update() if request.method == "POST" else Document.objects
    document = queryset.filter(pk=document_id, owner=request.user, trashed_at__isnull=True).first()
    if document is None:
        return JsonResponse({"error": "Document not found"}, status=404)
    if request.method == "GET":
        return JsonResponse({"copies": [copy_json(copy) for copy in document.physical_copies.select_related("paper_category", "location__parent__parent")]})
    body = _body(request)
    if body is None:
        return JsonResponse({"error": "Invalid JSON"}, status=400)
    reserve_only = body.get("reserve_only", False)
    if not isinstance(reserve_only, bool):
        return JsonResponse({"error": "Invalid code reservation"}, status=400)
    if "location_path" in body and body.get("location_id") is not None:
        return JsonResponse({"error": "Choose a location or a new path, not both"}, status=400)
    parts = _path_parts(body["location_path"]) if "location_path" in body else None
    if "location_path" in body and parts is None:
        return JsonResponse({"error": "Use 1 to 12 location names separated by /"}, status=400)
    if reserve_only and (body.get("location_id") is not None or parts is not None):
        return JsonResponse({"error": "A reserved code cannot have a paper location"}, status=400)
    location = _location(request.user, body.get("location_id"))
    if body.get("location_id") and location is None:
        return JsonResponse({"error": "Location not found"}, status=400)
    reserved = document.physical_copies.select_for_update().filter(reserved_at__isnull=False).first()
    if reserved:
        if reserve_only:
            return JsonResponse(copy_json(reserved), status=200)
        if parts is not None:
            location = _ensure_path(request.user, parts)
        reserved.reserved_at = None
        reserved.location = location
        reserved.save(update_fields=["reserved_at", "location"])
        Movement.objects.create(physical_copy=reserved, kind=Movement.Kind.PLACEMENT if location else Movement.Kind.CREATED,
                                to_location=location, moved_by=request.user,
                                note="Initial placement" if location else "Sticker created")
        return JsonResponse(copy_json(reserved), status=200)
    if reserve_only and document.physical_copies.exists():
        return JsonResponse({"error": "This document already has a paper code"}, status=409)
    _ensure_paper_categories(request.user)
    prefix = body.get("category_prefix", "VAR")
    if not isinstance(prefix, str):
        return JsonResponse({"error": "Choose a paper category"}, status=400)
    category = PaperCategory.objects.select_for_update().filter(owner=request.user, prefix=prefix).first()
    if category is None:
        return JsonResponse({"error": "Paper category not found"}, status=400)
    allocated = _allocate_paper_code(request.user, category)
    if allocated is None:
        return JsonResponse({"error": "Could not allocate a sticker code"}, status=503)
    number, code = allocated
    if parts is not None:
        location = _ensure_path(request.user, parts)
    copy = PhysicalCopy.objects.create(document=document, sticker_code=code, paper_category=category, paper_number=number,
                                       location=location, reserved_at=timezone.now() if reserve_only else None)
    if reserve_only:
        return JsonResponse(copy_json(copy), status=201)
    if location:
        Movement.objects.create(physical_copy=copy, kind=Movement.Kind.PLACEMENT, to_location=location, moved_by=request.user, note="Initial placement")
    else:
        Movement.objects.create(physical_copy=copy, kind=Movement.Kind.CREATED, moved_by=request.user, note="Sticker created")
    return JsonResponse(copy_json(copy), status=201)


def _allocate_paper_code(owner, category):
    """Call inside a transaction holding the category row lock. Never reuse retired codes."""
    for _ in range(100):
        number = category.next_number
        code = f"{category.prefix}-{number:05d}"
        category.next_number = number + 1
        category.save(update_fields=["next_number"])
        if (not PhysicalCopy.objects.filter(document__owner=owner, sticker_code__iexact=code).exists()
                and not PaperStickerAlias.objects.filter(owner=owner, code__iexact=code).exists()):
            return number, code
    return None


@transaction.atomic
@require_http_methods(["POST"])
def replace_copy_label(request, copy_id):
    unauthorized = _unauthorized(request)
    if unauthorized:
        return unauthorized
    body = _body(request)
    if body is None or not isinstance(body.get("category_prefix"), str):
        return JsonResponse({"error": "Choose a paper category"}, status=400)
    copy = _locked_copy(request.user, copy_id)
    if copy is None:
        return JsonResponse({"error": "Physical copy not found"}, status=404)
    category = PaperCategory.objects.select_for_update().filter(owner=request.user, prefix=body["category_prefix"]).first()
    if category is None:
        return JsonResponse({"error": "Paper category not found"}, status=400)
    allocated = _allocate_paper_code(request.user, category)
    if allocated is None:
        return JsonResponse({"error": "Could not allocate a sticker code"}, status=503)
    number, code = allocated
    previous_code = copy.sticker_code
    PaperStickerAlias.objects.create(owner=request.user, physical_copy=copy, code=previous_code)
    copy.sticker_code = code
    copy.paper_category = category
    copy.paper_number = number
    copy.save(update_fields=["sticker_code", "paper_category", "paper_number"])
    return JsonResponse({"copy": copy_json(copy), "previous_code": previous_code})


@require_http_methods(["PATCH"])
def copy_detail(request, copy_id):
    unauthorized = _unauthorized(request)
    if unauthorized:
        return unauthorized
    body = _body(request)
    if body is None or ("location_id" not in body and "location_path" not in body):
        return JsonResponse({"error": "Choose a location or null"}, status=400)
    if "location_path" in body and body.get("location_id") is not None:
        return JsonResponse({"error": "Choose a location or a new path, not both"}, status=400)
    parts = _path_parts(body["location_path"]) if "location_path" in body else None
    if "location_path" in body and parts is None:
        return JsonResponse({"error": "Use 1 to 12 location names separated by /"}, status=400)
    location = _location(request.user, body.get("location_id"))
    if body.get("location_id") is not None and location is None:
        return JsonResponse({"error": "Location not found"}, status=400)
    note = body.get("note", "")
    if not isinstance(note, str) or len(note) > 300:
        return JsonResponse({"error": "Movement note is too long"}, status=400)
    with transaction.atomic():
        copy = _locked_copy(request.user, copy_id)
        if copy is None:
            return JsonResponse({"error": "Physical copy not found"}, status=404)
        if copy.reserved_at:
            return JsonResponse({"error": "Keep a paper copy before assigning a location"}, status=409)
        if copy.missing_at:
            return JsonResponse({"error": "Mark this paper copy found before moving it"}, status=409)
        if parts is not None:
            location = _ensure_path(request.user, parts)
        if copy.location_id != (location.id if location else None):
            Movement.objects.create(physical_copy=copy, kind=Movement.Kind.MOVE, from_location=copy.location, to_location=location, moved_by=request.user, note=note.strip())
            copy.location = location
            copy.save(update_fields=["location"])
    return JsonResponse(copy_json(copy))


@require_http_methods(["PATCH"])
def copy_status(request, copy_id):
    unauthorized = _unauthorized(request)
    if unauthorized:
        return unauthorized
    body = _body(request)
    if body is None or not isinstance(body.get("missing"), bool):
        return JsonResponse({"error": "Choose whether the copy is missing"}, status=400)
    note = body.get("note", "")
    if not isinstance(note, str) or len(note.strip()) > 300:
        return JsonResponse({"error": "Status note is too long"}, status=400)
    with transaction.atomic():
        copy = _locked_copy(request.user, copy_id)
        if copy is None:
            return JsonResponse({"error": "Physical copy not found"}, status=404)
        if copy.reserved_at:
            return JsonResponse({"error": "No paper copy exists for this reserved code"}, status=409)
        if bool(copy.missing_at) == body["missing"]:
            return JsonResponse({"error": "Paper copy already has this status"}, status=409)
        copy.missing_at = timezone.now() if body["missing"] else None
        copy.save(update_fields=["missing_at"])
        kind = Movement.Kind.MISSING if body["missing"] else Movement.Kind.FOUND
        Movement.objects.create(
            physical_copy=copy, kind=kind,
            from_location=copy.location, to_location=copy.location,
            moved_by=request.user, note=note.strip() or kind.label,
        )
    return JsonResponse(copy_json(copy))


@require_http_methods(["GET"])
def copy_history(request, copy_id):
    unauthorized = _unauthorized(request)
    if unauthorized:
        return unauthorized
    copy = PhysicalCopy.objects.filter(pk=copy_id, document__owner=request.user, document__trashed_at__isnull=True).first()
    if copy is None:
        return JsonResponse({"error": "Physical copy not found"}, status=404)
    return JsonResponse({"movements": [{
        "kind": move.kind,
        "from": location_path(move.from_location),
        "to": location_path(move.to_location),
        # Notes Kairos wrote itself (the movement kind's label) are shown in the request's language.
        "note": display(request, move.note) if move.note in DEFAULT_NOTES else move.note,
        "at": move.created_at.isoformat(),
        "by": move.moved_by.get_username(),
    } for move in copy.movements.select_related("from_location", "to_location", "moved_by")[:50]]})


@require_http_methods(["GET"])
def sticker_lookup(request, sticker_code):
    unauthorized = _unauthorized(request)
    if unauthorized:
        return unauthorized
    copy, alias_code = None, None
    for candidate in _paper_code_candidates(sticker_code):
        copy = PhysicalCopy.objects.filter(sticker_code__iexact=candidate, document__owner=request.user).select_related("document", "paper_category", "location__parent__parent").first()
        if copy is not None:
            break
        alias = PaperStickerAlias.objects.filter(code__iexact=candidate, owner=request.user).select_related("physical_copy__document", "physical_copy__paper_category", "physical_copy__location__parent__parent").first()
        if alias is not None:
            copy, alias_code = alias.physical_copy, alias.code
            break
    if copy is None:
        return JsonResponse({"error": "Sticker not found"}, status=404)
    if copy.document.trashed_at:
        return JsonResponse({"error": "This sticker belongs to a document in Trash. Restore the document to use it again."}, status=410)
    return JsonResponse({"copy": copy_json(copy), "document": {"id": str(copy.document_id), "title": copy.document.title}, "replaced_label": alias_code})


@require_http_methods(["GET"])
def printable_label(request, copy_id):
    unauthorized = _unauthorized(request)
    if unauthorized:
        return unauthorized
    copy = PhysicalCopy.objects.filter(pk=copy_id, document__owner=request.user, document__trashed_at__isnull=True).select_related("document", "paper_category", "location__parent__parent").first()
    if copy is None:
        return JsonResponse({"error": "Physical copy not found"}, status=404)
    address = f"{settings.PUBLIC_ORIGIN.rstrip('/')}/?sticker={copy.sticker_code}"
    qr = segno.make_qr(address, error="m")
    output = io.BytesIO()
    qr.save(output, kind="svg", scale=3, border=2, dark="#183e32")
    svg = output.getvalue().decode("utf-8")
    brand = "kairos" + (f" · {copy.paper_category.name}" if copy.paper_category_id else "")
    html = _label_html(display(request, "Kairos sticker {0}", copy.sticker_code), brand, svg, copy.document.title, copy.sticker_code,
                       [], lang="it" if wants_italian(request) else "en")
    response = HttpResponse(html, content_type="text/html; charset=utf-8")
    response["Content-Security-Policy"] = "default-src 'none'; style-src 'unsafe-inline'"
    return response
