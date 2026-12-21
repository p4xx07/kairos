# MCP import and daily document work — 2026-12-21

Branch: `codex/initial-implementation`. Owner requested implementation and deployment, using MCP agent grants rather than browser access or personal API credentials. Scope follows the four priorities discussed: import, detail/processing visibility, filing/detail edits, and follow-ups. Remaining MCP/UI parity gaps are named in `docs/AGENT_ACCESS.md`.

## Implementation

- Six opt-in scopes and nine tools; existing grant scopes unchanged. English/Italian web/native permission, activity, source and history labels.
- Uploads in 512 KiB chunks, original checksum/size validation, stable grant/upload source reference, retry/restart/partial-write recovery, four unfinished sessions per grant, 24-hour maintenance expiry. No local paths or remote fetch URLs accepted as contents.
- API bearer-authenticated storage receiver independently validates the same live upload grant; MCP forwards internally without redirects and retains its read-only media mount. No new dependency/container; bounded transient payload rather than a whole-file base64 allocation. Staging disk up to four normal-limit files per grant, removed after completion/expiry.
- Document details with private notes/custom fields separately granted from OCR; metadata/follow-up edits require expected values; typed fields use canonical UUID keys and REST-compatible locking; idempotent notes; taxonomy create/reuse; failed/stalled processing retry.
- Persistent `agent_managed` provenance, portable serialization, split inheritance, workflow outbound hold and access-filter tag protections in workflows/rules/learned filing/barcodes/intake hints. Human Run now can authorize the selected workflow.
- Local explicit-file importer uses the official MCP client, agent token file and private manifest; no browser/personal token and no original bytes in the manifest.
- Migration `0077`; existing Compose API command already migrates before serving. Non-Compose MCP may configure `KAIROS_INTERNAL_API_ORIGIN`.
- Release workflow additionally publishes API/web `latest`, preserving version tags and digest references. Automatic server pull/restart cannot be inferred merely from publication.

## Independent review

[Independent review](mcp-agent-operations-independent-review.md): CLEAR after fixes. Findings addressed PostgreSQL nullable-join locking, abandoned upload cleanup, UUID alias stale writes, custom-definition lock order, concurrent scope changes, interrupted chunk append recovery and stale barcode provenance. Reviewer independently ran operation/importer tests; the exact results are recorded in that report.

## Verification

- PostgreSQL 17 in isolated `kairos-mcp-test-postgres` on loopback 15434; fresh migration through `0077` passed.
- PostgreSQL final focused agent/transport/language/barcode run: **40 passed, 8 skipped**. Includes real HTTP MCP client → MCP service → API storage; multi-chunk bytes, final replay, edits, follow-up, denied OCR and revoked credential. No browser used.
- Local classifier/importer unittest suite: **12 passed**. Includes binary fidelity and manifest recovery after a lost final response.
- Web production build passed (existing large-bundle warning remains).
- Django system check: no issues. Migration drift: none. `git diff --check`: passed.
- Final full API suite from `services/api`: **648 passed, 18 skipped in 98.73s** (real local HTTP sockets enabled).
- Final native Android `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug`: **BUILD SUCCESSFUL**, 55 tasks; only existing Kotlin/Gradle deprecation warnings. Web final production build passed after readable history labels.
- Pull-only Compose interpolation passed with synthetic environment values and the new `latest` image references; no deployment secrets were read.

Earlier verification runs exposed missing Italian entries (fixed), a test-only dynamically changed MCP resource URL (fixed), and an unrelated Google Drive test whose second call used the current date and expired its fixed November fixtures after 30 days. That test now uses the same fixed clock for its idempotency assertion. An initial full run from the repository root used the wrong pytest configuration; subsequent full runs use `services/api`. Local socket testing requires sandbox escalation; no failed sandbox socket run is counted as a pass.

## Publication and rollout

Published source commit `ed733d370b8318d079abec177022168f3e26abb9`, tag `v0.1.0-native-test.16-server.3`, on `codex/initial-implementation`; no merge into main.

[Release workflow 50820433554](https://github.com/p4xx07/kairos/actions/runs/50820433554): completed **success**, all six jobs (API, web, Android, local classifier, stack, publish) succeeded.

Anonymous GHCR manifest verification after publication confirmed that `latest` and the version tag resolve to identical digests for both packages:

- `ghcr.io/p4xx07/kairos-api@sha256:5ce27107d99d73795a2f550a35e880d3b32a1bded87e14c8a70e8f0aacd73dba`
- `ghcr.io/p4xx07/kairos-web@sha256:78b7f1950f25a9657b83ff108e4b5cf6904da239e34915e647214cced491d17f`

The packages were already public, but neither had a `latest` tag before this release. An external updater watching an older version tag/digest will not switch channels automatically. The owner states an automatic updater runs on the installation, but no deployed image reference, server URL or server control endpoint was supplied. Asked for the non-secret deployed image references; host pull/restart remains **unverified**, not claimed as deployed.

The isolated PostgreSQL test container was stopped/removed after verification. Pre-existing owner changes under `design/kairos`, `.codex-attachments` and `inv-before.txt` were left untouched. A reusable prompt for the other project is `docs/AGENT_IMPORT_PROMPT.md`.
