# Phase 11, work order 16: re-review of the round-1 repair diff (repair loop step 5)

Owner: `code-reviewer`, two fresh contexts (16a and 16b). Neither reviewer took part in round 1 or in any repair.
Issued by: orchestrator, 2026-11-20. Authority: `prompt.md` (repair loop step 5); rule 10 (no self-approval).
Read-only. Use Read, Grep, Glob.

Read first:
- `docs/agent-runs/phase-11/prompt.md`
- `common-rules.md` (its prohibitions apply)
- `review-report.md` (round-1 findings)
- `repair-log.md`
- the work-order reports for the repairs: `work-order-09-report.md`, `-10-`, `-11-`, `-12-`, `-13-`, `-14-`, `-15-report.md`

## Test evidence (orchestrator-verified, pasted here)
- check-07 PASSED: 1,608 tests, 0 failed, 1 skipped, marker fresh (`check-07-evidence.txt`).
- check-10: 1,668 tests, 1,666 passed, 1 failed (B02b-10, escalated to the human, intentionally left failing), 1 skipped, 363 s (`check-10-evidence.txt`). No other failure.

## The diff (uncommitted, against HEAD `060e458`)
Production and build, for 16a:
- `build.sbt`, `project/Versions.scala` (WO 09: Jackson test-scope overrides, Undertow 2.3.27.Final)
- `modules/services/src/main/scala/scholarchain/services/{Server,QueryService,Ports,Resilience,Auth,Main,Api,Routes,Composition,Views}.scala` (WO 10, WO 14)
- `modules/hadoop/src/main/scala/scholarchain/hadoop/dblp/DblpRecordScanner.scala` (WO 11); `modules/hadoop/src/main/scala/scholarchain/hadoop/ExcerptRedaction.scala` (new), `Rejects.scala`, `normalize/Builders.scala` (WO 15)
- `modules/rag/src/main/scala/scholarchain/rag/runtime/{Verification,Model,Planner,Synthesis,Pipeline,EvidenceBuilder}.scala`, `schema/JsonSchema.scala`, `prompts/schemas/semantic-context-block-v1.md` (WO 12)
- `modules/storage/src/main/scala/scholarchain/storage/aws/AwsAdapters.scala`, `RuntimeTables.scala` (WO 13)
- plus the module tests these work orders added or changed

Tests, for 16b: everything new or modified under `tests/adversarial/src/test/scala/scholarchain/tests/adversarial/` (WO 01, 07, 08), together with the module feature tests added in WO 10 to 15:
- `modules/services/src/test/.../TransportSuite.scala`, `RepairRoundOneSuite.scala`, `ApiExamplesSuite.scala`
- `modules/hadoop/src/test/.../DblpCdataSuite.scala`, `DblpCommentSuite.scala`, `RejectsSuite.scala`, `SourceNormalizerSuite.scala`
- `modules/rag/src/test/.../RuntimeRepairSuite.scala`, `SemanticContextSuite.scala`
- `modules/storage/src/test/.../ItemsSuite.scala`, `RuntimeTablesSuite.scala`

## 16a: production and build diff
Apply all twelve review items to the diff. Verify that each round-1 finding marked FIXED in `repair-log.md` really is fixed and introduces no regression. Also judge these points the orchestrator flagged:
1. WO 12 R5b: a lexical relational-term filter on SEMANTIC_DESCRIPTION claims. Decide whether it is acceptable, and whether over-removal or paraphrases that slip through are a correctness problem.
2. WO 14: readiness pool lifecycle, the `Deferred` body and its connection handling, `ExpiringMap` non-eviction and QUEUE_FULL, and Secrets Manager refresh concurrency.
3. WO 15 C15-1: `excerptTruncated` now also means "redacted", against the core contract wording. Decide whether this is contract drift.
4. WO 09: the Jackson 2.18.2 override on test classpaths that also hold the Anthropic SDK (2.19.4).
5. WO 11: look-back fail-closed behaviour and the doubled look-back read.
6. WO 13: connect-timeout finality and the `neverConnected` cause-chain dependency.
Ids `B16a-<n>`.

## 16b: test diff
Focus on item 10: tests that would pass even with the behaviour broken. Also check R6, that no test was weakened; that names map to categories; that tests are deterministic and bounded; and that fixtures are not faked so loosely that the production path is skipped. Ids `B16b-<n>`.

## Output
Your role's report contract. Severity uses the template in `work-order-02-code-reviewer-template.md`. `APPROVE` means no critical or major verified finding in your scope. Escalated round-1 majors that have not been repaired yet (B02-1, B02-2, B03-1 to B03-4, B04-2, B05-1) are known and awaiting human rulings. Do not re-report them unless the diff changes them.
