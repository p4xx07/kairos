"""Personal API tokens: `Authorization: Token kai_…` on /api/ requests, acting as the token's owner.

`Token kaid_…` is a phone signed in through the browser (archive/app_auth.py, D16) and is handed over there.
"""

import hashlib
import json
import secrets
from datetime import timedelta

from django.http import JsonResponse
from django.utils import timezone
from django.views.decorators.http import require_http_methods

from .app_auth import DEVICE_PREFIXES, end_device_credentials
from .app_auth import authenticate as authenticate_device
from .models import ApiToken

PREFIX = "kai_"
LEGACY_PREFIX = "rip_"  # legacy name: tokens created before the rename to Kairos keep working
TOKEN_PREFIXES = (PREFIX, LEGACY_PREFIX)
# Anonymous share downloads stay usable even if a client sends a stale token header.
PUBLIC_PREFIXES = ("/api/share-links/", "/api/share-bundles/")
# Tokens cannot mint other credentials, create public links, manage people, or change how people sign in.
BLOCKED_PREFIXES = ("/api/account/", "/api/session", "/api/setup", "/api/agents", "/api/share-bundles", "/api/people", "/api/groups",
                    "/api/object-access", "/api/app-auth")


# Tokens also cannot send documents out of Kairos or change what does (mail, sources, workflows with
# webhooks/email, backups). A leaked token can read and file, but not exfiltrate or reconfigure the archive.
OUTBOUND_PREFIXES = ("/api/mail", "/api/sources", "/api/source-apps", "/api/workflows", "/api/backups", "/api/restore",
                     "/api/browse-exports", "/api/semantic-settings", "/api/trash-retention")
MESSAGES_ERRORS = {
    "security": "API tokens cannot manage sign-in, security, agent access, or public links",
    "outbound": "API tokens cannot send documents out of Kairos or change mail, sources, workflows, or backups",
}


def _blocked(request):
    """The reason a token may not use this route, or None."""
    path = request.path
    if path.startswith(BLOCKED_PREFIXES):
        return "security"
    if request.method != "GET" and path.startswith("/api/documents/") and ("/shares" in path or "/access" in path):
        return "security"
    if path.startswith(OUTBOUND_PREFIXES) or (path.startswith("/api/documents/") and path.endswith("/email")):
        return "outbound"
    return None


def revoke_tokens_on_password_change(sender, instance, **kwargs):
    """A new password ends every API token, agent grant, public share link and bundle (D11), like it ends other sessions."""
    if not instance.pk:
        return
    # Only a password someone set (set_password keeps the raw value in `_password` until save). Django also re-saves
    # the hash after a successful check when its hasher settings change (e.g. a Django upgrade); that is the same
    # password and must not revoke anything.
    if getattr(instance, "_password", None) is None:
        return
    previous = sender.objects.filter(pk=instance.pk).values_list("password", flat=True).first()
    if previous is not None and previous != instance.password:
        ApiToken.objects.filter(user_id=instance.pk, revoked_at__isnull=True).update(revoked_at=timezone.now())
        # Signed-in phones too (D16), except the phone that changed the password itself, like the browser session that does.
        end_device_credentials(instance.pk, "password_changed", keep=getattr(instance, "_kairos_device_credential_id", None))
        # Agent grants too: a stolen session or password must not leave a year-long agent token behind.
        from .models import AgentGrant, ShareBundle, ShareLink

        now = timezone.now()
        AgentGrant.objects.filter(owner_id=instance.pk, revoked_at__isnull=True).update(revoked_at=now, revoked_reason="password_changed")
        # D11: public share links and bundles end too, so a stolen session cannot keep anonymous download access after
        # the owner (or an admin reset) changes the password. They stay ended; the owner creates new ones if needed.
        ShareLink.objects.filter(owner_id=instance.pk, revoked_at__isnull=True).update(revoked_at=now, revoked_reason="password_changed")
        bundles = list(ShareBundle.objects.filter(owner_id=instance.pk, revoked_at__isnull=True))
        ShareBundle.objects.filter(pk__in=[item.pk for item in bundles]).update(revoked_at=now, revoked_reason="password_changed")
        if bundles:
            from django.db import transaction

            from .bundle_views import remove_bundle_files

            transaction.on_commit(lambda: remove_bundle_files(bundles))  # their ZIPs go at once, not at the next sweep


