"""The rename to Kairos keeps an existing server, its apps, and its credentials working.

New names: KAIROS_* settings, kai_/kaid_/kaia_ credentials, io.kairos.app:/auth, X-Kairos-* headers, kairos-export.
Every older name tested here is marked "legacy name" where the code accepts it.
"""

import hashlib
import json
import secrets
from datetime import timedelta
from unittest.mock import patch
from urllib.parse import parse_qs, urlencode, urlparse

import pytest
from asgiref.sync import async_to_sync
from django.contrib.auth import get_user_model
from django.core.management import call_command
from django.test import Client, override_settings
from django.utils import timezone

from archive import app_auth
from archive.env import env
from archive.mcp_server import GrantVerifier
from archive.models import AgentGrant, ApiToken, DeviceCredential, Document
from archive.portable import export_archive, import_archive
from archive.test_app_auth import PASSWORD, _browser, _csrf, _pkce
from archive.test_portable import build_archive

OLD_CLIENT = {"client_id": "ripiano-android", "redirect_uri": "io.ripiano.app:/auth"}  # legacy name: the older app


def _sha(value):
    return hashlib.sha256(value.encode()).hexdigest()


@pytest.fixture
def owner(db):
    return get_user_model().objects.create_superuser("owner", password=PASSWORD)


# --- Settings ----------------------------------------------------------------------------------------------------

def test_env_reads_the_kairos_name_first_then_the_older_one(monkeypatch):
    monkeypatch.delenv("KAIROS_EXAMPLE_SETTING", raising=False)
    monkeypatch.delenv("RIPIANO_EXAMPLE_SETTING", raising=False)  # legacy name
    assert env("EXAMPLE_SETTING", "fallback") == "fallback"
    monkeypatch.setenv("RIPIANO_EXAMPLE_SETTING", "older")  # legacy name: an existing server's variable
    assert env("EXAMPLE_SETTING", "fallback") == "older"
    monkeypatch.setenv("KAIROS_EXAMPLE_SETTING", "newer")
    assert env("EXAMPLE_SETTING", "fallback") == "newer"
    monkeypatch.setenv("KAIROS_EXAMPLE_SETTING", "")
    assert env("EXAMPLE_SETTING", "fallback") == ""  # set but empty still wins, like a plain environment variable


def test_health_probe_falls_back_to_the_older_public_origin(monkeypatch):
    from archive.health_probe import probe

    monkeypatch.delenv("KAIROS_PUBLIC_ORIGIN", raising=False)
    monkeypatch.setenv("RIPIANO_PUBLIC_ORIGIN", "https://archive.example.test")  # legacy name
    with patch("archive.health_probe.urlopen") as open_url:
        open_url.return_value.__enter__.return_value.status = 200
        probe("http://127.0.0.1:8000/healthz")
    assert open_url.call_args.args[0].get_header("Host") == "archive.example.test"


# --- Credentials -------------------------------------------------------------------------------------------------

@pytest.mark.django_db
def test_new_and_older_personal_api_tokens_both_work(owner):
    for token in ("kai_" + secrets.token_urlsafe(32), "rip_" + secrets.token_urlsafe(32)):  # legacy name: rip_
        ApiToken.objects.create(user=owner, name=token[:4], token_hash=_sha(token), prefix=token[:10],
                                expires_at=timezone.now() + timedelta(days=30))
        api = Client(enforce_csrf_checks=True, HTTP_AUTHORIZATION=f"Token {token}")
        assert api.post("/api/tags", {"name": f"From {token[:4]}"}, content_type="application/json").status_code == 201
        assert api.get("/api/session").status_code == 403  # still a limited personal token
    assert Client(HTTP_AUTHORIZATION="Token rap_" + "x" * 43).get("/api/tags").status_code in (401, 403)


