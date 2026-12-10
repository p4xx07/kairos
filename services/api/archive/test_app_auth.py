"""Browser sign-in for the native app (D16): authorization code + PKCE, device credentials, and revocation."""

import re
import secrets
from datetime import timedelta
from urllib.parse import parse_qs, urlencode, urlparse

import pytest
from django.contrib.auth import get_user_model
from django.test import Client
from django.utils import timezone

from archive import app_auth
from archive.models import ApiToken, AppAuthorizationCode, DeviceCredential, Tag

PASSWORD = "secure-password-1"


def _pkce():
    verifier = secrets.token_urlsafe(48)
    return verifier, app_auth.s256(verifier)


def _params(challenge, state="state-value-123456", **overrides):
    values = {"response_type": "code", "client_id": app_auth.CLIENT_ID, "redirect_uri": app_auth.REDIRECT_URI,
              "code_challenge": challenge, "code_challenge_method": "S256", "state": state, "device_name": "Pixel 9a"}
    values.update(overrides)
    return values


def _browser(user):
    browser = Client(enforce_csrf_checks=True)
    browser.force_login(user)
    return browser


def _csrf(page):
    return re.search(r'name="csrfmiddlewaretoken" value="([^"]+)"', page.content.decode()).group(1)


def _allow(browser, challenge, state="state-value-123456", password=PASSWORD, decision="allow", **overrides):
    page = browser.get("/api/app-auth/authorize?" + urlencode(_params(challenge, state, **overrides)))
    assert page.status_code == 200, page.content[:300]
    return browser.post("/api/app-auth/authorize", {**_params(challenge, state, **overrides), "password": password,
                                                    "decision": decision, "csrfmiddlewaretoken": _csrf(page)})


def _code(response, state="state-value-123456"):
    assert response.status_code == 303, response.content[:300]
    target = urlparse(response["Location"])
    assert f"{target.scheme}:{target.path}" == app_auth.REDIRECT_URI
    query = parse_qs(target.query)
    assert query["state"] == [state]
    return query["code"][0]


def _exchange(code, verifier, **overrides):
    body = {"grant_type": "authorization_code", "code": code, "code_verifier": verifier, "client_id": app_auth.CLIENT_ID,
            "redirect_uri": app_auth.REDIRECT_URI, **overrides}
    return Client(enforce_csrf_checks=True).post("/api/app-auth/token", body, content_type="application/json")


def _sign_in(user, name="Pixel 9a"):
    verifier, challenge = _pkce()
    response = _exchange(_code(_allow(_browser(user), challenge, device_name=name)), verifier)
    assert response.status_code == 201, response.content
    return response.json()


def _phone(token):
    return Client(enforce_csrf_checks=True, HTTP_AUTHORIZATION=f"Token {token}")


@pytest.fixture
def owner(db):
    return get_user_model().objects.create_superuser("owner", password=PASSWORD)


@pytest.mark.django_db
def test_pkce_s256_matches_the_rfc_example():
    # RFC 7636 appendix B.
    assert app_auth.s256("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk") == "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"


@pytest.mark.django_db
def test_full_flow_gives_a_device_credential_that_acts_like_a_session(owner):
    verifier, challenge = _pkce()
    browser = _browser(owner)
    page = browser.get("/api/app-auth/authorize?" + urlencode(_params(challenge)))
    html = page.content.decode()
    assert page.status_code == 200 and "Pixel 9a" in html and "owner" in html and 'type="password"' in html
    assert "frame-ancestors 'none'" in page["Content-Security-Policy"] and page["Cache-Control"] == "private, no-store"
    code = _code(browser.post("/api/app-auth/authorize", {**_params(challenge), "password": PASSWORD, "decision": "allow",
                                                          "csrfmiddlewaretoken": _csrf(page)}))
    stored = AppAuthorizationCode.objects.get()
    assert code not in stored.code_hash and stored.expires_at <= timezone.now() + timedelta(seconds=app_auth.CODE_SECONDS)

    response = _exchange(code, verifier)
    assert response.status_code == 201
    data = response.json()
    token = data["token"]
    assert token.startswith("kaid_") and len(token) >= 40 and data["token_type"] == "Token"
    assert data["name"] == "Pixel 9a" and data["username"] == "owner" and data["owner"] is True and data["prefix"] == token[:10]
    device = DeviceCredential.objects.get()
    assert token not in device.token_hash and device.user == owner

    phone = _phone(token)
    # No CSRF token needed: the credential is a header a browser never sends on its own.
    assert phone.post("/api/tags", {"name": "From phone"}, content_type="application/json").status_code == 201
    session = phone.get("/api/session").json()
    assert session["authenticated"] is True and session["username"] == "owner" and session["owner"] is True
    # Privileged routes that a personal API token cannot reach.
    for path in ("/api/people", "/api/workflows", "/api/mail", "/api/sources", "/api/backups", "/api/agents", "/api/account/security",
                 "/api/account/tokens", "/api/account/devices"):
        assert phone.get(path).status_code == 200, path
    listed = phone.get("/api/account/devices").json()["devices"]
    assert [(item["name"], item["current"]) for item in listed] == [("Pixel 9a", True)]
    assert "token" not in listed[0]
    # Re-auth actions still need the current password, exactly like a session.
    assert phone.post("/api/account/tokens", {"name": "x", "password": "wrong"}, content_type="application/json").status_code == 400
    assert phone.post("/api/account/security/setup", {"password": "wrong"}, content_type="application/json").status_code == 400
    assert phone.post("/api/account/password", {"current_password": "wrong", "new_password": "another-secure-password-9"},
                      content_type="application/json").status_code == 400
    assert DeviceCredential.objects.get().last_used_at is not None


