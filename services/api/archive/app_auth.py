"""Browser sign-in for the native app (docs/DECISIONS.md D16).

An OAuth-style authorization code with PKCE (RFC 7636, RFC 8252 "native apps"):

1. The app opens the system browser at ``GET /api/app-auth/authorize`` with a S256 code challenge, a state value,
   and the phone's name. The browser passes the optional gateway like any page and needs a Kairos session
   (with two-step sign-in when it is on). Signed out, it goes to the PWA sign-in and comes back.
2. The person confirms with their password (``POST``, CSRF-protected). Kairos stores a single-use code for
   120 seconds, bound to that person and challenge, and redirects to the app's fixed address ``io.kairos.app:/auth``.
3. The app sends the code and its verifier to ``POST /api/app-auth/token`` and receives a device credential
   ``kaid_…``. Only its hash is kept. It is sent as ``Authorization: Token kaid_…``, never as a cookie, so it needs
   no CSRF token, and it passes the gateway exactly like a personal API token.

A device credential acts like the person's own session: the same permission and admin checks apply, and actions
that ask for the current password still ask for it. It ends after 90 days without use (and at most a year after the
sign-in), when the phone signs out (``DELETE /api/app-auth/token``), when it is removed under Security (both also end the
public share links and bundles made from that phone), when the password changes, when two-step sign-in is turned on from elsewhere, and when the account is turned off.
"""

import base64
import hashlib
import hmac
import json
import re
import secrets
from datetime import timedelta
from urllib.parse import quote, urlencode

from django.http import HttpResponse, HttpResponseRedirect, JsonResponse
from django.middleware.csrf import get_token
from django.utils import timezone
from django.utils.html import escape
from django.views.decorators.csrf import csrf_exempt
from django.views.decorators.http import require_http_methods

from .api_language import display, wants_italian
from .models import AppAuthorizationCode, DeviceCredential

CLIENT_ID = "kairos-android"
REDIRECT_URI = "io.kairos.app:/auth"
LEGACY_CLIENT_ID = "ripiano-android"  # legacy name: the app installed before the rename to Kairos still signs in
LEGACY_REDIRECT_URI = "io.ripiano.app:/auth"  # legacy name: that app's fixed address
# Each app's client id with the one address its approval may be sent to.
APP_CLIENTS = {CLIENT_ID: REDIRECT_URI, LEGACY_CLIENT_ID: LEGACY_REDIRECT_URI}
DEVICE_PREFIX = "kaid_"
LEGACY_DEVICE_PREFIX = "ripd_"  # legacy name: phones signed in before the rename stay signed in
DEVICE_PREFIXES = (DEVICE_PREFIX, LEGACY_DEVICE_PREFIX)
CODE_SECONDS = 120
IDLE_DAYS = 90
MAX_DAYS = 365
MAX_DEVICES = 20

_CHALLENGE = re.compile(r"[A-Za-z0-9_-]{43}")
_VERIFIER = re.compile(r"[A-Za-z0-9._~-]{43,128}")
_STATE = re.compile(r"[A-Za-z0-9._~-]{16,128}")
_CODE = re.compile(r"[A-Za-z0-9_-]{20,100}")

APP_AUTH_ERRORS = {
    "request": "This sign-in request is not valid. Start again from the app.",
    "expired": "This sign-in has expired or was already used. Start again from the app.",
    "verifier": "This sign-in could not be verified. Start again from the app.",
    "limit": "Remove a signed-in device under Security before adding another",
    "throttled": "Too many attempts. Wait a few minutes and try again.",
    "not_app": "Only a signed-in app can sign itself out here",
    "not_found": "Device not found",
    "invalid": "Invalid or expired app sign-in",
}


def hash_secret(value):
    return hashlib.sha256(value.encode()).hexdigest()


def s256(verifier):
    """The PKCE S256 challenge for a verifier: base64url(SHA-256(verifier)) without padding."""
    return base64.urlsafe_b64encode(hashlib.sha256(verifier.encode("ascii")).digest()).rstrip(b"=").decode("ascii")


