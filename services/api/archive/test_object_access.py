import pytest
from django.contrib.auth import get_user_model
from django.contrib.auth.models import Group
from django.test import Client
from django.utils import timezone

from archive.models import Correspondent, Document, DocumentAccess, DocumentTag, DocumentType, ObjectAccess, SavedView, Tag

User = get_user_model()


def client_for(user):
    client = Client()
    client.force_login(user)
    return client


def doc(owner, title="Lease", **values):
    return Document.objects.create(owner=owner, title=title, original_name=f"{title}.pdf", original_path=f"originals/aa/{title}.pdf",
                                   original_mime="application/pdf", original_sha256="0" * 64, original_size=10,
                                   status=Document.Status.READY, processed_at=timezone.now(), **values)


@pytest.fixture
def people(db):
    owner = User.objects.create_user("owner", password="secure-password-1")
    editor = User.objects.create_user("editor", password="secure-password-2")
    viewer = User.objects.create_user("viewer", password="secure-password-3")
    return owner, editor, viewer


def share(client, kind, item, **body):
    return client.post(f"/api/object-access/{kind}/{item.pk}", body, content_type="application/json")


@pytest.mark.django_db
def test_owner_shares_objects_and_recipients_see_them(people):
    owner, editor, viewer = people
    house = Tag.objects.create(owner=owner, name="House", color="#112233")
    landlord = Correspondent.objects.create(owner=owner, name="Landlord")
    view = SavedView.objects.create(owner=owner, name="House papers", tag=house)
    family = Group.objects.create(name="Family")
    viewer.groups.add(family)
    owner_client = client_for(owner)
    assert share(owner_client, "tag", house, user_id=editor.pk, level="edit").status_code == 201
    assert share(owner_client, "tag", house, group_id=family.pk).status_code == 201
    assert share(owner_client, "correspondent", landlord, user_id=editor.pk).status_code == 201
    assert share(owner_client, "saved_view", view, group_id=family.pk).status_code == 201
    assert share(owner_client, "tag", house, user_id=owner.pk).status_code == 400
    assert share(owner_client, "tag", house, user_id=editor.pk, group_id=family.pk).status_code == 400
    assert share(owner_client, "folder", house, user_id=editor.pk).status_code == 404
    assert share(client_for(editor), "tag", house, user_id=viewer.pk).status_code == 404  # only the owner shares
    grants = owner_client.get(f"/api/object-access/tag/{house.pk}").json()["grants"]
    assert [(grant["target"]["name"], grant["level"]) for grant in grants] == [("editor", "edit"), ("Family", "view")]

    editor_view = client_for(editor).get("/api/shared-filing").json()
    assert [(item["name"], item["level"], item["owner"]["name"]) for item in editor_view["tags"]] == [("House", "edit", "owner")]
    assert [item["name"] for item in editor_view["correspondents"]] == ["Landlord"] and editor_view["saved_views"] == []
    viewer_view = client_for(viewer).get("/api/shared-filing").json()
    assert [item["level"] for item in viewer_view["tags"]] == ["view"]
    assert viewer_view["saved_views"][0]["tag_id"] == str(house.pk)
    assert client_for(owner).get("/api/shared-filing").json()["tags"] == []  # your own objects are not "shared with you"