@pytest.mark.django_db
def test_new_and_older_device_credentials_both_work(owner):
    for token in ("kaid_" + secrets.token_urlsafe(32), "ripd_" + secrets.token_urlsafe(32)):  # legacy name: ripd_
        DeviceCredential.objects.create(user=owner, name="Phone", token_hash=_sha(token), prefix=token[:10],
                                        expires_at=timezone.now() + timedelta(days=30))
        phone = Client(enforce_csrf_checks=True, HTTP_AUTHORIZATION=f"Token {token}")
        assert phone.get("/api/tags").status_code == 200
        assert phone.get("/api/account/devices").status_code == 200  # acts like a session, unlike a personal token


@pytest.mark.django_db(transaction=True)
def test_new_and_older_agent_tokens_both_verify(owner):
    for token in ("kaia_" + secrets.token_urlsafe(32), "rpa_" + secrets.token_urlsafe(32)):  # legacy name: rpa_
        AgentGrant.objects.create(owner=owner, name=token[:4], token_hash=_sha(token), scopes=["documents:search"],
                                  expires_at=timezone.now() + timedelta(days=30))
        assert async_to_sync(GrantVerifier().verify_token)(token) is not None
    assert async_to_sync(GrantVerifier().verify_token)("xyz_" + secrets.token_urlsafe(32)) is None


@pytest.mark.django_db
def test_new_tokens_use_the_kairos_prefixes(owner):
    session = Client()
    session.force_login(owner)
    created = session.post("/api/account/tokens", {"name": "Script", "password": PASSWORD}, content_type="application/json").json()
    assert created["token"].startswith("kai_")
    agent = session.post("/api/agents", json.dumps({"password": PASSWORD, "name": "Mac", "scopes": ["documents:search"],
                                                    "expires_in_days": 30}), content_type="application/json").json()
    assert agent["token"].startswith("kaia_")


# --- Browser sign-in for the app ---------------------------------------------------------------------------------

def _sign_in(browser, challenge, **client):
    params = {"response_type": "code", "code_challenge": challenge, "code_challenge_method": "S256",
              "state": "state-value-123456", "device_name": "Pixel 9a", **client}
    page = browser.get("/api/app-auth/authorize?" + urlencode(params))
    assert page.status_code == 200, page.content[:300]
    return page, browser.post("/api/app-auth/authorize", {**params, "password": PASSWORD, "decision": "allow",
                                                          "csrfmiddlewaretoken": _csrf(page)})


@pytest.mark.django_db
@pytest.mark.parametrize("client", [
    {"client_id": app_auth.CLIENT_ID, "redirect_uri": "io.kairos.app:/auth"}, OLD_CLIENT,
])
def test_the_new_and_the_older_app_can_both_sign_in_through_the_browser(owner, client):
    verifier, challenge = _pkce()
    page, response = _sign_in(_browser(owner), challenge, **client)
    scheme = client["redirect_uri"].split(":")[0]
    assert f"the {scheme} link" in page.content.decode()
    assert response.status_code == 303
    target = urlparse(response["Location"])
    assert f"{target.scheme}:{target.path}" == client["redirect_uri"]
    code = parse_qs(target.query)["code"][0]
    exchange = Client(enforce_csrf_checks=True).post("/api/app-auth/token", {
        "grant_type": "authorization_code", "code": code, "code_verifier": verifier, **client}, content_type="application/json")
    assert exchange.status_code == 201, exchange.content
    assert exchange.json()["token"].startswith("kaid_")