@pytest.mark.django_db
def test_personal_api_tokens_stay_blocked_where_a_device_credential_is_allowed(owner):
    device = _sign_in(owner)["token"]
    session = Client()
    session.force_login(owner)
    personal = session.post("/api/account/tokens", {"name": "Script", "password": PASSWORD}, content_type="application/json").json()["token"]
    for path in ("/api/people", "/api/workflows", "/api/account/devices"):
        assert _phone(personal).get(path).status_code == 403, path
        assert _phone(device).get(path).status_code == 200, path
    # A personal token cannot sign phones in or out either.
    assert _phone(personal).delete("/api/app-auth/token").status_code == 403
    assert _phone(personal).get("/api/app-auth/authorize?" + urlencode(_params(_pkce()[1]))).status_code == 403


@pytest.mark.django_db
def test_admin_only_rules_still_apply_to_a_device_credential(owner):
    person = get_user_model().objects.create_user("person", password=PASSWORD)
    phone = _phone(_sign_in(person)["token"])
    assert phone.get("/api/session").json()["owner"] is False
    assert phone.get("/api/backups").status_code == 403


@pytest.mark.django_db
def test_authorize_needs_a_browser_session(owner):
    _, challenge = _pkce()
    anonymous = Client(enforce_csrf_checks=True)
    query = urlencode(_params(challenge))
    response = anonymous.get("/api/app-auth/authorize?" + query)
    assert response.status_code == 302
    assert urlparse(response["Location"]).path == "/"
    assert parse_qs(urlparse(response["Location"]).query)["next"] == ["/api/app-auth/authorize?" + query]
    # A POST without a session creates nothing (CSRF refuses it first; a forged token cannot help).
    assert anonymous.post("/api/app-auth/authorize", {**_params(challenge), "password": PASSWORD, "decision": "allow"}).status_code == 403
    loose = Client()
    assert loose.post("/api/app-auth/authorize", {**_params(challenge), "password": PASSWORD, "decision": "allow"}).status_code == 401
    assert not AppAuthorizationCode.objects.exists()
    # A phone cannot approve another phone.
    phone = _phone(_sign_in(owner)["token"])
    assert phone.get("/api/app-auth/authorize?" + query).status_code == 403


@pytest.mark.django_db
def test_allow_needs_csrf_and_the_password(owner):
    _, challenge = _pkce()
    browser = _browser(owner)
    assert browser.post("/api/app-auth/authorize", {**_params(challenge), "password": PASSWORD, "decision": "allow"}).status_code == 403
    wrong = _allow(browser, challenge, password="wrong")
    assert wrong.status_code == 400 and "password is not correct" in wrong.content.decode()
    assert not AppAuthorizationCode.objects.exists()


@pytest.mark.django_db
def test_cancel_goes_back_without_a_code(owner):
    _, challenge = _pkce()
    response = _allow(_browser(owner), challenge, password="", decision="cancel")
    assert response.status_code == 303
    query = parse_qs(urlparse(response["Location"]).query)
    assert query == {"error": ["access_denied"], "state": ["state-value-123456"]}
    assert not AppAuthorizationCode.objects.exists()