def _throttle_keys(request):
    # Separate from the password sign-in buckets: failed exchanges must not lock people out of signing in.
    from .throttle import app_auth_exchange_throttle_keys

    return app_auth_exchange_throttle_keys(request)


# --- Authenticating requests -------------------------------------------------------------------------------------

def authenticate(request, token):
    """Act as the phone's owner for this request, or answer 401. Called by ApiTokenMiddleware for `Token kaid_…`."""
    record = None
    if len(token) < 100:
        record = DeviceCredential.objects.select_related("user").filter(token_hash=hash_secret(token)).first()
    now = timezone.now()
    if record is None or record.revoked_at or record.expires_at <= now or not record.user.is_active:
        return JsonResponse({"error": APP_AUTH_ERRORS["invalid"]}, status=401)
    request.user = record.user
    request._dont_enforce_csrf_checks = True  # header credential: a browser never sends it on its own
    request.kairos_auth = "device"
    request.kairos_device = record
    # A password change made from this phone keeps this phone signed in, like the browser session that changes it.
    record.user._kairos_device_credential_id = record.pk
    if not record.last_used_at or now - record.last_used_at > timedelta(minutes=5):
        record.expires_at = min(now + timedelta(days=IDLE_DAYS), record.created_at + timedelta(days=MAX_DAYS))
        DeviceCredential.objects.filter(pk=record.pk).update(last_used_at=now, expires_at=record.expires_at)
    return None


def revoke_device(device_filter, reason):
    """End the matching active phone(s) and the public share links and bundles they created. Returns how many phones.

    Used when a phone is removed under Signed-in devices or signs itself out. (Password changes and turning an account
    off already end all of the person's links.)
    """
    from django.db import transaction

    from .models import ShareBundle, ShareLink

    now = timezone.now()
    with transaction.atomic():
        ids = list(DeviceCredential.objects.select_for_update().filter(revoked_at__isnull=True, **device_filter).values_list("pk", flat=True))
        if not ids:
            return 0
        DeviceCredential.objects.filter(pk__in=ids).update(revoked_at=now, revoked_reason=reason)
        link_reason = "device_signed_out" if reason == "signed_out" else "device_removed"
        ShareLink.objects.filter(device_id__in=ids, revoked_at__isnull=True).update(revoked_at=now, revoked_reason=link_reason)
        bundles = list(ShareBundle.objects.filter(device_id__in=ids, revoked_at__isnull=True))
        if bundles:
            ShareBundle.objects.filter(pk__in=[item.pk for item in bundles]).update(revoked_at=now, revoked_reason=link_reason)
            from .bundle_views import remove_bundle_files

            transaction.on_commit(lambda: remove_bundle_files(bundles))  # their ZIPs go at once, not at the next sweep
    return len(ids)


def end_device_credentials(user_id, reason, keep=None):
    """Sign out every phone of this person (except `keep`) and drop their unused sign-in codes."""
    now = timezone.now()
    devices = DeviceCredential.objects.filter(user_id=user_id, revoked_at__isnull=True)
    if keep:
        devices = devices.exclude(pk=keep)
    devices.update(revoked_at=now, revoked_reason=reason)
    AppAuthorizationCode.objects.filter(user_id=user_id, used_at__isnull=True).update(used_at=now)


# --- The browser page ---------------------------------------------------------------------------------------------

