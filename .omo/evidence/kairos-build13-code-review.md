# Kairos build 13 code review

Scope reviewed on 2026-12-14: Android Library refresh/search handling, Android build versioning, the Nginx dynamic upstream change, and their accompanying tests and documentation.


## CRITICAL

None.

## HIGH

None.

## MEDIUM

None.

## LOW

1. `apps/web/e2e/proxy-replacement.sh:6` uses `set -u` and installs its cleanup trap before `net-web`, `net-old`, and `net-new` have all been assigned. An early setup failure can therefore make the trap itself fail and leave the temporary Docker network behind. This does not affect the verified route behavior. Use default expansions in the trap if the script is expected to be used on partially working developer machines.

## Verification observed

- `git diff --check` completed without whitespace errors.
- `apps/android/app/src/test/java/io/kairos/app/NativeLibraryQueryTest.kt` now calls `NativeState.prepareLibrarySearch`, the production state transition used by `NativeActivity.kt:620`. It exercises a refresh with an unsubmitted draft query and selection, then a submitted search that clears the selection. This resolves the prior Android test-evidence finding without adding needless production abstraction.
- `apps/web/e2e/proxy-replacement.sh` starts one Nginx web image and fake old/new upstreams on an isolated Docker network, tests `/api/documents` and `/mcp` with queries intact plus `/healthz` and `/livez`, replaces both upstream aliases, waits past the five-second resolver TTL, and checks that all routes move from `old` to `new`. The reported local run passed. This resolves the prior implementation-mirroring proxy-test finding.
- The reviewed Nginx update applies the resolver and dynamic upstream references consistently to API, MCP, health, liveness, admin, and static routes.

## Result

- codeQualityStatus: CLEAR
- recommendation: APPROVE
- reportPath: `.omo/evidence/kairos-build13-code-review.md`
- blockers: None.