@pytest.mark.django_db
@pytest.mark.parametrize("override", [
    {"redirect_uri": "https://evil.example/auth"}, {"redirect_uri": "io.kairos.app:/other"}, {"client_id": "other"},
    {"code_challenge_method": "plain"}, {"response_type": "token"}, {"code_challenge": "short"}, {"state": "x"},
    {"state": "has spaces in it, too long?"}, {"device_name": ""}, {"device_name": "x" * 101},
])
def test_bad_authorization_requests_never_redirect(owner, override):
    _, challenge = _pkce()
    browser = _browser(owner)
    page = browser.get("/api/app-auth/authorize?" + urlencode(_params(challenge, **override)))
    assert page.status_code == 400 and "Location" not in page and page["Content-Type"].startswith("text/html")
    page_ok = browser.get("/api/app-auth/authorize?" + urlencode(_params(challenge)))
    posted = browser.post("/api/app-auth/authorize", {**_params(challenge, **override), "password": PASSWORD, "decision": "allow",
                                                      "csrfmiddlewaretoken": _csrf(page_ok)})
    assert posted.status_code == 400 and "Location" not in posted
    assert not AppAuthorizationCode.objects.exists()


@pytest.mark.django_db
def test_device_name_is_escaped(owner):
    _, challenge = _pkce()
    page = _browser(owner).get("/api/app-auth/authorize?" + urlencode(_params(challenge, device_name="<script>x</script>")))
    assert "<script>" not in page.content.decode() and "&lt;script&gt;" in page.content.decode()


@pytest.mark.django_db
def test_code_is_single_use_and_bound_to_the_verifier(owner):
    verifier, challenge = _pkce()
    code = _code(_allow(_browser(owner), challenge))
    assert _exchange(code, verifier).status_code == 201
    replay = _exchange(code, verifier)
    assert replay.status_code == 400 and "already used" in replay.json()["error"]
    assert DeviceCredential.objects.count() == 1

    # A wrong verifier fails and burns the code, so the right one cannot follow.
    verifier, challenge = _pkce()
    code = _code(_allow(_browser(owner), challenge))
    wrong = _exchange(code, secrets.token_urlsafe(48))
    assert wrong.status_code == 400 and "could not be verified" in wrong.json()["error"]
    assert _exchange(code, verifier).status_code == 400
    assert DeviceCredential.objects.count() == 1


@pytest.mark.django_db
def test_code_expires(owner):
    verifier, challenge = _pkce()
    code = _code(_allow(_browser(owner), challenge))
    AppAuthorizationCode.objects.update(expires_at=timezone.now() - timedelta(seconds=1))
    assert _exchange(code, verifier).status_code == 400
    assert not DeviceCredential.objects.exists()


@pytest.mark.django_db
@pytest.mark.parametrize("override", [
    {"redirect_uri": "io.kairos.app:/other"}, {"client_id": "other"}, {"grant_type": "password"}, {"code_verifier": "short"},
    {"code_verifier": "a" * 129}, {"code_verifier": None},
])
def test_token_exchange_checks_every_field(owner, override):
    verifier, challenge = _pkce()
    code = _code(_allow(_browser(owner), challenge))
    assert _exchange(code, verifier, **override).status_code == 400
    assert not DeviceCredential.objects.exists()
    assert _exchange(code, verifier).status_code == 201  # a malformed request did not use the code


@pytest.mark.django_db
def test_token_exchange_is_throttled(owner, settings):
    for _ in range(10):
        assert _exchange("unknown-code-unknown-code", secrets.token_urlsafe(48)).status_code == 400
    assert _exchange("unknown-code-unknown-code", secrets.token_urlsafe(48)).status_code == 429


@pytest.mark.django_db
def test_disabled_person_cannot_exchange_or_use_a_credential(owner):
    person = get_user_model().objects.create_user("person", password=PASSWORD)
    token = _sign_in(person)["token"]
    verifier, challenge = _pkce()
    code = _code(_allow(_browser(person), challenge))
    admin = Client()
    admin.force_login(owner)
    assert admin.patch(f"/api/people/{person.pk}", {"is_active": False, "current_password": PASSWORD},
                       content_type="application/json").status_code == 200
    assert _phone(token).get("/api/tags").status_code == 401
    assert DeviceCredential.objects.get().revoked_reason == "account_off"
    assert _exchange(code, verifier).status_code == 400
    # Even without that revocation, an inactive account's phone is refused.
    DeviceCredential.objects.update(revoked_at=None)
    assert _phone(token).get("/api/tags").status_code == 401


