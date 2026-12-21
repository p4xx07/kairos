# Agent access

Kairos serves MCP at the same origin as the PWA, under `/mcp`. The owner signs in to Kairos, opens **Agents**, and creates a named grant. The token is displayed once. Paste it into the MCP client as a bearer token; never give the client the owner's password. Create a different grant for each client or device. The first implementation uses manual tokens, so clients that require an automatic OAuth sign-in flow are not yet supported.

Permissions are checked on every call:

| Permission | Tools | Data exposed |
| --- | --- | --- |
| Find document titles and tags | `search_documents` | Titles, dates, status, tags, senders, and document types. Search matches titles only unless OCR-text permission is also granted. |
| Read OCR text | `get_document_text`, `semantic_search` | Text of a selected document in 20,000-character pages. Also enables full-text search in `search_documents` when that tool is granted. `semantic_search` (only while the optional semantic search is on) returns the passages most related in meaning to a question, best passage per document, within the grant's document filter. |
| Add or remove tags | `list_tags`, `change_document_tags` | Tag names and explicit changes to selected documents. Other tags stay in place. Tags can be given by ID or by exact name (any case, the owner's tags only); a name that matches several tags is refused. |
| Set sender and document type | `list_filing_options`, `set_document_filing` | Existing sender/type names and one-field changes to selected documents. Human and input-rule choices cannot be replaced. |

Optionally restrict the grant to documents carrying one exact tag. Nested child tags do not broaden an agent grant when someone moves a tag in the hierarchy. The restriction is checked on every document call. Taxonomy names returned by `list_tags` and `list_filing_options` remain account-wide when those permissions are granted, even for a tag-restricted agent. Sender/type choices made by an agent are marked as such in the document and survive phrase-rule reclassification; a human can correct them. Grants expire after 1–365 days and can be revoked immediately in Kairos. The activity list records agent name, action, document ID, outcome, and time; it does not store document text. A revoked token cannot be recovered or reused. When Kairos ended a grant rather than its owner, the agents list says why in `revoked_reason`: `password_changed` (the owner's password was changed or reset, D11) or `account_off` (the account was turned off, D9); it is `null` for a grant revoked by hand or still active. Revoked and expired agents are listed under a closed **Revoked or expired (N)** group; **Remove** deletes such an agent together with its activity-log entries (the privacy-friendlier choice: nothing about what it read is kept). Because the log is the audit trail, **Remove** asks for the owner's password, like creating an agent (docs/DECISIONS.md D10): `DELETE /api/agents/<id>?forget=1` with the JSON body `{"password": "..."}`. A missing or malformed body answers 400 `Invalid JSON`; a wrong password answers 400 `Your password is not correct`; too many wrong attempts answer 429 `Too many attempts. Wait a few minutes and try again.` (failed attempts count towards the sign-in limit); an agent that is still active answers 409 `Revoke this agent before removing it`. Revoking (`DELETE /api/agents/<id>` without `forget`) needs no password. Changes it made remain in each document's own history.

The MCP transport uses the [official Python SDK's Streamable HTTP and bearer authentication](https://github.com/modelcontextprotocol/python-sdk/blob/v2.3.0/docs/run/authorization.md). Kairos stores a SHA-256 hash of each high-entropy token. The MCP container has read-only access to the media volume and only the web service is published by Compose. Use HTTPS through the NAS reverse proxy or Tailscale to reach it from a Mac or Pi. The local test origin can use HTTP; production settings require HTTPS.

Kairos itself sends no document content to an AI provider. A client that calls `get_document_text` receives that content and may forward it to its model provider. A locally hosted model avoids that provider transfer, but a work-managed computer may still be monitored by its administrator. Give cloud clients only the permissions and document filter you intend.

## Test with a client

The MCP URL is shown on the token card. A compatible client must send `Authorization: Bearer <token>` to that URL. The [SDK client transport guide](https://github.com/modelcontextprotocol/python-sdk/blob/v2.3.0/docs/client/transports.md) shows how to provide the header through `httpx2.AsyncClient`. After connecting, `tools/list` contains only tools covered by that grant; a call to another tool returns a permission error. Revoking the grant makes the next request return HTTP 401.

## Who can connect agents, and tags that guard other agents

Every signed-in person can create agents for their own archive under **Agents**; an agent only ever sees its creator's documents, and only that person sees its grants and activity. Creating an agent asks for your password, and changing your password revokes every agent (and every personal API token, public share link, and bundle; docs/DECISIONS.md D11), so a stolen session cannot leave a long-lived agent behind. An admin resetting your password, or turning your account off, does the same; turning the account on again does not bring old agents, tokens, or sessions back. Turning semantic search on or off stays with the archive owner.

A tag used as an agent's document filter decides what that agent may read. To keep one agent from widening or narrowing another agent's view, an agent can never add or remove a tag that is the filter of another active agent; only a person can. Its own filter tag and ordinary tags are unaffected. Requests an agent was refused still name the document in the owner's activity log.

## Workflows started by an agent's change

An agent's tag, sender, or type change can make one of your workflows match. Such a run still does what stays inside your archive (tags, sender, type, fields, title, a note, a follow-up), but it never discloses the document: **sharing with people or groups, the webhook, and the email are held back** (docs/DECISIONS.md D12). Otherwise an agent that may only add tags could cause a private document to be shared or sent out.

Exactly when something is held back:

- **The run the agent's own change starts** ("when updated" workflows): always.
- **Any later run, whoever or whatever starts it** — the daily pass of a scheduled workflow, your next edit of the document, a bulk change — **while the workflow's tag, sender, or type condition is met by a value an agent set.** Kairos remembers who set each tag, sender, and type. Saving the document with its tag list unchanged, or editing its title, does not make the agent's tag yours.
- What such a run files itself (tags it adds, a sender or type it sets) is marked as coming from an agent too, so a second workflow that matches on it is held back in the same way.

What releases it:

- **You set the value yourself:** add that tag to the document (the one-tap add, the bulk "add tag" action, or remove it and add it again), or choose the sender or type yourself. Your change starts "when updated" workflows as usual, now with nothing held back; a scheduled workflow completes on its next daily pass.
- **Run now** on the workflow for that document: your explicit choice, nothing is held back.

A held-back run does not use up the workflow's one-time webhook and email: they are sent once, with the first run that is allowed to send them. The note a workflow adds is still added only once. The workflow's run history says what was held back ("skipped sharing (an agent made the change; …)", "skipped webhook …", "skipped email …") and the API marks the run `held_back`; a run in which nothing else happened is listed as *skipped*. Nothing is sent later by itself. Workflows whose conditions do not involve an agent-set tag, sender, or type run for your own changes exactly as before.

## Import and daily document work (2026-12-21)

New permissions are opt-in. Existing tokens keep exactly their old scopes; create a new named grant with the permissions you need. Both web and native Android show the same choices.

| Permission | Scope | Tools |
| --- | --- | --- |
| Add documents | `documents:upload` | `upload_document` |
| Read document details, notes and custom fields | `documents:details` | `get_document` |
| Edit titles, dates, notes and custom fields | `documents:edit` | `update_document_details`, `add_document_note`, `list_custom_fields` |
| Manage follow-ups and deadlines | `documents:tasks` | `set_document_follow_up` |
| Create filing options | `filing:create` | `create_filing_option` (tags, senders, document types, typed custom fields) |
| Retry failed processing | `documents:process` | `retry_document_processing` |

For an import assistant, choose Add documents, Find document titles and tags, Read document details, and Read OCR text. Grant edits, filing, creation, follow-ups and processing retries separately if you want the agent to do those. Write permissions do not implicitly reveal OCR text, other notes, or custom values. `get_document` returns processing problems, original checksum/size, filing, follow-ups, custom values and 50 notes per page; it never returns original bytes or OCR text. `get_document_text` remains the separately granted OCR tool. Filing/custom-field definition names remain account-wide, as with the existing filing tools.

`update_document_details` and `set_document_follow_up` require `changes` and an `expected` map with exactly the same fields, populated from the last read. A concurrent change is refused instead of overwritten. Date values are ISO dates or null. Custom fields are addressed by UUID and checked against the owner's field types. `add_document_note` requires a stable client-generated `note_id`; an identical retry reuses that note. Creation reuses an existing exact name without modifying it. A follow-up marked done does **not** mark a payment notice paid. Retry processing accepts failed/stalled documents, preserving the original; it does not rebuild ready PDFs.

### Upload protocol and a local importer

The MCP client sends original bytes, not a local filesystem path or URL. `upload_document` accepts:

- One stable client-generated `upload_id` UUID, a filename without directory components, total byte `size`, and lowercase whole-file `sha256` on every call.
- `offset` (0 for the first chunk) and `content_base64` containing at most **512 KiB decoded bytes**. Continue at the returned `next_offset`. The final chunk verifies the checksum, stores the original through the common ingestion path and returns `document_id`, `status`, original checksum/size and `next_offset`.
- Identical retries, including a final chunk whose response was lost, return the same document. Changed bytes or metadata under that upload ID are refused. Overlapping retries recover an interrupted partial write. Keep an import manifest; independent uploads of the same original still use normal duplicate review rather than silently deleting or merging copies.

Partial uploads expire after 24 hours of inactivity; maintenance removes abandoned sessions even when their grant has been revoked or deleted. Up to four unfinished files per grant are permitted. Each file obeys the normal upload limit (25 MiB by default) and the same PDF/image/email/Office validation. Markdown and plain-text files are not currently accepted; do not silently convert them or discard the originals.

The API service stores the files; MCP forwards each bounded chunk internally with the same agent bearer token. The API independently checks expiry, revocation, scope and tag restriction. MCP keeps its read-only media mount. No new dependency or service is required. A non-Compose deployment can set `KAIROS_INTERNAL_API_ORIGIN` for the MCP process to its private API address (default `http://api:8000`); the owner controls this setting, never tool arguments. A tag-filtered uploader assigns its own filter tag with agent origin so it can find its uploads; if that tag also guards another active agent, the upload is refused for human import.

For large files, keep base64 out of the model's conversation by running the supplied local MCP importer. It uses the official MCP client and agent token, never the browser or a personal API token:

```sh
cd agents/local_classifier
KAIROS_MCP_URL=https://your-kairos-host/mcp \
KAIROS_TOKEN_FILE=/private/path/to/agent-token \
uv run python import_documents.py --manifest /private/path/to/import-manifest.json \
  /absolute/path/to/first.pdf /absolute/path/to/second.docx
```

The token file must have permissions `600`. Select explicit files; the importer never traverses directories. Its private manifest records stable upload IDs, checksums, offsets and document IDs, allowing a later run to resume. Keep the token and manifest out of Git. A saved original may still be pending or fail OCR: use `get_document` and `get_document_text` to verify processing/searchability separately.

### Workflow protections

Agent uploads and detail/follow-up/note edits persist `agent_managed` provenance, including in portable exports and barcode-split parts. Automatic rules, hints, learned filing and barcode filing cannot assign tags guarding another agent's access. Disclosure actions (sharing, webhook, email) remain held back on later automatic workflows even after the originating grant is removed. An owner's explicit **Run now** authorizes that workflow's disclosure. This extends D12 to new agent inputs; it does not grant agents sharing or outbound permissions.

MCP still does not expose original/PDF downloads, payment-paid changes, paper-copy/location management, versions/page editing, Trash, sharing, source/workflow/backup administration, advanced search filters or OAuth connection setup. The import and daily-work tools are not full UI/API parity.
