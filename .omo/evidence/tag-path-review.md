# One-step nested tag path: review (2026-11-30)

## Scope

Reviewed the API and web changes for creating a nested tag path in one operation, reusing existing parent tags, and moving infrequent creation fields into a native expandable section. No dependency, schema field, or always-on process is added.

## Findings

- No high or medium finding remains in this slice. The path is bounded to 12 nonempty segments of at most 100 characters each and is created in one transaction under the account row lock.
- A name already used in a different branch returns a conflict instead of silently moving the tag. A conflict after a newly created intermediate group rolls that group back; the API test covers this case.
- Existing `name` requests and the explicit parent picker remain available. Leaf color, description, barcode, and matching phrases stay on the final tag; new intermediate groups get defaults.
- The main form now shows name/path and matching phrases. The parent picker, barcode, description, and color are under **More tag options**, which uses a keyboard-accessible native `details` control with a visible focus outline.

## Verification

- API: `RIPIANO_DEBUG=1 .venv/bin/pytest -q` — 493 passed, 17 skipped.
- Focused API and contract tests — 29 passed.
- Web: `npx tsc --noEmit -p . && npm run build` — passed; the existing large-chunk warning remains.
- Browser: `e2e/tag-path.spec.ts` — passed on desktop and mobile using a disposable account against the local stack. It checks path creation, reuse, the advanced picker, and the compact form. The disposable account was deleted after the test.
- `git diff --check` — passed.
- Local API and web containers are running; the API health check reports healthy.

## Limit

This is a code and browser review of this slice, not a new full-product judge round. The tag model still requires globally unique names per account; it cannot represent two different branches with the same tag name.
