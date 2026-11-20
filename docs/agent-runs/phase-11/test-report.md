# Phase 11 test report (work order A)

Orchestrator consolidation, 2026-11-20. Owner of all tests: `test-engineer`. Part reports: `work-order-01-report.md` (A1), `work-order-07-report.md` (A2), `work-order-08-report.md` (A3). Coverage by requirement: `coverage-matrix.md`.

## What was added
| Part | Categories | New suites | New tests | Production defects exposed |
|---|---|---|---|---|
| A1 (WO 01) | 1 to 9 | DblpMarkup, MatchPolicy, TeamAndBlocking, GraphKnownCases, ResolvedGraph (+AdvSpark) | 48 | 1, the CDATA phantom record (fixed, WO 11), plus 1 test-classpath defect (Jackson, fixed, WO 09) |
| A2 (WO 07) | 10 to 17, B04b-6, B03b-8, B05-12 | RagModelOutput, RagRetrieval, StorageFailure, NameFoldDrift (+RagAdversarialSupport); TestSourceHygiene +2 | 58 | 9: B04-1 ×2, B04b-3, B04-7, B04b-7 (fixed, WO 12); B03-9 ×2, B03-11 ×2 (fixed, WO 13) |
| A3 (WO 08) | 18 to 21 | ServiceIdempotency, ServiceAuth, Redaction, ConfigOmission (+ServicesAdversarialSupport) | 37 | 12: 9 services (WO 14), 2 hadoop B02b-1 (WO 15), 1 core B02b-10 (escalated) |
| Total | 21 of 21 | 13 suites, 3 support files | 143 adversarial | 22 test failures and 1 classpath defect |

The adversarial project grew from 47 to 190 tests. The repair loop also added module feature tests: TransportSuite (4), DblpCdataSuite (9), RuntimeRepairSuite (6), and new tests in ItemsSuite and RuntimeTablesSuite (3).

The full-check regression caught by these tests: the Undertow 2.3.27 override (R4) caused a request desync after an early 413 (check-02). The new TransportSuite pinned it, and WO 10 fixed it.

## Exact counts by full check
| Check | Scope | Total | Passed | Failed | Skipped | Time |
|---|---|---|---|---|---|---|
| Phase 10 check-04 (baseline) | — | 1,480 | 1,479 | 0 | 1 | 304 s |
| check-01 | WO 01 | 1,528 | 1,505 | 3 | 20 | 308 s |
| check-02 | WO 09 | 1,528 | 1,525 | 2 | 1 | 356 s |
| check-03 | WO 10 | 1,532 | 1,530 | 1 | 1 | 377 s |
| check-04 | WO 11 | 1,541 | 1,540 | 0 | 1 | 356 s |
| check-05 | WO 07 | 1,599 | 1,589 | 9 | 1 | 361 s |
| check-06 | WO 12 | 1,605 | 1,600 | 4 | 1 | 392 s |
| check-07 | WO 13 | 1,608 | 1,607 | 0 | 1 | 346 s |
| check-08 | WO 08 | 1,645 | 1,632 | 12 | 1 | 362 s |

The one skip throughout is the gated storage probe. Tests tagged `AwsLive` are excluded (R1).

## Profiles
- Every test ran without live AWS and without a paid API (R1, R2). Fakes stand in at the existing client seams for Neptune, DynamoDB, S3 Vectors, Secrets Manager, the LLM and the embeddings.
- Deferred live tests: see `coverage-matrix.md`, section C ("deferred, profile scholarchain, Phase 14/15").
- External spend: $0.00 (`cost-ledger.md`).

## Process record
- Refusals, each the known banned-character false positive, not retried: test-engineer in WO 01, WO 07 and WO 08; rag-engineer in WO 12; orchestrator once.
- Deviations: in WO 01, pipes and a background sbt run. In WO 07 and WO 08, fixed strings that contained `(` or a backslash. None was refused, and none wrote outside the agent's territory.
- R6 check: `git status` after each test-engineer run showed changes only under `tests/**`.

## Residual risks (from the part reports)
- Two tests encode a reviewer's reading that the human may overrule: the B04-5 bound and body-before-auth. The R3 region test detects a change and will need updating if the region is pinned. The socket tests depend on Undertow timing.
- Gaps are listed in `coverage-matrix.md`.
- EMR scale, real DBLP sizes, S3A I/O, live Neptune and S3 Vectors semantics, and Secrets Manager behaviour are deferred.

## Final state (2026-11-20, after the rulings round)
- **WO 32:** test-engineer added 14 more adversarial tests for rulings 1, 3, 4, 6, 10b and 10c (190 → 204) and fixed fixtures for the v3.1 contract. No assertion was weakened. The er-v4 `rulesFired` update stays exact (R6).
- **Final full check, check-25:** 1,809 tests, 1,808 passed, 0 failed, 1 skipped, 391 s.

| Project | Tests |
|---|---|
| core | 623 |
| entity-resolution | 317 |
| storage | 212 (1 skipped) |
| adversarial | 204 |
| rag | 157 |
| hadoop | 133 |
| services | 94 |
| spark | 65 |
| contracts | 4 |

- **Defects exposed:** all fixed or ruled. The last was the WO 34 no-write reload defect that WO 32 exposed.
- **Checks:** every full check from check-01 to check-25 is listed in `repair-log.md`.
