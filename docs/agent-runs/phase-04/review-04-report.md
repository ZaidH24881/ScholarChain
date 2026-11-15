# Phase 4 review 04: code-reviewer re-review report (summary recorded by orchestrator)

Work order: `review-04-work-order.md`. Reviewer status: COMPLETE. Verdict: **APPROVE**.

## Per-ruling status (rulings-05)
- **Item 1: resolved.** Each new test fails if its target rule is deleted. The 1b tests go through the validator, not the decoder. The 1d deviation is unavoidable: a blank `sourceRecordId` gives either a blank provenance field (MissingProvenanceField) or an Inconsistent locator. The test asserts the exact two-error set, which is acceptable.
- **Item 2: resolved.** The formula is identical to review 03. The scaladoc states the one-link rule, the counter, and that the smallest rawValue is kept (ordinal order). The test pins `IdentifierLinkIdV`.
- **Item 3: resolved.** The behavior is documented on `trimAll` and `DblpPersonName`. Tests cover the three values and the mechanism, and confirm that ASCII and Unicode end spaces are still stripped.
- **Question 4:** in `Ids.scala` only the scaladoc changed. Fixtures and frozen IDs are unchanged. HadoopContractSuite gained exactly 9 tests. All changes are in `modules/core/**`.

## Blocking (major)
None.

## Minor (optional; owner domain-engineer, routed at the human's discretion)
1. **Control-character policy differs by identifier kind.** DBLP_KEY, GRID (Ids.scala:425, 505), and the Phase 3 DOI, arXiv, ORCID, and OpenAlex normalizers still use `String.trim`, so they silently strip U+0001 and U+001F. ROR, Ringgold, ISSN, ISBN, and DBLP_PERSON reject the same input. For example, `Grid "grid.38142.3c\u001F"` gives Right, while `Ror "03vek6s52\u001F"` gives Left. Human decision: extend the policy to all normalizers, or narrow the scaladoc. Extending it to the Phase 3 normalizers changes ratified Phase 3 behavior.
2. **The ruling 2 test uses a bare DOI as the second rawValue under URL_DERIVED** (HadoopContractSuite.scala:882). This is a clarity issue only.

## Risks noted
- The IdentifierLink validator does not check that `rawValue` normalizes to `normalizedValue` (Validation.scala:853). This gap predates the work and is out of scope.
- 1d: a blank `sourceRecordId` yields two errors, so counters that count errors rather than records double-count it.

## Orchestrator disposition
rulings-05 items 1 to 3 are accepted. The marker was fresh and covers both changed files: `review-04-evidence-check.txt`, exit 0, 322 + 4 passed.