@pytest.mark.django_db
def test_edit_recipients_file_shared_documents_with_shared_objects_only(people):
    owner, editor, _ = people
    house, private = Tag.objects.create(owner=owner, name="House"), Tag.objects.create(owner=owner, name="Private")
    landlord = Correspondent.objects.create(owner=owner, name="Landlord")
    lease = DocumentType.objects.create(owner=owner, name="Lease")
    secret_type = DocumentType.objects.create(owner=owner, name="Secret")
    document = doc(owner)
    DocumentTag.objects.create(document=document, tag=private)
    DocumentAccess.objects.create(document=document, user=editor, level=DocumentAccess.Level.EDIT)
    owner_client = client_for(owner)
    for kind, item in (("tag", house), ("correspondent", landlord), ("document_type", lease)):
        share(owner_client, kind, item, user_id=editor.pk)
    editor_client = client_for(editor)
    url = f"/api/documents/{document.pk}"

    def patch(body):
        return editor_client.patch(url, body, content_type="application/json")

    filed = patch({"correspondent_id": str(landlord.pk), "document_type_id": str(lease.pk), "add_tag_id": str(house.pk)})
    assert filed.status_code == 200
    assert filed.json()["correspondent"]["name"] == "Landlord" and sorted(tag["name"] for tag in filed.json()["tags"]) == ["House", "Private"]
    assert patch({"document_type_id": str(secret_type.pk)}).status_code == 403
    assert patch({"add_tag_id": str(private.pk)}).status_code == 403
    assert patch({"storage_path_id": None}).status_code == 403  # archive details stay with the owner
    cleared = patch({"tags": []})
    assert [tag["name"] for tag in cleared.json()["tags"]] == ["Private"]  # only the shared tag was removed

    # A view-only document grant cannot file, even with shared objects.
    DocumentAccess.objects.filter(document=document, user=editor).update(level=DocumentAccess.Level.VIEW)
    assert patch({"add_tag_id": str(house.pk)}).status_code == 403


@pytest.mark.django_db
def test_recipients_with_edit_access_can_rename_but_not_delete(people):
    owner, editor, viewer = people
    house = Tag.objects.create(owner=owner, name="House")
    Tag.objects.create(owner=owner, name="Car")
    view = SavedView.objects.create(owner=owner, name="Bills")
    owner_client = client_for(owner)
    share(owner_client, "tag", house, user_id=editor.pk, level="edit")
    share(owner_client, "tag", house, user_id=viewer.pk)
    share(owner_client, "saved_view", view, user_id=editor.pk, level="edit")
    editor_client = client_for(editor)
    renamed = editor_client.patch(f"/api/shared-filing/tag/{house.pk}", {"name": "Home", "color": "#aabbcc"}, content_type="application/json")
    assert renamed.status_code == 200 and renamed.json()["name"] == "Home"
    assert editor_client.patch(f"/api/shared-filing/tag/{house.pk}", {"name": "car"}, content_type="application/json").status_code == 400
    assert editor_client.patch(f"/api/shared-filing/tag/{house.pk}", {"parent_id": None}, content_type="application/json").status_code == 403
    assert client_for(viewer).patch(f"/api/shared-filing/tag/{house.pk}", {"name": "X"}, content_type="application/json").status_code == 403
    assert editor_client.delete(f"/api/tags/{house.pk}").status_code == 404  # deleting stays with the owner
    edited = editor_client.patch(f"/api/shared-filing/saved_view/{view.pk}", {"query": "enel", "date_from": "2026-01-01"},
                                 content_type="application/json").json()
    assert edited["query"] == "enel" and edited["date_from"] == "2026-01-01"


@pytest.mark.django_db
def test_shared_list_filters_by_shared_objects_and_grants_end_with_the_object(people):
    owner, editor, viewer = people
    house, car = Tag.objects.create(owner=owner, name="House"), Tag.objects.create(owner=owner, name="Car")
    first, second = doc(owner, "Lease"), doc(owner, "Insurance")
    DocumentTag.objects.create(document=first, tag=house)
    DocumentTag.objects.create(document=second, tag=car)
    for item in (first, second):
        DocumentAccess.objects.create(document=item, user=viewer)
    owner_client = client_for(owner)
    share(owner_client, "tag", house, user_id=viewer.pk)
    viewer_client = client_for(viewer)
    filtered = viewer_client.get("/api/documents", {"view": "shared", "tag_id": str(house.pk)}).json()["documents"]
    assert [item["title"] for item in filtered] == ["Lease"]
    assert viewer_client.get("/api/documents", {"view": "shared", "tag_id": str(car.pk)}).status_code == 400  # not shared
    owner_client.delete(f"/api/tags/{house.pk}")
    assert not ObjectAccess.objects.exists()
    assert client_for(editor).get("/api/shared-filing").json()["tags"] == []

