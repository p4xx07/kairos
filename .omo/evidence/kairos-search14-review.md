# Kairos search build 14 review

Scope reviewed on 2026-12-14: Django ranking and mixed-word search, cursor paging, Android and web search presentation, and result counts.

## CRITICAL

None.

## HIGH

None.

## MEDIUM

None.

## LOW

1. The Android result-count parsing has no focused fixture. `NativePage.fromJson` now reads `counts.total`, and `NativeActivity` uses it for the Library count, but the Android tests cover highlight spans rather than a paged response with totals. Add a compact JSON fixture that checks a server total is preserved when the returned page contains fewer rows. This is a compatibility guard for the new display only.

## Verification

- Multiword text is accepted when each plain term occurs across searchable filing metadata, filename, document text, or document year. The query remains bounded to two through four simple terms, avoiding a broad parser change.
- Relevance ordering gives filing matches a deterministic score above incidental text mentions while retaining full-text ranking for document content. Cursor filtering uses the same score and tie-breakers, and the paging regression test checks all 53 result IDs appear exactly once.
- The shared-Library restrictions remain in place before search construction. The new mixed matcher does not add custom-field, sticker, or ASN matching for shared documents.
- Web and Android highlighting accept only literal alphanumeric words. User search operators and regular-expression syntax are not turned into executable patterns.
- Result totals are carried through the API counts, web summary, and Android Library state. Explicit newest sorting continues to bypass relevance ordering.
- Focused API verification passed: `KAIROS_DEBUG=1 .venv/bin/pytest -q archive/test_round2_language.py::test_short_search_prefers_filing_and_finds_words_across_fields archive/test_round2_language.py::test_metadata_ranking_continues_across_pages` with 2 passing tests.
- Web type checking passed: `npx tsc --noEmit -p .`.
- `git diff --check` completed without whitespace errors.

## Result

- codeQualityStatus: CLEAR
- recommendation: APPROVE
- reportPath: `.omo/evidence/kairos-search14-review.md`
- blockers: None.