PAGE_CSS = (
    "body{font:16px/1.5 system-ui,sans-serif;margin:0;background:#f6f7f4;color:#1f2a24}"
    "main{max-width:28rem;margin:2rem auto;padding:1.5rem;background:#fff;border-radius:12px}"
    "h1{font-size:1.4rem;margin:0 0 1rem}label{display:block;margin:1rem 0 .25rem;font-weight:600}"
    "input{box-sizing:border-box;width:100%;min-height:48px;font:inherit;padding:.5rem;border:1px solid #6b756f;border-radius:8px}"
    ".actions{display:flex;gap:.75rem;margin-top:1.25rem;flex-wrap:wrap}"
    "button{min-height:48px;min-width:48px;padding:0 1.25rem;font:inherit;border-radius:8px;border:1px solid #183e32;cursor:pointer}"
    ".allow{background:#183e32;color:#fff}.cancel{background:#fff;color:#183e32}"
    ".problem{color:#a0201b;font-weight:600}.warning{border-left:4px solid #a05a00;padding:.25rem 0 .25rem .75rem}.hint{color:#4a554f;font-size:.95rem}"
    "@media (prefers-color-scheme:dark){body{background:#121614;color:#e6ebe7}main{background:#1d2320}"
    "input{background:#121614;color:#e6ebe7}.cancel{background:#1d2320;color:#e6ebe7;border-color:#e6ebe7}"
    ".allow{background:#a8d5bf;color:#102a20;border-color:#a8d5bf}.hint{color:#b4beb8}.problem{color:#ff9b94}}"
)


def _page(request, title, body, status=200):
    lang = "it" if wants_italian(request) else "en"
    html = (f'<!doctype html><html lang="{lang}"><meta charset="utf-8">'
            '<meta name="viewport" content="width=device-width, initial-scale=1">'
            f"<title>{escape(title)}</title><style>{PAGE_CSS}</style><main>{body}</main></html>")
    response = HttpResponse(html, status=status, content_type="text/html; charset=utf-8")
    response["Content-Security-Policy"] = "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'"
    response["Referrer-Policy"] = "no-referrer"
    return response


def _problem_page(request, text, status):
    title = display(request, "This sign-in does not work")
    return _page(request, title, f"<h1>{escape(title)}</h1><p class=\"problem\">{escape(text)}</p>"
                 f"<p>{escape(display(request, 'Start again from the Kairos app.'))}</p>", status)


def _redirect_for(client_id):
    """The fixed address of a known app client, or None."""
    return APP_CLIENTS.get(client_id) if isinstance(client_id, str) else None


def _params(source):
    """The authorization request's fields, or None when any is missing or malformed."""
    values = {name: str(source.get(name, "")) for name in ("response_type", "client_id", "redirect_uri", "code_challenge",
                                                          "code_challenge_method", "state", "device_name")}
    name = "".join(ch for ch in values["device_name"] if ch.isprintable()).strip()
    if (values["response_type"] != "code" or _redirect_for(values["client_id"]) != values["redirect_uri"]
            or values["code_challenge_method"] != "S256" or not _CHALLENGE.fullmatch(values["code_challenge"])
            or not _STATE.fullmatch(values["state"]) or not 1 <= len(name) <= 100):
        return None
    values["device_name"] = name
    return values


def _consent_page(request, params, problem="", status=200):
    title = display(request, "Allow this phone?")
    hidden = "".join(f'<input type="hidden" name="{name}" value="{escape(value)}">' for name, value in params.items())
    question = escape(display(request, "Allow “{0}” to use Kairos as {1}?", params["device_name"], request.user.get_username()))
    problem_html = f'<p class="problem" role="alert">{escape(problem)}</p>' if problem else ""
    body = (
        f"<h1>{escape(title)}</h1><p>{question}</p>"
        # RFC 8252 §8.1: another app on the phone could claim the io.kairos.app address. PKCE keeps a stolen code
        # useless, but a page someone else opened could still be approved by mistake, so the page says plainly what
        # Allow does and when to choose Cancel (residual risk accepted in docs/DECISIONS.md D16).
        f'<p class="warning" role="note"><strong>{escape(display(request, "Allow sends this approval to the Kairos app on this phone, through the {0} link.", params["redirect_uri"].split(":")[0]))}</strong> '
        f"{escape(display(request, 'Only approve if you just tapped “Sign in with the browser” in the Kairos app on your own phone; if you didn’t, choose Cancel.'))}</p>"
        f"<p class=\"hint\">{escape(display(request, 'The phone stays signed in until you sign out on it or remove it under Security.'))}</p>"
        f'<form method="post" action="/api/app-auth/authorize">'
        f'<input type="hidden" name="csrfmiddlewaretoken" value="{escape(get_token(request))}">{hidden}'
        f'<label for="password">{escape(display(request, "Your Kairos password"))}</label>'
        f'<input id="password" type="password" name="password" autocomplete="current-password" required autofocus>'
        f"{problem_html}"
        f'<div class="actions"><button class="allow" type="submit" name="decision" value="allow">{escape(display(request, "Allow"))}</button>'
        f'<button class="cancel" type="submit" name="decision" value="cancel" formnovalidate>{escape(display(request, "Cancel"))}</button></div>'
        "</form>"
    )
    return _page(request, title, body, status)


