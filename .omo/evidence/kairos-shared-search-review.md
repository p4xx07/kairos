# Shared Library search review

Scope reviewed on 2026-12-14: the uncommitted API changes in `archive/search_syntax.py`, `archive/views.py`, and `archive/test_object_access.py` only.

## CRITICAL

None.

## HIGH

None.

## MEDIUM

None.

## LOW

None.

## Verification

- The new recursive validator applies the shared-search restriction to positive clauses, exclusions, and each item inside an `OR` group. It closes the reported bypass where a forbidden term inside a boolean group received a 200 response.
- The restriction remains narrow. Text, date, tag, sender, and type clauses continue through the shared Library path.
- The shared list avoids prefetching physical copies, and its serializer avoids both physical-copy output and private snippet sources. The document-detail serializer receives the same access-aware redaction.
- `test_shared_results_and_details_keep_paper_and_custom_values_private` now covers the new privacy boundary on both the shared list and document-detail endpoints. It creates owner-only paper and custom-field data, verifies redaction for view and edit grants, and proves the owner still receives the expected data and custom-field snippet.
- Focused verification passed: `KAIROS_DEBUG=1 .venv/bin/pytest -q archive/test_object_access.py -q` with 7 passing tests.
- `git diff --check` completed without whitespace errors.

## Result

- codeQualityStatus: CLEAR
- recommendation: APPROVE
- reportPath: `.omo/evidence/kairos-shared-search-review.md`
- blockers: None.
