# Phase 9, work order 01 report (domain-engineer), transcribed by the orchestrator

STATUS: BLOCKED-ON
BLOCKED-ON OWNER: orchestrator (full sbt check pending); storage-engineer for the storage test fixture version string (risk 1)

## Result
- `VerificationStatus` = `VERIFIED`, `PARTIALLY_SUPPORTED`, `UNSUPPORTED`, `CONFLICTING`. `UNCERTAIN` and `REMOVED` were removed.
- `AnswerClaim` → `answer-claim-v2` and `AnswerResponse` → `answer-response-v2` (it embeds claims). Each supported set holds only v2.
- v1 can no longer be read. Reasons:
  - nothing at v1 has been persisted;
  - `UNCERTAIN` and `REMOVED` have no v2 equivalent;
  - the precedent is the load-manifest v1 → v3 change.
- Rules:
  - a `VERIFIED` claim cites at least one evidence ID (unchanged);
  - a `PARTIALLY_SUPPORTED`, `UNSUPPORTED`, or `CONFLICTING` claim must state a non-blank `uncertainty`;
  - all other rules are unchanged.

## Files modified
- `modules/core/src/main/scala/scholarchain/core/Enums.scala`
- `modules/core/src/main/scala/scholarchain/core/Validation.scala`
- `modules/core/src/main/scala/scholarchain/core/SchemaVersions.scala`
- `modules/core/src/test/scala/scholarchain/core/Fixtures.scala`
- `modules/core/src/test/scala/scholarchain/core/ValidationSuite.scala` (3 new tests)
- `modules/core/src/test/scala/scholarchain/core/SerializationSuite.scala` (2 new tests)
- `modules/core/src/test/resources/wire/answer-claim.json`
- `modules/core/src/test/resources/wire/answer-response.json`

## Tests
- `sbt -batch core/test`: 567 passed, 0 failed.
- `sbt -batch scalafmtCheckAll`: success.
- There were no refusals.

## Risk 1 (routed to work order 02)
`modules/storage/src/test/scala/scholarchain/storage/Fixtures.scala` lines 366 and 380 build an `AnswerResponse` with `"answer-response-v1"`. Until both are changed to `"answer-response-v2"`, `RuntimeTablesSuite` will fail in the full check.

## Commands run
41 tool calls, listed in full in the agent's report: reads, `rg -F` searches, edits, `sbt -batch core/test`, and `sbt -batch scalafmtCheckAll`.