@pytest.mark.django_db
@pytest.mark.parametrize("client", [
    {"client_id": app_auth.CLIENT_ID, "redirect_uri": "io.ripiano.app:/auth"},  # legacy name: crossed pair refused
    {"client_id": "ripiano-android", "redirect_uri": "io.kairos.app:/auth"},  # legacy name: crossed pair refused
    {"client_id": ["kairos-android"], "redirect_uri": "io.kairos.app:/auth"},
])
def test_a_client_id_only_goes_back_to_its_own_address(owner, client):
    verifier, challenge = _pkce()
    params = {"response_type": "code", "code_challenge": challenge, "code_challenge_method": "S256",
              "state": "state-value-123456", "device_name": "Pixel 9a", **client}
    if isinstance(client["client_id"], str):
        assert _browser(owner).get("/api/app-auth/authorize?" + urlencode(params)).status_code == 400
    _, allowed = _sign_in(_browser(owner), challenge, client_id=app_auth.CLIENT_ID, redirect_uri=app_auth.REDIRECT_URI)
    code = parse_qs(urlparse(allowed["Location"]).query)["code"][0]
    refused = Client(enforce_csrf_checks=True).post("/api/app-auth/token", {
        "grant_type": "authorization_code", "code": code, "code_verifier": verifier, **client}, content_type="application/json")
    assert refused.status_code == 400
    assert not DeviceCredential.objects.exists()


# --- Headers from the apps and the web container -----------------------------------------------------------------

@pytest.mark.django_db
@pytest.mark.parametrize("prefix", ["HTTP_X_KAIROS_", "HTTP_X_RIPIANO_"])  # legacy name: older header
def test_scan_retries_are_recognised_with_either_header(tmp_path, prefix):
    from uuid import uuid4

    from archive.test_archive import image_upload

    user = get_user_model().objects.create_user("scanner", password=PASSWORD)
    client = Client()
    client.force_login(user)
    headers = {prefix + "SCAN_ID": str(uuid4()), prefix + "CLIENT": "web"}
    with override_settings(MEDIA_ROOT=tmp_path), patch("archive.ingestion.process_document.delay"):
        first = client.post("/api/documents", {"document": image_upload()}, **headers)
        retry = client.post("/api/documents", {"document": image_upload()}, **headers)
    assert first.status_code == 202 and retry.status_code == 200 and retry.json()["id"] == first.json()["id"]
    assert Document.objects.get().source == Document.Source.WEB


@pytest.mark.django_db
@pytest.mark.parametrize("header", ["HTTP_X_KAIROS_FORWARDED", "HTTP_X_RIPIANO_FORWARDED"])  # legacy name: older web image
def test_requests_through_the_web_container_get_the_status_alone(header):
    with patch("archive.health.checks", return_value={"database": "ok", "queue": "ok"}):
        inside = Client().get("/healthz").json()
        outside = Client().get("/healthz", **{header: "1"}).json()
    assert inside == {"status": "ok", "database": "ok", "queue": "ok"}
    assert outside == {"status": "ok"}


# --- Stored messages ---------------------------------------------------------------------------------------------

def test_messages_stored_before_the_rename_are_still_shown_in_italian():
    from archive.api_language import to_italian

    stored = "Ripiano could not read this message"  # legacy name: a mail log entry written by an older release
    assert to_italian(stored) == to_italian("Kairos could not read this message") == "Kairos non è riuscito a leggere questo messaggio"
    assert to_italian("Ripiano is my shelf") == "Ripiano is my shelf"  # legacy name: other text stays as written


# --- Exports -----------------------------------------------------------------------------------------------------

@pytest.mark.django_db(transaction=True)
def test_an_export_made_before_the_rename_still_imports(tmp_path):
    media = tmp_path / "media"
    build_archive(media)
    export = tmp_path / "export"
    with override_settings(MEDIA_ROOT=media):
        export_archive(export)
    manifest_path = export / "manifest.json"
    manifest = json.loads(manifest_path.read_text())
    assert manifest["format"] == "kairos-export"
    manifest["format"] = "ripiano-export"  # legacy name: format written by older releases
    manifest_path.write_text(json.dumps(manifest))
    call_command("flush", interactive=False, verbosity=0)
    with override_settings(MEDIA_ROOT=tmp_path / "fresh"):
        import_archive(export)
    assert Document.objects.count() == 2