@pytest.mark.django_db
def test_revoked_and_expired_credentials_are_refused(owner):
    first = _sign_in(owner, "Old phone")
    second = _sign_in(owner, "New phone")
    phone = _phone(second["token"])
    assert phone.delete(f"/api/account/devices/{first['id']}").status_code == 200
    unknown = phone.delete(f"/api/account/devices/{first['id']}")
    assert unknown.status_code == 404 and unknown.json()["error"] == "Device not found"
    refused = _phone(first["token"]).get("/api/tags")
    assert refused.status_code == 401 and refused.json()["error"] == "Invalid or expired app sign-in"
    assert [item["name"] for item in phone.get("/api/account/devices").json()["devices"]] == ["New phone"]
    DeviceCredential.objects.filter(pk=second["id"]).update(expires_at=timezone.now() - timedelta(seconds=1))
    assert phone.get("/api/tags").status_code == 401
    assert _phone("kaid_" + "x" * 43).get("/api/tags").status_code == 401


@pytest.mark.django_db
def test_another_persons_device_cannot_be_removed(owner):
    person = get_user_model().objects.create_user("person", password=PASSWORD)
    theirs = _sign_in(person)
    mine = _phone(_sign_in(owner)["token"])
    assert mine.delete(f"/api/account/devices/{theirs['id']}").status_code == 404
    assert _phone(theirs["token"]).get("/api/tags").status_code == 200


@pytest.mark.django_db
def test_sign_out_revokes_only_this_phone(owner):
    first = _sign_in(owner, "First")
    second = _sign_in(owner, "Second")
    assert _phone(first["token"]).delete("/api/app-auth/token").json() == {"revoked": True}
    assert _phone(first["token"]).get("/api/tags").status_code == 401
    assert _phone(second["token"]).get("/api/tags").status_code == 200
    browser = _browser(owner)
    assert browser.get("/api/account/devices").json()["devices"][0]["current"] is False
    assert Client().delete("/api/app-auth/token").status_code == 401


@pytest.mark.django_db
def test_password_change_signs_out_phones_except_the_one_that_changed_it(owner):
    first = _sign_in(owner, "First")
    second = _sign_in(owner, "Second")
    response = _phone(first["token"]).post("/api/account/password", {"current_password": PASSWORD, "new_password": "another-secure-password-9"},
                                           content_type="application/json")
    assert response.status_code == 200 and "sessionid" not in response.cookies
    assert _phone(first["token"]).get("/api/tags").status_code == 200
    assert _phone(second["token"]).get("/api/tags").status_code == 401
    # A change from the browser (or an admin reset) ends every phone, and unused codes too.
    owner.refresh_from_db()
    verifier, challenge = _pkce()
    code = _code(_allow(_browser(owner), challenge, password="another-secure-password-9"))
    owner.set_password("third-secure-password-7")
    owner.save()
    assert _phone(first["token"]).get("/api/tags").status_code == 401
    assert _exchange(code, verifier).status_code == 400
    assert set(DeviceCredential.objects.values_list("revoked_reason", flat=True)) == {"password_changed"}


@pytest.mark.django_db
def test_turning_on_two_step_sign_in_signs_out_other_phones(owner, monkeypatch):
    from archive import two_factor

    first = _sign_in(owner, "First")
    second = _sign_in(owner, "Second")
    monkeypatch.setattr(two_factor, "finish_setup", lambda user, code: ["code-1"])
    assert _phone(first["token"]).post("/api/account/security/enable", {"code": "123456"}, content_type="application/json").status_code == 200
    assert _phone(first["token"]).get("/api/tags").status_code == 200
    assert _phone(second["token"]).get("/api/tags").status_code == 401


@pytest.mark.django_db
def test_cookies_never_carry_a_device_credential(owner):
    token = _sign_in(owner)["token"]
    client = Client()
    for name in ("sessionid", "csrftoken", "Authorization", "token"):
        client.cookies[name] = token
    assert client.get("/api/tags").status_code == 401
    assert client.get("/api/session").json()["authenticated"] is False
    # Only "Token kaid_…" in the Authorization header works.
    assert Client(HTTP_AUTHORIZATION=f"Bearer {token}").get("/api/tags").status_code == 401


