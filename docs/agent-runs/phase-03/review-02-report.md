# Phase 03 — Review 02 — code-reviewer report (scoped re-review)

**VERDICT: APPROVE.** No critical or major findings remain. All 9 scoped findings are fixed: M1 and minors 1, 2, 3, 4, 6, 7, 8, and 9.

| Finding | Status |
|---|---|
| M1 OpenAlex API licence | Fixed: quotes match the 11b §1 table exactly; the unsourced sentence is gone; the HTTPS check covers `additional_terms_urls` |
| 1 Researcher-ID version | Fixed |
| 2 Unknown JSON keys | Fixed: all nested types are covered; the probe shows uPickle's default ignores unknown keys, so the tests would fail without the annotation |
| 3 WorkRecord hash preimage | Fixed: unambiguous formula (see minor B) |
| 4 AnswerResponse summary hash | Fixed |
| 6 dataset-engineer role file | Fixed |
| 7 Full-download refusal before any network call | Fixed: the stub control case is sound; every network call goes through `curl` on PATH |
| 8 Time-limit override | Fixed: `SC_FULL_APPROVED` cannot be set from the environment (see minor A) |
| 9 Frozen wire examples | Fixed: 20 golden files; 20×5+3 = 103 tests |

## Minor findings (non-blocking)
- **A.** The HEAD request in `common.sh` `sc_remote_size` hard-codes `--max-time 30`, so `SC_CURL_MAX_TIME` cannot lower it. That contradicts the comment that the variable is the per-request limit and may only be lowered. The "30 accepted" test uses the same value 30, and it passes only because the stub aborts before the HEAD runs. Owner: dataset-engineer.
- **B.** The work-content/v1 hash leaves out the mention fields `sourceResearcherIds`, `affiliationIds`, and `normalizedName`, and AuthorMention provenance has no hash. A changed, source-asserted ORCID on a mention would therefore pass validation. The exclusion is documented, but it is a provenance gap. Owners: domain-engineer, with entity-resolution-engineer.
- **C.** Work order 12 changed v1 semantics in place (strict keys, the work hash meaning, the required summary hash). The cited ruling (rulings-05 item 3) covered only the Semantic Scholar removal. Needs: a human ruling.

## Notes
- The role file cites control rule 12, which is not yet ratified (ratification is at phase close).
- **Labelling.** The human's "(b)" for work order 11 referred to the orchestrator's option list in its message after work-order-11-report ("accept the orchestrator's WebFetch"). That is option (a), "cite an official page", of rulings-07 item 1, not its option (b), "mark unknown". Correct reading: M1 was resolved by option (a) of rulings-07, citing official pages, with the orchestrator's WebFetch accepted as the verification.
- `check_https` accepts an empty `additional_terms_urls` list. This is harmless.

## Orchestrator answers to "not verifiable without a shell"
- **Sample bytes.** The orchestrator ran `shasum -a 256 datasets/samples/*/*` after work orders 01, 06, and 11b. All three runs gave the same 8 values as the work order 01 agent report's inventory: cbd26b8c…, 03ec35cb…, 0ceece56…, fa12eb1f…, c1dd9a91…, 22c760b2…, 1f025412…, 77aa2f7e…. The human-run validator also checks them against the manifest.
- **Test marker.** `find modules tests project build.sbt .scalafmt.conf -type f -newer .claude/.last-test-run -not -path '*/target/*'` returned nothing before review 02 started.
