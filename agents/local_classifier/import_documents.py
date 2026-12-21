"""Import explicitly selected files through MCP only; never put binary chunks in a model's context."""

import argparse
import asyncio
import base64
import hashlib
import json
import os
import sys
from pathlib import Path
from uuid import uuid4

import httpx2
from mcp import Client
from mcp.client.streamable_http import streamable_http_client

CHUNK_BYTES = 512 * 1024


def save_manifest(path, manifest):
    temporary = path.with_suffix(path.suffix + ".tmp")
    with temporary.open("w", opener=lambda name, flags: os.open(name, flags, 0o600)) as stream:
        json.dump(manifest, stream, indent=2)
        stream.write("\n")
        stream.flush()
        os.fsync(stream.fileno())
    temporary.replace(path)


async def import_file(client, source, manifest, save):
    source = source.resolve(strict=True)
    if not source.is_file():
        raise ValueError(f"Not a regular file: {source}")
    digest = hashlib.sha256()
    with source.open("rb") as stream:
        while data := stream.read(CHUNK_BYTES):
            digest.update(data)
    size = source.stat().st_size
    if not size:
        raise ValueError(f"File is empty: {source}")
    checksum = digest.hexdigest()
    key = str(source)
    entry = manifest["files"].get(key)
    if entry is None or entry["sha256"] != checksum:
        entry = {"sha256": checksum, "size": size, "upload_id": str(uuid4()), "next_offset": 0}
        manifest["files"][key] = entry
        save()
    if entry.get("document_id"):
        return entry
    with source.open("rb") as stream:
        while True:
            offset = entry["next_offset"]
            stream.seek(offset)
            data = stream.read(CHUNK_BYTES)
            if not data:
                raise ValueError(f"File changed during import: {source}")
            arguments = {"upload_id": entry["upload_id"], "filename": source.name, "size": size, "sha256": checksum,
                         "offset": offset, "content_base64": base64.b64encode(data).decode("ascii")}
            # Transport loss may mean the server saved the chunk. Always retry the exact same arguments.
            for attempt in range(3):
                try:
                    response = await client.call_tool("upload_document", arguments)
                    break
                except (httpx2.HTTPError, TimeoutError):
                    if attempt == 2:
                        raise
                    await asyncio.sleep(attempt + 1)
            payload = response.structured_content
            if not isinstance(payload, dict):
                raise ValueError("Kairos returned no structured upload result")
            if response.is_error or "error" in payload:
                error = payload.get("error", "Kairos refused the upload")
                if offset and error == "Upload not found or expired; restart at offset 0":
                    entry["next_offset"] = 0
                    save()
                    continue
                entry["error"] = error
                save()
                raise ValueError(str(error))
            next_offset = payload.get("next_offset")
            if isinstance(next_offset, bool) or not isinstance(next_offset, int) or not offset < next_offset <= size:
                raise ValueError("Kairos returned an invalid upload offset")
            entry["next_offset"] = next_offset
            entry.pop("error", None)
            if payload.get("document_id"):
                if payload.get("original_sha256") != checksum or next_offset != size:
                    raise ValueError("Kairos did not confirm the original checksum and size")
                entry.update(document_id=payload["document_id"], status=payload["status"])
                save()
                return entry
            save()


async def run(args):
    from urllib.parse import urlparse
    parsed = urlparse(args.mcp_url)
    if (parsed.scheme != "https" and not (parsed.scheme == "http" and parsed.hostname in {"localhost", "127.0.0.1", "::1"})) or parsed.path != "/mcp" or parsed.username or parsed.password:
        raise ValueError("Use an HTTPS MCP URL ending in /mcp (HTTP is allowed only on localhost)")
    token_path = args.token_file.expanduser()
    if token_path.stat().st_mode & 0o077:
        raise ValueError("The agent token file must have permissions 600")
    token = token_path.read_text().strip()
    if not token.startswith(("kaia_", "rpa_")) or len(token) > 100:  # rpa_: legacy agent token prefix
        raise ValueError("Use an agent token, not a personal API token")
    identity = {"mcp_url": args.mcp_url, "agent_fingerprint": hashlib.sha256(token.encode()).hexdigest()}
    manifest = json.loads(args.manifest.read_text()) if args.manifest.exists() else {**identity, "files": {}}
    if any(manifest.get(key) != value for key, value in identity.items()):
        raise ValueError("This manifest belongs to another server or agent; choose a different manifest path")
    async with httpx2.AsyncClient(headers={"Authorization": f"Bearer {token}"}, trust_env=False,
                                 follow_redirects=False, timeout=httpx2.Timeout(30.0, read=90.0)) as http:
        async with Client(streamable_http_client(args.mcp_url, http_client=http)) as client:
            tools = {item.name for item in (await client.list_tools()).tools}
            if "upload_document" not in tools:
                raise ValueError("This Kairos agent does not offer upload_document. Grant Add documents on an updated server.")
            failures = 0
            for source in args.files:
                try:
                    entry = await import_file(client, source, manifest, lambda: save_manifest(args.manifest, manifest))
                    print(f"{source}: {entry['document_id']} ({entry.get('status', 'saved')})")
                except (OSError, ValueError) as exc:
                    failures += 1
                    print(f"{source}: {exc}", file=sys.stderr)
            if failures:
                raise ValueError(f"{failures} files were not imported; see the manifest and errors above")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mcp-url", default=os.environ.get("KAIROS_MCP_URL", ""))
    parser.add_argument("--token-file", type=Path, default=Path(os.environ.get("KAIROS_TOKEN_FILE", "~/.local/share/kairos-classifier/token")))
    parser.add_argument("--manifest", type=Path, required=True, help="Local private retry manifest; keep it out of Git")
    parser.add_argument("files", nargs="+", type=Path, help="Explicit files to import; directories are not traversed")
    try:
        asyncio.run(run(parser.parse_args()))
    except (OSError, ValueError, RuntimeError) as exc:
        print(f"Import stopped: {exc}", file=sys.stderr)
        raise SystemExit(1)


if __name__ == "__main__":
    main()