@pytest.mark.django_db
def test_device_credential_ignores_csrf_but_session_does_not(owner):
    token = _sign_in(owner)["token"]
    assert _phone(token).delete(f"/api/tags/{Tag.objects.create(owner=owner, name='x').pk}").status_code in (200, 204)
    browser = _browser(owner)
    assert browser.post("/api/tags", {"name": "no csrf"}, content_type="application/json").status_code == 403


@pytest.mark.django_db
def test_sliding_expiry_has_a_one_year_limit(owner):
    data = _sign_in(owner)
    item = DeviceCredential.objects.get()
    DeviceCredential.objects.update(created_at=timezone.now() - timedelta(days=360), last_used_at=timezone.now() - timedelta(days=1),
                                    expires_at=timezone.now() + timedelta(days=1))
    assert _phone(data["token"]).get("/api/tags").status_code == 200
    item.refresh_from_db()
    assert item.expires_at <= item.created_at + timedelta(days=app_auth.MAX_DAYS)
    assert item.expires_at > timezone.now() + timedelta(days=4)
    DeviceCredential.objects.update(created_at=timezone.now() - timedelta(days=100), last_used_at=timezone.now() - timedelta(days=1))
    assert _phone(data["token"]).get("/api/tags").status_code == 200
    item.refresh_from_db()
    assert item.expires_at > timezone.now() + timedelta(days=89)


@pytest.mark.django_db
def test_device_limit(owner):
    for index in range(app_auth.MAX_DEVICES):
        DeviceCredential.objects.create(user=owner, name=f"Phone {index}", token_hash=f"{index:064d}", prefix="kaid_x",
                                        expires_at=timezone.now() + timedelta(days=1))
    verifier, challenge = _pkce()
    response = _exchange(_code(_allow(_browser(owner), challenge)), verifier)
    assert response.status_code == 409 and "Remove a signed-in device" in response.json()["error"]


@pytest.mark.django_db
def test_italian_page_and_errors(owner):
    _, challenge = _pkce()
    browser = _browser(owner)
    page = browser.get("/api/app-auth/authorize?" + urlencode(_params(challenge)), HTTP_ACCEPT_LANGUAGE="it")
    assert "Consentire questo telefono?" in page.content.decode() and 'lang="it"' in page.content.decode()
    response = Client().post("/api/app-auth/token", {"grant_type": "x"}, content_type="application/json", HTTP_ACCEPT_LANGUAGE="it")
    assert response.json()["error"] == "Questa richiesta di accesso non è valida. Ricomincia dall'app."


@pytest.mark.django_db
def test_api_tokens_keep_working_beside_device_credentials(owner):
    _sign_in(owner)
    session = Client()
    session.force_login(owner)
    personal = session.post("/api/account/tokens", {"name": "Script", "password": PASSWORD}, content_type="application/json").json()["token"]
    assert _phone(personal).get("/api/tags").status_code == 200
    assert ApiToken.objects.count() == 1 and DeviceCredential.objects.count() == 1


# --- Independent review 2026-12-09 (Lows L2-L4 and missing revocation tests) ----------------------------------------

@pytest.mark.django_db
def test_consent_page_says_where_the_approval_goes_and_when_to_cancel(owner):
    _, challenge = _pkce()
    browser = _browser(owner)
    html = browser.get("/api/app-auth/authorize?" + urlencode(_params(challenge))).content.decode()
    assert "Kairos app on this phone, through the io.kairos.app link" in html
    assert ("Only approve if you just tapped “Sign in with the browser” in the Kairos app on your own phone; "
            "if you didn’t, choose Cancel.") in html
    italian = browser.get("/api/app-auth/authorize?" + urlencode(_params(challenge)), HTTP_ACCEPT_LANGUAGE="it").content.decode()
    assert "app Kairos su questo telefono, tramite il collegamento io.kairos.app" in italian
    assert "se non l&#x27;hai fatto, scegli Annulla" in italian or "se non l'hai fatto, scegli Annulla" in italian


@pytest.mark.django_db
def test_failed_exchanges_never_block_password_sign_in(owner):
    for _ in range(40):
        _exchange("unknown-code-unknown-code", secrets.token_urlsafe(48))
    assert _exchange("unknown-code-unknown-code", secrets.token_urlsafe(48)).status_code == 429
    signed_in = Client().post("/api/session", {"username": "owner", "password": PASSWORD}, content_type="application/json")
    assert signed_in.status_code == 200 and signed_in.json()["authenticated"] is True


