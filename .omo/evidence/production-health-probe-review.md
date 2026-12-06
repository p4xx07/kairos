# Production health probe review — 2026-12-06

## Finding and fix

On the Synology deployment, the API image completed migrations and started Gunicorn, but Docker marked it unhealthy. The container inspection showed that its `/healthz` probe returned HTTP 400: the probe used `localhost` as its Host while production allowed only `ripiano.p4xx07.ddns.net`. Dependent services stayed in Created state.

Both Compose stacks now run the same small Python probe for API and MCP. It connects through loopback but sends the hostname from `RIPIANO_PUBLIC_ORIGIN` as the Host header. A non-200 response still fails the healthcheck. No dependency or always-on service was added.

## Verification

- Focused probe and API language tests: 8 passed.
- Full API suite with local socket access: 495 passed, 17 skipped.
- Django system check: no issues; migration check: no changes detected.
- Production and source Compose configuration validation: both passed.
- `git diff --check`: passed.

## Independent scoped review

Review result: **CLEAR**. The reviewer confirmed that both Compose files use the same probe, that the request carries the configured public hostname, and that non-200 responses fail. No high or medium finding was reported. Live NAS API and MCP health remain to be verified after the corrected release is deployed.

This is a release-blocking operational fix, not a new quality-judge round or a score for this release.
