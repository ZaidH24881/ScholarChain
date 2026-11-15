# Phase 4 review 02: code-reviewer report (summary recorded by orchestrator)

Work order: `review-02-work-order.md`. Reviewer status: COMPLETE. Verdict: **REQUEST_CHANGES**.

Clean on: additive-only (Phase 3 fixtures and shapes unchanged); strict decoding, provenance, and v1 ID conventions on all six records; ruling 4 (no remaining suppression path; threshold is reporting only; stale-key rejection reasonable); ROR/ISSN/ISBN check digits; no hardcoded threshold defaults.

## Blocking (major), owner domain-engineer
1. **No negative validator tests for MatchCandidate, IdentifierLink, RejectRecord** (HadoopContractSuite.scala:102-106; Validation.scala:782, 829, 861). Replacing any of the three validators with `Vector.empty`, or deleting MatchCandidate `orderedPair`, leaves all 275 tests passing.
2. **Reject excerpt bound is untested and not enforced by the validator** (Validation.scala:36-45 `checkExcerpt`; Records.scala:578). `Validation.validate` accepts an excerpt of any length. `checkExcerpt` is never called by tests.
3. **IdentifierLinkId collides across source records** (Ids.scala:617-650). The ID omits `provenance.sourceRecordId` and `derivation`. Duplicate source records, or SOURCE_FIELD vs URL_DERIVED, share one `il:` ID with different payloads. The last write wins, which breaks determinism and duplicate/conflict counting. Fix the formula or document and test the collapse. A fix changes the human-verified `il:` ID.

## Minor, owner domain-engineer unless noted
4. RejectId locator drops inputPath/offset when a source ID exists. The same ID in two partition files gives the same `rj:` (Ids.scala:672).
5. Reject `contentHash` doc says raw bytes, but core only hashes Strings (Records.scala:582-583; StableHash.scala:54).
6. Only MatchCandidate requires `policyVersion` in provenance. This matches the Phase 3 precedent.
7. `hadoop` numeric keys have no upper bounds (ConfigLoader.scala, around 590-620).
8. `OversizeBlockPolicy.TRUNCATE` loses candidates. The default is SPLIT. This is a policy note for entity-resolution-engineer.
9. Normalizer edge cases: "ISBN 978..." and "ISSN ..." without a colon, ROR without a scheme, U+00A0 in names, and a DBLP_PERSON key containing spaces.
10. RejectRecord `reasonCode` pattern failure reports `BlankField`.
11. Owner human: MatchCandidate and OpenAlex mention IDs are self-checked only. Inputs: AUTHOR_MENTION, left `am:9cf5ee7a073a6fd039586e4c5d889a42`, right `am:c8ab010515821e9c73eda858a0e08980`, `features-v1`, `hadoop-v1`; `AuthorMentionId.derive(OPENALEX, "W123", 0)`. The reviewer also notes that `Mention2Id`'s claimed Python origin is unverified.

## Risks noted
- The new required `hadoop` config section means a malformed `SCHOLARCHAIN_HADOOP_*` env var fails services/rag config loading.
- Any ID formula change requires redoing the frozen IDs and the human cross-check.

Next gate: domain-engineer repair, fresh `sbt check`, re-review in a fresh code-reviewer context.