@pytest.mark.django_db
def test_failed_password_sign_ins_never_block_the_exchange(owner):
    # The consent page's password check is a password attempt and shares the sign-in buckets; the exchange does not.
    verifier, challenge = _pkce()
    code = _code(_allow(_browser(owner), challenge))
    for index in range(35):
        Client().post("/api/session", {"username": f"nobody{index}", "password": "wrong"}, content_type="application/json")
    assert Client().post("/api/session", {"username": "owner", "password": PASSWORD}, content_type="application/json").status_code == 429
    assert _exchange(code, verifier).status_code == 201


@pytest.mark.django_db
def test_exchange_throttle_is_per_address(owner):
    other = {"REMOTE_ADDR": "198.51.100.7"}
    for _ in range(10):
        _exchange("unknown-code-unknown-code", secrets.token_urlsafe(48))
    assert _exchange("unknown-code-unknown-code", secrets.token_urlsafe(48)).status_code == 429
    response = Client(**other).post("/api/app-auth/token", {"grant_type": "x"}, content_type="application/json")
    assert response.status_code == 400


def _share_from(client, document, django_capture_on_commit_callbacks, scan):
    from archive.test_bundles import create_bundle

    link = client.post(f"/api/documents/{document.id}/shares", {"expires_in_days": 7}, content_type="application/json")
    assert link.status_code == 201, link.content
    bundle = create_bundle(client, [scan.id], django_capture_on_commit_callbacks)
    assert bundle.status_code == 201, bundle.content
    return link.json(), bundle.json()


@pytest.mark.django_db
@pytest.mark.parametrize("how", ["removed", "signed_out"])
def test_removing_or_signing_out_a_phone_ends_the_links_it_created(owner, tmp_path, django_capture_on_commit_callbacks, how):
    from django.test import override_settings

    from archive.models import ShareBundle, ShareLink
    from archive.test_bundles import png, upload
    from archive.test_share_links import make_document

    media = tmp_path / "media"
    lost = _sign_in(owner, "Lost phone")
    kept = _sign_in(owner, "Other phone")
    with override_settings(MEDIA_ROOT=media, PUBLIC_ORIGIN="https://archive.example"):
        document, _, _ = make_document(owner, media, "lease.pdf")
        scan = upload(owner, media, "scan.png", png("red"))
        lost_link, lost_bundle = _share_from(_phone(lost["token"]), document, django_capture_on_commit_callbacks, scan)
        kept_link, kept_bundle = _share_from(_phone(kept["token"]), document, django_capture_on_commit_callbacks, scan)
        browser = Client()
        browser.force_login(owner)
        web_link, web_bundle = _share_from(browser, document, django_capture_on_commit_callbacks, scan)
        assert str(ShareLink.objects.get(pk=lost_link["id"]).device_id) == lost["id"]
        assert ShareLink.objects.get(pk=web_link["id"]).device_id is None
        lost_zip = ShareBundle.objects.get(pk=lost_bundle["id"]).zip_path
        assert lost_zip and (media / lost_zip).exists()

        with django_capture_on_commit_callbacks(execute=True):
            if how == "removed":
                assert browser.delete(f"/api/account/devices/{lost['id']}").status_code == 200
            else:
                assert _phone(lost["token"]).delete("/api/app-auth/token").status_code == 200
        reason = "device_removed" if how == "removed" else "device_signed_out"
        assert ShareLink.objects.get(pk=lost_link["id"]).revoked_reason == reason
        ended_bundle = ShareBundle.objects.get(pk=lost_bundle["id"])
        assert ended_bundle.revoked_reason == reason and ended_bundle.zip_path == "" and not (media / lost_zip).exists()
        anonymous = Client()
        assert anonymous.get(lost_link["url"].replace("https://archive.example", "")).status_code == 404
        assert anonymous.get(lost_bundle["url"].replace("https://archive.example", "")).status_code == 404
        # Links from the other phone and from the browser keep working.
        for item in (kept_link, web_link):
            assert ShareLink.objects.get(pk=item["id"]).revoked_at is None
            assert anonymous.get(item["url"].replace("https://archive.example", "")).status_code == 200
        for item in (kept_bundle, web_bundle):
            assert ShareBundle.objects.get(pk=item["id"]).revoked_at is None
    assert _phone(kept["token"]).get("/api/tags").status_code == 200


