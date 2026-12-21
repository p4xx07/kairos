# Prompt for importing another project's documents

Paste the following into the Codex project containing the documents. First connect a Kairos agent with **Add documents**, **Find document titles and tags**, **Read document details**, and **Read OCR text**. Add edit/filing/create/follow-up permissions only if you want those actions. Existing grants do not automatically gain the new scopes.

```text
Import this project's documents into Kairos through my named MCP agent, then verify that I can find and read them there.

Use MCP only for Kairos access. Do not use a browser, browser automation, direct REST calls, personal API tokens, server filesystem access, or database access as a workaround. Keep every local original.

Read this project's instructions and discover the connected Kairos tools and schemas. Inventory the intended document folder; if it is unclear which folder I mean, ask me. Exclude source code, dependencies, build output, credentials and secrets. Report unsupported formats rather than silently converting them. Kairos currently accepts PDFs, JPEG/PNG, email and Office/OpenDocument/RTF files; Markdown/plain text are not supported.

Check that upload_document is exposed by the agent. If the connection or permission is missing, report exactly what is needed and keep the inventory ready. Never request my account password or print credentials. Ask for a protected token-file path if a local MCP client needs one; do not ask me to paste a token into chat.

Upload one representative document first. Preserve its exact bytes and filename, compute its SHA-256, use one stable upload_id, and send chunks no larger than the tool schema permits. Follow next_offset and retry identical chunks after a lost response. Verify the returned document ID and original checksum/size.

For binary handling, keep base64 out of the model conversation. Use code orchestration over the MCP tool, or the supplied MCP-only local importer at /Users/debotta/dbrepos/ripiano/agents/local_classifier/import_documents.py with its existing uv environment. The importer takes explicit file paths and a private --manifest path, KAIROS_MCP_URL and a mode-600 KAIROS_TOKEN_FILE. It never uses the browser or a personal API token. Do not expose a configured connection's credentials in tool output.

Once the first upload is verified, import the remaining supported documents sequentially. Save a private local manifest mapping paths and checksums to upload IDs, offsets, Kairos document IDs, status and errors. Keep it out of Git. Do not duplicate files already confirmed by that manifest, delete anything, merge copies or replace versions.

Use get_document to check processing and get_document_text to verify extracted text when ready. Search for representative documents. Distinguish originals durably saved from documents successfully processed and searchable. If processing is failed or stalled, report the reason and retry only if retry_document_processing is granted; do not repeatedly restart active jobs.

When the corresponding permissions are granted, organize the imported documents with descriptive titles and relevant tags, senders and types, reusing existing filing options. Create new options only when needed and authorized. Use expected values for detail/follow-up edits, stable note IDs for notes, and evidence from the document for dates and deadlines. Do not invent dates, amounts, senders or completed payments. Leave uncertain filing unchanged and report it.

Proceed with these authorized imports without asking for confirmation again. Ask only for missing information or permissions that block the task. Finish with counts for saved, searchable, duplicate-flagged, unsupported and failed files, plus the private manifest path and any remaining processing problems.
```
