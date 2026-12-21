# Independent MCP agent operations review — 2026-12-21

Status: **CLEAR — no remaining High or Medium source-review findings after fixes.** Final full-suite, client build and deployment verification are owned by the implementing agent; this review does not certify that a remote server has deployed.

Scope: new `agent_operations.py` and `agent_upload.py`, MCP dispatch and scopes, agent-managed document model/migration, workflow/classification/barcode/split guards, web and Android permission and activity labels. No code modified by this reviewer. Existing owner design files excluded.

## Findings

1. **High — uploads fail on PostgreSQL.** `agent_upload.receive` uses `AgentGrant.objects.select_for_update().select_related("owner", "filter_tag")`. A nullable `filter_tag` creates a left outer join; PostgreSQL refuses FOR UPDATE on its nullable side. Limit the lock to the grant row with `of=("self",)` and verify against PostgreSQL. SQLite tests do not catch this.
2. **Medium — partial upload retention is not actual expiry.** Stale staging files are swept only during another upload by that same grant. Files of abandoned, revoked, or deleted grants therefore remain indefinitely. Add scheduled cleanup independent of active grants and coordinate with the grant lock to avoid removing a live upload.
3. **Medium — UUID aliases bypass custom-field optimistic checks.** `_update` keys current values by canonical UUID text, but checks caller-supplied field-ID spelling. An uppercase UUID with an expected null can overwrite a populated field without a conflict. Canonicalize UUIDs before comparing, and reject duplicate canonical aliases.
4. **Medium — custom-field concurrency differs from REST locking.** `_update` locks the document first and reads definitions without locks, despite its comment claiming the REST definition-before-document order. A definition can change type or be deleted while values are validated/written, causing invalid values or database errors. Match the REST locking and revalidation contract.
5. **Low — concurrent scope changes can become server errors.** Note and retry handlers first check document visibility, then use an unhandled `.get()` under the later row lock. Trashing/removing the filter tag between those calls raises `DoesNotExist`. Recheck with `.first()` and return the standard scoped refusal.

## Positive observations and limits

- New scopes do not expand old grants; original-byte storage stays in the API and MCP retains its read-only media mount.
- Upload payload is bounded per chunk, uses fixed internal destination and no redirects, verifies original-file SHA-256, preserves stable grant/upload source references, and queues only after database commit.
- `agent_managed` is persisted and propagated into barcode splits. Workflow disclosure is held back even after the originating grant is removed, with explicit human Run now remaining the override.
- Portable archive export uses Django serialization, so the new model flag is automatically preserved there.
- This is a source review only. The reviewer has not run PostgreSQL, transport, browser, or Android tests. Final approval requires fixes and fresh verification evidence.

## Re-review of initial fixes

All five initial findings have corresponding source fixes: grant-only PostgreSQL lock, maintenance sweep independent of grant existence, canonical field UUIDs with duplicate-alias refusal, sorted definition-before-document locks, and scoped row-lock rechecks for notes/retries.

Fresh reviewer verification: `cd services/api && KAIROS_DEBUG=1 .venv/bin/pytest archive/test_agent_operations.py -q` — **23 passed in 7.68s**.

One additional Medium remains: a crash/short write while appending a chunk can leave only its prefix in `.part`. Retrying the identical chunk from its original offset reads fewer bytes than the supplied chunk and is rejected as different. Recovery should validate the saved overlapping prefix and append the remaining tail (or stage chunks atomically), with an interrupted-write regression test. Source review confirms normal lost-response retries, final SHA-256 integrity, grant-scoped session identities, and completed-upload replay checks; interrupted-write recovery is the uncovered case.

## Final expansion review

Interrupted append recovery now checks matching saved overlap and appends only the missing tail under the grant lock. Additional intake-hint tag assignment now applies the persistent guard. Reviewed the manifest-based importer (explicit file selection, no binary chunks in model context, identity-bound retry manifest, agent tokens only, no redirect following), real HTTP transport scenario, source labels, message catalog, and additive version-tag/`latest` publication.

Fresh reviewer verification after these changes: agent operation tests **24 passed in 7.26s**, importer unittest **1 passed in 0.017s**. Parent separately owns PostgreSQL, live transport, full-suite, web, Android, and publishing verification.

One additional concurrency gap was sent to the implementer: `_barcodes` acquires but discards a fresh locked Document, then calls `_apply_barcode_filing` on the older worker object. Its cached `agent_managed=False` may predate a concurrent MCP edit setting the persistent flag. Pass the fresh locked object or refresh that flag under lock before applying barcode assignments. Rules, learned filing and intake hint writers already use fresh locked instances.


## Final closure

Inspected the final delta: barcode processing now copies `agent_managed` from the row freshly read under its document lock; the regression constructs a stale worker object and verifies that the protected barcode tag is not assigned. The additional intake-hint regression covers that tag writer. Follow-up note history now records only that the note changed, without duplicating its private text; web and native history labels describe the added events readably.

All recorded findings are addressed in source. `git diff --check` exited 0 in the final review. No remaining source-review blocker was found. The earlier reviewer test results above are the actual independently executed tests; newly added final regression results, PostgreSQL/live transport, full suite, final web/Android builds and GHCR/deployment outcome must be cited from the implementing agent's fresh verification rather than inferred from this review.