class _AppRedirect(HttpResponseRedirect):
    status_code = 303
    allowed_schemes = [address.split(":")[0] for address in APP_CLIENTS.values()]


def _back_to_app(params, **values):
    return _AppRedirect(f"{params['redirect_uri']}?{urlencode(values)}")


@require_http_methods(["GET", "POST"])
def authorize(request):
    """The browser page where a signed-in person lets a phone use Kairos."""
    params = _params(request.GET if request.method == "GET" else request.POST)
    if params is None:
        return _problem_page(request, display(request, "The link from the app is incomplete or changed."), 400)
    if getattr(request, "kairos_auth", None):
        # Only a browser session can approve a phone: a phone cannot sign in another phone.
        return _problem_page(request, display(request, "Open this page in a browser where you are signed in to Kairos."), 403)
    if not request.user.is_authenticated:
        if request.method == "GET":
            return HttpResponseRedirect("/?next=" + quote(request.get_full_path(), safe=""))
        return _problem_page(request, display(request, "Open this page in a browser where you are signed in to Kairos."), 401)
    if request.method == "GET":
        return _consent_page(request, params)
    if request.POST.get("decision") != "allow":
        return _back_to_app(params, error="access_denied", state=params["state"])

    from .throttle import record_sign_in_failure, sign_in_blocked, sign_in_throttle_key

    keys = sign_in_throttle_key(request, request.user.get_username())
    if sign_in_blocked(keys):
        return _consent_page(request, params, display(request, "Too many attempts. Wait a few minutes and try again."), 429)
    if not request.user.check_password(request.POST.get("password", "")):
        record_sign_in_failure(keys)
        return _consent_page(request, params, display(request, "Your password is not correct."), 400)
    now = timezone.now()
    AppAuthorizationCode.objects.filter(expires_at__lt=now - timedelta(days=1)).delete()
    code = secrets.token_urlsafe(32)
    AppAuthorizationCode.objects.create(user=request.user, code_hash=hash_secret(code), code_challenge=params["code_challenge"],
                                        device_name=params["device_name"], client_id=params["client_id"],
                                        expires_at=now + timedelta(seconds=CODE_SECONDS))
    return _back_to_app(params, code=code, state=params["state"])


# --- The app's side -----------------------------------------------------------------------------------------------

def _device_json(item, current=None):
    return {"id": str(item.id), "name": item.name, "prefix": item.prefix, "created_at": item.created_at.isoformat(),
            "expires_at": item.expires_at.isoformat(), "last_used_at": item.last_used_at.isoformat() if item.last_used_at else None,
            "current": current is not None and item.pk == current.pk}