def _hash(token):
    return hashlib.sha256(token.encode()).hexdigest()


class ApiTokenMiddleware:
    """Authenticate API requests that carry a token. Token requests need no CSRF token and cannot manage account security."""

    def __init__(self, get_response):
        self.get_response = get_response

    def __call__(self, request):
        header = request.META.get("HTTP_AUTHORIZATION", "")
        if request.path.startswith("/api/") and header.startswith("Token ") and not (
                request.method == "GET" and request.path.startswith(PUBLIC_PREFIXES) and request.path.count("/") == 3):
            token = header[6:].strip()
            if token.startswith(DEVICE_PREFIXES):
                # A phone signed in through the browser (D16) acts like the person's session: no route list applies.
                refused = authenticate_device(request, token)
                return refused or self.get_response(request)
            record = None
            if token.startswith(TOKEN_PREFIXES) and len(token) < 100:
                record = ApiToken.objects.select_related("user").filter(token_hash=_hash(token)).first()
            now = timezone.now()
            if record is None or record.revoked_at or record.expires_at <= now or not record.user.is_active:
                return JsonResponse({"error": "Invalid or expired API token"}, status=401)
            reason = _blocked(request)
            if reason:
                return JsonResponse({"error": MESSAGES_ERRORS[reason]}, status=403)
            request.user = record.user
            request._dont_enforce_csrf_checks = True
            request.kairos_auth = "token"
            if not record.last_used_at or now - record.last_used_at > timedelta(minutes=5):
                ApiToken.objects.filter(pk=record.pk).update(last_used_at=now)
        return self.get_response(request)


def _json(item):
    return {"id": str(item.id), "name": item.name, "prefix": item.prefix, "created_at": item.created_at.isoformat(),
            "expires_at": item.expires_at.isoformat(), "last_used_at": item.last_used_at.isoformat() if item.last_used_at else None,
            "active": item.revoked_at is None and item.expires_at > timezone.now()}


@require_http_methods(["GET", "POST"])
def tokens(request):
    if not request.user.is_authenticated:
        return JsonResponse({"error": "Sign in required"}, status=401)
    if request.method == "GET":
        return JsonResponse({"tokens": [_json(item) for item in ApiToken.objects.filter(user=request.user, revoked_at__isnull=True)[:50]]})
    try:
        body = json.loads(request.body)
    except (json.JSONDecodeError, UnicodeDecodeError):
        body = None
    if not isinstance(body, dict):
        return JsonResponse({"error": "Invalid JSON"}, status=400)
    from .throttle import record_sign_in_failure, sign_in_blocked, sign_in_throttle_key

    keys = sign_in_throttle_key(request, request.user.get_username())
    if sign_in_blocked(keys):
        return JsonResponse({"error": "Too many attempts. Wait a few minutes and try again."}, status=429)
    if not request.user.check_password(str(body.get("password", ""))):
        record_sign_in_failure(keys)
        return JsonResponse({"error": "Your password is not correct"}, status=400)
    name, days = body.get("name", ""), body.get("expires_in_days", 90)
    if not isinstance(name, str) or not name.strip() or len(name.strip()) > 100:
        return JsonResponse({"error": "Give the token a name (up to 100 characters)"}, status=400)
    if not isinstance(days, int) or isinstance(days, bool) or not 1 <= days <= 365:
        return JsonResponse({"error": "Expiry must be 1–365 days"}, status=400)
    if ApiToken.objects.filter(user=request.user, revoked_at__isnull=True, expires_at__gt=timezone.now()).count() >= 20:
        return JsonResponse({"error": "Revoke an unused token before creating another"}, status=409)
    token = PREFIX + secrets.token_urlsafe(32)
    item = ApiToken.objects.create(user=request.user, name=name.strip(), token_hash=_hash(token), prefix=token[:10],
                                   expires_at=timezone.now() + timedelta(days=days))
    return JsonResponse({**_json(item), "token": token}, status=201)


