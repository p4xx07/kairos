"""Real MCP HTTP client -> MCP service -> API storage, without a browser or personal API token."""
import asyncio
import base64
import hashlib
import socket
import threading
import time
from unittest.mock import patch
from uuid import uuid4

import httpx2
import pytest
import uvicorn
from django.contrib.auth import get_user_model
from django.utils import timezone
from mcp import Client
from mcp.client.streamable_http import streamable_http_client

from archive.agent_operations import CHUNK_BYTES
from archive.mcp_server import app
from archive.models import AgentAudit, AgentGrant, Document


@pytest.mark.django_db(transaction=True)
def test_real_mcp_http_upload_details_edit_and_revocation(settings, tmp_path, live_server):
    settings.MEDIA_ROOT = tmp_path
    settings.KAIROS_INTERNAL_API_ORIGIN = live_server.url
    owner = get_user_model().objects.create_user("transport-owner", password="test-only-password-17")
    token = "kaia_transport-test-credential"
    grant = AgentGrant.objects.create(owner=owner, name="Transport importer",
        token_hash=hashlib.sha256(token.encode()).hexdigest(),
        scopes=["documents:upload", "documents:search", "documents:details", "documents:edit", "documents:tasks"],
        expires_at=timezone.now() + timezone.timedelta(days=1))
    listener = socket.socket()
    listener.bind(("127.0.0.1", 0))
    url = f"http://127.0.0.1:{listener.getsockname()[1]}/mcp"
    server = uvicorn.Server(uvicorn.Config(app, log_level="warning", lifespan="on"))
    thread = threading.Thread(target=lambda: server.run(sockets=[listener]), daemon=True)
    thread.start()
    try:
        deadline = time.monotonic() + 10
        while not server.started and thread.is_alive() and time.monotonic() < deadline:
            time.sleep(0.01)
        assert server.started
        data = b"%PDF-1.4\n%" + b"x" * (CHUNK_BYTES + 100)
        digest, upload_id = hashlib.sha256(data).hexdigest(), str(uuid4())

        async def scenario():
            async with httpx2.AsyncClient(headers={"Authorization": f"Bearer {token}"}, trust_env=False) as http:
                async with Client(streamable_http_client(url, http_client=http)) as client:
                    names = {item.name for item in (await client.list_tools()).tools}
                    assert {"upload_document", "get_document", "update_document_details", "set_document_follow_up"} <= names
                    assert "get_document_text" not in names
                    for offset in range(0, len(data), CHUNK_BYTES):
                        arguments = {"upload_id": upload_id, "filename": "transport.pdf", "size": len(data),
                            "sha256": digest, "offset": offset,
                            "content_base64": base64.b64encode(data[offset:offset + CHUNK_BYTES]).decode()}
                        result = await client.call_tool("upload_document", arguments)
                        assert not result.is_error, result
                    identifier = result.structured_content["document_id"]
                    replay = await client.call_tool("upload_document", arguments)
                    assert replay.structured_content["document_id"] == identifier and replay.structured_content["replayed"]
                    details = await client.call_tool("get_document", {"document_id": identifier})
                    assert not details.is_error and details.structured_content["original_sha256"] == digest
                    updated = await client.call_tool("update_document_details", {"document_id": identifier,
                        "changes": {"title": "MCP transport fixture"}, "expected": {"title": "transport"}})
                    assert not updated.is_error
                    task = await client.call_tool("set_document_follow_up", {"document_id": identifier,
                        "changes": {"action_status": "open"}, "expected": {"action_status": "none"}})
                    assert not task.is_error
                    denied = await client.call_tool("get_document_text", {"document_id": identifier})
                    assert denied.is_error
                    return identifier
        with patch("archive.agent_upload._queue"):
            identifier = asyncio.run(scenario())
        doc = Document.objects.get(pk=identifier)
        assert (tmp_path / doc.original_path).read_bytes() == data
        assert doc.title == "MCP transport fixture" and doc.action_status == "open"
        assert AgentAudit.objects.filter(grant=grant, action="upload_document", outcome="ok").count() == 3
        assert AgentAudit.objects.filter(grant=grant, outcome="denied").exists()
        grant.revoked_at = timezone.now()
        grant.save()
        async def revoked():
            async with httpx2.AsyncClient(trust_env=False) as http:
                response = await http.post(url, headers={"Authorization": f"Bearer {token}"}, json={})
                assert response.status_code == 401
        asyncio.run(revoked())
    finally:
        server.should_exit = True
        thread.join(timeout=10)
        listener.close()
        assert not thread.is_alive()