@pytest.mark.django_db
def test_admin_password_reset_signs_out_that_persons_phones(owner):
    person = get_user_model().objects.create_user("person", password=PASSWORD)
    theirs = _sign_in(person)["token"]
    mine = _sign_in(owner)["token"]
    admin = Client()
    admin.force_login(owner)
    response = admin.patch(f"/api/people/{person.pk}", {"password": "another-secure-password-9", "current_password": PASSWORD},
                           content_type="application/json")
    assert response.status_code == 200, response.content
    refused = _phone(theirs).get("/api/tags")
    assert refused.status_code == 401 and refused.json()["error"] == "Invalid or expired app sign-in"
    assert DeviceCredential.objects.get(user=person).revoked_reason == "password_changed"
    assert _phone(mine).get("/api/tags").status_code == 200


@pytest.mark.django_db
def test_turning_an_account_off_signs_out_its_phones_and_ends_their_links(owner, tmp_path):
    from django.test import override_settings

    from archive.models import ShareLink
    from archive.test_share_links import make_document

    person = get_user_model().objects.create_user("person", password=PASSWORD)
    first, second = _sign_in(person, "First")["token"], _sign_in(person, "Second")["token"]
    media = tmp_path / "media"
    with override_settings(MEDIA_ROOT=media):
        document, _, _ = make_document(person, media, "lease.pdf")
        assert _phone(first).post(f"/api/documents/{document.id}/shares", {"expires_in_days": 3},
                                  content_type="application/json").status_code == 201
    admin = Client()
    admin.force_login(owner)
    assert admin.patch(f"/api/people/{person.pk}", {"is_active": False, "current_password": PASSWORD},
                       content_type="application/json").status_code == 200
    for token in (first, second):
        assert _phone(token).get("/api/tags").status_code == 401
    assert set(DeviceCredential.objects.filter(user=person).values_list("revoked_reason", flat=True)) == {"account_off"}
    assert ShareLink.objects.get().revoked_reason == "account_off"


def _code_for(response, redirect_uri, state="state-value-123456"):
    assert response.status_code == 303, response.content[:300]
    target = urlparse(response["Location"])
    assert f"{target.scheme}:{target.path}" == redirect_uri
    return parse_qs(target.query)["code"][0]


_APPS = {"kairos": (app_auth.CLIENT_ID, app_auth.REDIRECT_URI),
         "legacy": (app_auth.LEGACY_CLIENT_ID, app_auth.LEGACY_REDIRECT_URI)}  # legacy name: the app from before the rename


@pytest.mark.django_db
@pytest.mark.parametrize("approved, exchanged", [("legacy", "kairos"), ("kairos", "legacy")])
def test_code_is_bound_to_the_app_it_was_approved_for(owner, approved, exchanged):
    client_id, redirect_uri = _APPS[approved]
    other_id, other_redirect = _APPS[exchanged]
    verifier, challenge = _pkce()
    code = _code_for(_allow(_browser(owner), challenge, client_id=client_id, redirect_uri=redirect_uri), redirect_uri)
    assert AppAuthorizationCode.objects.get().client_id == client_id
    response = _exchange(code, verifier, client_id=other_id, redirect_uri=other_redirect)
    assert response.status_code == 400
    # The code is used up, so the right app cannot follow with it either.
    assert _exchange(code, verifier, client_id=client_id, redirect_uri=redirect_uri).status_code == 400
    assert DeviceCredential.objects.count() == 0


@pytest.mark.django_db
@pytest.mark.parametrize("app", ["kairos", "legacy"])
def test_each_app_exchanges_its_own_code(owner, app):
    client_id, redirect_uri = _APPS[app]
    verifier, challenge = _pkce()
    code = _code_for(_allow(_browser(owner), challenge, client_id=client_id, redirect_uri=redirect_uri), redirect_uri)
    assert _exchange(code, verifier, client_id=client_id, redirect_uri=redirect_uri).status_code == 201


@pytest.mark.django_db
def test_code_from_before_the_app_was_stored_is_refused(owner):
    verifier, challenge = _pkce()
    code = _code(_allow(_browser(owner), challenge))
    AppAuthorizationCode.objects.update(client_id="")
    assert _exchange(code, verifier).status_code == 400
    assert DeviceCredential.objects.count() == 0