@pytest.mark.django_db
def test_shared_editor_cannot_clear_private_sender_or_type(people):
    owner, editor, _ = people
    private_sender = Correspondent.objects.create(owner=owner, name="Private sender")
    private_type = DocumentType.objects.create(owner=owner, name="Private type")
    shared_sender = Correspondent.objects.create(owner=owner, name="Shared sender")
    shared_type = DocumentType.objects.create(owner=owner, name="Shared type")
    document = doc(owner, correspondent=private_sender, document_type=private_type)
    DocumentAccess.objects.create(document=document, user=editor, level=DocumentAccess.Level.EDIT)
    owner_client = client_for(owner)
    share(owner_client, "correspondent", shared_sender, user_id=editor.pk)
    share(owner_client, "document_type", shared_type, user_id=editor.pk)
    editor_client = client_for(editor)
    url = f"/api/documents/{document.pk}"

    assert editor_client.patch(url, {"correspondent_id": None}, content_type="application/json").status_code == 403
    assert editor_client.patch(url, {"document_type_id": None}, content_type="application/json").status_code == 403
    assert editor_client.patch(url, {"correspondent_id": str(shared_sender.pk)}, content_type="application/json").status_code == 403
    assert editor_client.patch(url, {"document_type_id": str(shared_type.pk)}, content_type="application/json").status_code == 403
    document.refresh_from_db()
    assert document.correspondent_id == private_sender.pk
    assert document.document_type_id == private_type.pk


@pytest.mark.django_db
def test_shared_search_applies_field_rules_to_all_boolean_terms(people):
    owner, _, viewer = people
    DocumentAccess.objects.create(document=doc(owner, "Lease"), user=viewer)
    client = client_for(viewer)
    for term in ("asn:23", "sticker:box", "is:tagged", "field:Cost=10"):
        for query in (term, "-" + term, "Lease OR " + term, "Lease OR -" + term):
            response = client.get("/api/documents", {"view": "shared", "q": query})
            assert response.status_code == 400, query
    for query in ("title:Lease OR title:Car", "2026-01-02 OR title:Lease", "-title:Car"):
        response = client.get("/api/documents", {"view": "shared", "q": query})
        assert [item["title"] for item in response.json()["documents"]] == ["Lease"]


@pytest.mark.django_db
def test_shared_results_and_details_keep_paper_and_custom_values_private(people):
    from archive.models import CustomField, CustomFieldValue, PhysicalCopy

    owner, editor, viewer = people
    item = doc(owner, "Lease", asn=42)
    PhysicalCopy.objects.create(document=item, sticker_code="R-LEASE123")
    field = CustomField.objects.create(owner=owner, name="Reference", kind="text")
    CustomFieldValue.objects.create(document=item, field=field, value="Lease-private")
    for user, level in ((viewer, "view"), (editor, "edit")):
        DocumentAccess.objects.create(document=item, user=user, level=level)
        client = client_for(user)
        listing = client.get("/api/documents", {"view": "shared", "q": "Lease"}).json()["documents"]
        assert len(listing) == 1
        detail = client.get(f"/api/documents/{item.pk}").json()
        for result in (listing[0], detail):
            assert result["access"] == level
            assert result["physical_copies"] == [] and result["asn"] is None
            assert result["snippet"] == "" and result["snippet_source"] is None
            assert "Lease-private" not in str(result) and "R-LEASE123" not in str(result)
    own = client_for(owner).get("/api/documents", {"q": "Lease"}).json()["documents"][0]
    assert own["physical_copies"] and own["asn"] == 42 and own["snippet_source"] == "field"
