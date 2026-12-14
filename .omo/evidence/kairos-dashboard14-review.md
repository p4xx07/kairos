# Kairos dashboard build 14 review

Scope reviewed on 2026-12-14: dashboard search and upload refresh behavior, collection previews, recent documents, and the Android build 14 dashboard changes.

## CRITICAL

None.

## HIGH

None.

## MEDIUM

None.

## LOW

1. The Android overview parser has no focused assertion for the new partial `recent` records. `NativeOverview.fromJson` deliberately maps records containing only `id`, `title`, and `created_at` through `NativeDocument.fromJson`. Add one fixture to `NativeOverviewTest` that confirms up to five recent titles and IDs are retained from that partial payload. This is a small compatibility guard for the new endpoint field.

## Verification

- The web upload path refreshes through a current callback, so a completed upload re-queries the search, filters, and sort that are current at completion instead of a stale closure.
- Web and Android collection cards request the compact `preview=collection` response. The server preserves the ordinary Library query/filter/sort result and counts, returning only the first three IDs and titles for the dashboard card.
- Recent documents share the Overview’s owner, non-trashed, non-split-source scope. The server test confirms this scope, ordering, and that a duplicate whose parent is trashed no longer inflates the attention count.
- Android search resets query-specific filters and opens the ordinary Library. Recent-document selection retains the Overview as the document-detail return destination.
- Focused API verification passed: `KAIROS_DEBUG=1 .venv/bin/pytest -q archive/test_overview.py` with 2 passing tests.
- Web type checking passed: `npx tsc --noEmit -p .`.
- `git diff --check` completed without whitespace errors.

## Result

- codeQualityStatus: CLEAR
- recommendation: APPROVE
- reportPath: `.omo/evidence/kairos-dashboard14-review.md`
- blockers: None.