def _exchange(request):
    from .throttle import record_sign_in_failure, sign_in_blocked

    keys = _throttle_keys(request)
    if sign_in_blocked(keys):
        return JsonResponse({"error": APP_AUTH_ERRORS["throttled"]}, status=429)
    try:
        body = json.loads(request.body)
    except (json.JSONDecodeError, UnicodeDecodeError):
        body = None
    if not isinstance(body, dict):
        return JsonResponse({"error": "Invalid JSON"}, status=400)
    code, verifier = body.get("code"), body.get("code_verifier")
    if (body.get("grant_type") != "authorization_code" or _redirect_for(body.get("client_id")) is None
            or _redirect_for(body.get("client_id")) != body.get("redirect_uri")
            or not isinstance(code, str) or not _CODE.fullmatch(code) or not isinstance(verifier, str) or not _VERIFIER.fullmatch(verifier)):
        record_sign_in_failure(keys)
        return JsonResponse({"error": APP_AUTH_ERRORS["request"]}, status=400)
    now = timezone.now()
    code_hash = hash_secret(code)
    # Used up first, then checked: a wrong verifier or a replay never gets a second try with the same code.
    if not AppAuthorizationCode.objects.filter(code_hash=code_hash, used_at__isnull=True, expires_at__gt=now).update(used_at=now):
        record_sign_in_failure(keys)
        return JsonResponse({"error": APP_AUTH_ERRORS["expired"]}, status=400)
    grant = AppAuthorizationCode.objects.select_related("user").get(code_hash=code_hash)
    if not hmac.compare_digest(s256(verifier), grant.code_challenge):
        record_sign_in_failure(keys)
        return JsonResponse({"error": APP_AUTH_ERRORS["verifier"]}, status=400)
    # A code is only good for the app it was approved for (a code from before client_id was stored is refused).
    if not grant.client_id or grant.client_id != body["client_id"]:
        record_sign_in_failure(keys)
        return JsonResponse({"error": APP_AUTH_ERRORS["request"]}, status=400)
    user = grant.user
    if not user.is_active:
        return JsonResponse({"error": APP_AUTH_ERRORS["expired"]}, status=400)
    if DeviceCredential.objects.filter(user=user, revoked_at__isnull=True, expires_at__gt=now).count() >= MAX_DEVICES:
        return JsonResponse({"error": APP_AUTH_ERRORS["limit"]}, status=409)
    token = DEVICE_PREFIX + secrets.token_urlsafe(32)
    item = DeviceCredential.objects.create(user=user, name=grant.device_name, token_hash=hash_secret(token), prefix=token[:10],
                                           expires_at=now + timedelta(days=IDLE_DAYS))
    return JsonResponse({**_device_json(item), "token": token, "token_type": "Token", "username": user.get_username(),
                         "owner": user.is_superuser}, status=201)


@csrf_exempt  # the code and verifier in the body are the proof; no cookie is read
@require_http_methods(["POST", "DELETE"])
def token(request):
    """POST: exchange a browser sign-in code for a device credential. DELETE: the phone signs itself out."""
    if request.method == "POST":
        if getattr(request, "kairos_auth", None) or request.META.get("HTTP_AUTHORIZATION"):
            return JsonResponse({"error": APP_AUTH_ERRORS["request"]}, status=400)
        return _exchange(request)
    device = getattr(request, "kairos_device", None)
    if device is None:
        return JsonResponse({"error": APP_AUTH_ERRORS["not_app"]}, status=401)
    revoke_device({"pk": device.pk}, "signed_out")
    return JsonResponse({"revoked": True})


@require_http_methods(["GET"])
def devices(request):
    """The person's signed-in phones."""
    if not request.user.is_authenticated:
        return JsonResponse({"error": "Sign in required"}, status=401)
    current = getattr(request, "kairos_device", None)
    items = DeviceCredential.objects.filter(user=request.user, revoked_at__isnull=True, expires_at__gt=timezone.now())[:50]
    return JsonResponse({"devices": [_device_json(item, current) for item in items]})


@require_http_methods(["DELETE"])
def device_detail(request, device_id):
    """Sign a phone out from anywhere the person is signed in."""
    if not request.user.is_authenticated:
        return JsonResponse({"error": "Sign in required"}, status=401)
    if not revoke_device({"pk": device_id, "user": request.user}, "removed"):
        return JsonResponse({"error": APP_AUTH_ERRORS["not_found"]}, status=404)
    return JsonResponse({"revoked": True})