@require_http_methods(["DELETE"])
def token_detail(request, token_id):
    if not request.user.is_authenticated:
        return JsonResponse({"error": "Sign in required"}, status=401)
    updated = ApiToken.objects.filter(pk=token_id, user=request.user, revoked_at__isnull=True).update(revoked_at=timezone.now())
    if not updated:
        return JsonResponse({"error": "Token not found"}, status=404)
    return JsonResponse({"revoked": True})


def _find_methods(view, seen=None):
    seen = seen if seen is not None else set()
    if id(view) in seen:
        return None
    seen.add(id(view))
    for cell in getattr(view, "__closure__", None) or ():
        value = cell.cell_contents
        if isinstance(value, (list, tuple)) and value and all(isinstance(item, str) and item.isupper() for item in value):
            return [item.lower() for item in value]
    for cell in getattr(view, "__closure__", None) or ():
        value = cell.cell_contents
        if callable(value):
            found = _find_methods(value, seen)
            if found:
                return found
    return None


def _methods(view):
    """HTTP methods allowed by a view decorated with require_http_methods (read from its closures)."""
    return _find_methods(view) or ["get"]


@require_http_methods(["GET"])
def schema(request):
    """OpenAPI 3.1 for every /api/ route; operations in the version-1 contract include body schemas."""
    import re

    if not request.user.is_authenticated:
        return JsonResponse({"error": "Sign in required"}, status=401)

    from django.urls import URLPattern, get_resolver

    from .api_contract import API_VERSION, load, to_openapi

    recorded = load()["operations"]
    paths = {}
    for pattern in get_resolver().url_patterns:
        if not isinstance(pattern, URLPattern):
            continue
        route = str(pattern.pattern)
        if not route.startswith("api/"):
            continue
        parameters = []
        def replace(match):
            kind, name = match.group(1), match.group(2)
            parameters.append({"name": name, "in": "path", "required": True,
                               "schema": {"type": "integer"} if kind == "int" else {"type": "string", **({"format": "uuid"} if kind == "uuid" else {})}})
            return "{" + name + "}"
        path = "/" + re.sub(r"<(?:(\w+):)?(\w+)>", replace, route)
        operations = {}
        for method in _methods(pattern.callback):
            operations[method] = {
                "operationId": f"{method}_{pattern.callback.__name__}",
                "summary": (pattern.callback.__doc__ or pattern.callback.__name__.replace("_", " ")).strip().splitlines()[0],
                "parameters": parameters, "responses": {"200": {"description": "JSON response"}},
            }
            entry = recorded.get(f"{method.upper()} {path}")
            if entry:
                operations[method].update(to_openapi(entry))
                operations[method]["x-kairos-contract"] = f"v{API_VERSION}"
        paths[path] = operations
    return JsonResponse({
        "openapi": "3.1.0",
        "info": {"title": "Kairos API", "version": API_VERSION,
                 "description": "Operations marked x-kairos-contract follow the version-1 compatibility promise: fields may be added, never removed or retyped."},
        "components": {"securitySchemes": {
            "session": {"type": "apiKey", "in": "cookie", "name": "sessionid"},
            "token": {"type": "apiKey", "in": "header", "name": "Authorization", "description": "Token kai_… (personal API token) or Token kaid_… (a phone signed in through the browser)"},
        }},
        "security": [{"session": []}, {"token": []}],
        "paths": dict(sorted(paths.items())),
    })
