# Phase 11 repair log (R8)

This log records every finding with its id, severity, owner, final state, the files changed to fix it, and the rerun evidence. The human makes commits, so each fix is recorded as a list of files rather than a commit range. Final states: FIXED (with rerun evidence), CARRIED (in `carry-forward.md`, with a reason), or RULED (closed by a human ruling).
Final verified check: **check-23 PASSED** (1,800 tests, 1,799 passed, 0 failed, 1 skipped; marker fresh). Every FIXED item below is covered by it unless another check is named.
Updated by the orchestrator, 2026-11-20, after the WO 35c finding B35c-2 found stale states in an earlier version of this log.

## Majors (round 1 and found during repair)
| Id | Owner | State and files | Rerun |
|---|---|---|---|
| B02-1 generic-title work merges | entity-resolution-engineer | FIXED (ruling 1) by WO 28. Files: `policy/GenericTitles.scala` (new), `MatchPolicy.scala`, `SupplementaryFeatures.scala`, `FeatureCatalog.scala`, `PolicyVariant.scala`, `ReviewQueueMain.scala`, `POLICY-AMENDMENTS.md` (new), `ErV4AmendmentSuite.scala` (new); core config bumped to er-v4 by WO 33 | check-23; adversarial MatchPolicy 13/13 |
| B02-2 common-name merge on one surname+initial collision | entity-resolution-engineer | FIXED per ruling 2 by WO 28 (`ScoringPolicy.scala`, er-v4). The residual same-venue case is CARRIED (`carry-forward.md`) | check-23 |
| B03-1 manifests written despite invariant failures | spark-engineer, domain-engineer, storage-engineer | FIXED (ruling 3) by WO 23 (core `LoadManifest.scala` v3.1, `SchemaVersions.scala`, `ExportEnums.scala`), WO 24 (spark `Export.scala`, `ExportJob.scala`, `SparkGraphJob.scala`) and WO 25 (storage COMPLETE gating) | check-23 |
| B03-2 mixed runs across stores | storage-engineer, service-engineer | FIXED (ruling 3) by WO 25 (`ActiveRun.scala`, `RuntimeReads.scala`, `OpenCypher.scala`, `LoadState.scala`) and WO 27 (readiness `run` check) | check-23; ServingRun adversarial |
| B03-3 partial DynamoDB load returned short results silently | storage-engineer, service-engineer | FIXED (ruling 4) by WO 25, WO 27 and WO 34 (`DynamoDbLoader.scala`, `VectorLoader.scala`; a reload that writes nothing keeps the state) | check-23 |
| B03-4 DynamoDB stores for jobs, idempotency, query records | storage-engineer | RULED / CARRIED (ruling 5). Key schemas written to `modules/storage/docs/storage-contract.md` §3 (WO 25); in-memory stores documented as single-instance (WO 27). Implementation in Phase 14 | — |
| B04-1 semantic claims verified as graph facts | rag-engineer | FIXED by WO 12, 17, 18, 19 and 21 (`Verification.scala`, `RelationalTerms.scala`, `prompts/runtime/answer-synthesis-v3.md`). WO 22 APPROVE. Residual lexical risk RULED accepted (ruling 11) and CARRIED to Phase 16 | check-23 |
| B16a-1 R5b over-removal (found in repair) | rag-engineer | FIXED by WO 17, 18 and 19; WO 22 APPROVE | check-23 |
| B20-1 R5b coverage regression (found in repair) | rag-engineer | FIXED by WO 21; WO 22 APPROVE | check-23 |
| B04-2 LLM spend cap per query only | rag-engineer, service-engineer | FIXED (ruling 6, major) by WO 26 (`SpendCap.scala`, `Llm.scala`, `Model.scala`, `RuntimeConfig.scala`, `scholarchain-rag.conf`) and WO 27 (shared cap wired; 503 LLM_BUDGET_EXHAUSTED) | check-23; ServingRun adversarial concurrency case |
| B05-1 aws-api MCP read-only-role assumption | factory-engineer | FIXED (ruling 7) by WO 31 (`.mcp.json`, `.claude/settings.json`, `docs/agents.md`, four agent files, two hooks). Constitutional: needs human ratification and a fresh session | `validate-agent-files.sh` 449 passes, 296 hook tests |
| C02-1 request desync after an early 413 (found in repair) | service-engineer | FIXED by WO 10 (`Server.scala`, `TransportSuite.scala`) | check-03 onward |

| B35b-1 skip-only reload marked COMPLETE over a partially re-stamped store (found in the final review) | storage-engineer | FIXED by WO 36 (`DynamoDbLoader.scala`, `VectorLoader.scala`, `NeptuneLoad.scala`; 3 new loader tests, revert-proven). Also fixed: B35b-2 (`ActiveRun.readServed`, `OpenCypher.scala`; 3 tests), B35b-3 and B35b-4 (docs), `storage-contract.md` | check-24, check-25; re-review WO 38 |
| B35b-5 rag vector search not pinned to the agreed run (minor, ruling 3 consistency) | rag-engineer | FIXED by WO 37 (`Reads.scala`, `SemanticStage.scala`, `Pipeline.scala`; `RuntimeVectorRunSuite.scala`, revert-proven) | check-25; re-review WO 38 |

## Minors fixed in Phase 11
| Id | Owner | Fixed by | Files (summary) |
|---|---|---|---|
| WO01-F1 CDATA phantom record | hadoop-engineer | WO 11 | `DblpRecordScanner.scala`, `DblpCdataSuite.scala` |
| WO01-F2/F3 Jackson test classpath | build-engineer | WO 09 | `build.sbt`, `project/Versions.scala` |
| R4-U1 Undertow CVEs | build-engineer | WO 09 | override to 2.3.27.Final |
| B04b-3, B04-7, B04b-7 | rag-engineer | WO 12 | `Model.scala`, `Planner.scala`, `Synthesis.scala`, `Pipeline.scala`, `EvidenceBuilder.scala`, `JsonSchema.scala` |
| B16a-2, B20-2, B20-3 | rag-engineer | WO 17, WO 21 | `RelationalTerms.scala` |
| B03-9, B03-11 | storage-engineer | WO 13 | `aws/AwsAdapters.scala`, `RuntimeTables.scala` |
| R5-1 to R5-6, R5-8, B04-5, B04-6, body-before-auth | service-engineer | WO 14 | services `QueryService`, `Ports`, `Resilience`, `Auth`, `Main`, `Api`, `Routes`, `Server`, `Composition`, `Views` |
| C02-2 chunked typed 413 | service-engineer | WO 14 | `Server.scala`; test `TransportSuite.scala:160` |
| B04-7b explain-view comment | service-engineer | WO 14 | `Views.scala:161-168` |
| B02b-1 personal data in excerpts | hadoop-engineer | WO 15 | `ExcerptRedaction.scala` (new), `Rejects.scala`, `Builders.scala` |
| B02b-10 storage timeout upper bounds | domain-engineer | WO 23 (ruling 10a) | `RuntimeConfigValidation.scala`, `scholarchain-reference.conf` |
| R5-7 `services.query.max-records` | domain-engineer, service-engineer | WO 23, WO 27 (ruling 10b) | core config; services `Composition.scala` |
| C02-3, B16a-4 read/idle timeout | domain-engineer, service-engineer | WO 23, WO 27 (ruling 10c) | `services.http.read-timeout-ms`; `Server.scala:30-43, 171-179`; `TransportSuite.scala:251-344` |
| B16a-3 readiness pool | service-engineer | WO 27 (ruling 9c) | `Routes.scala:98-157` (shared in-flight evaluation) |
| B16a-5 = C15-1 `excerptTruncated` Scaladoc | domain-engineer | WO 23 (ruling 9c) | `Records.scala` |
| B16b-1 vacuous chunked test | service-engineer | WO 27 | `TransportSuite.scala:130-158` |
| B16b-2 region test value | test-engineer | WO 32 | `ConfigOmissionAdversarialSuite.scala:127-133` |
| B04b-4 planner limit raised a bound | rag-engineer | WO 26 | `Planner.scala`, `GraphStages.scala`, `RuntimeConfig.scala` |
| Region cleanup (ruling 9a): B02-3, B02-4, B02-8, B04-3, B04-4, B05-2, B05-3, B05-4, B05-6 | domain, dataset, rag, service, storage, factory, infra | WO 23, 25, 26, 27, 29, 30, 31 | No `us-east-1` default, constant or test value remains in code, tests, config or scripts. `.mcp.json` default removed with aws-api. The spec was changed by the human (ruling 8, verified) |
| B02-6, B02b-3 dataset script input validation | dataset-engineer | WO 29 | `fetch-openalex.sh`, `fetch-crossref.sh`, `test-validate-manifest.sh` (`bash -n` only; human-run validation pending) |
| B05-8 pipeline cost cap and idle termination | infra-engineer | WO 30 | `scripts/run-bounded-pipeline.sh`, example conf (cap $8) |
| B05-7 AwsLive credentials under `aws login` | storage-engineer | WO 25 | `LiveAws.scala`, `LiveAwsSuite.scala` (live suites not run, R1) |
| B03-12 checkpoint and staging cleanup | spark-engineer, storage-engineer | WO 24, WO 25 | `Checkpoints.scala`; `NeptuneLoad.stagedForCleanup` |
| B03b-2 non-converged components | spark-engineer | WO 24 | covered by the B03-1 gate |
| B03b-3 single-partition window | spark-engineer | WO 24 | `SemanticSummaries.scala` topK |
| B02b-7 paid adjudication loss | entity-resolution-engineer | WO 28 | `AdjudicateMain.scala`, `Adjudication.scala` |
| B05-12 hygiene suite skipped non-UTF-8 files | test-engineer | WO 07 | `TestSourceHygieneSuite.scala:77-94` |
| B04b-6 NameFold drift | test-engineer | WO 07 | `NameFoldDriftAdversarialSuite.scala` (drift test; the duplicate code itself remains, rag) |
| B05-13 version-log format | orchestrator | 2026-11-20 | `docs/agent-runs/version-log.md` |
| WO 34 no-write reload (found by WO 32) | storage-engineer | WO 34 | `VectorLoader.scala`, `DynamoDbLoader.scala`; revert-proven tests |

## Carried forward or ruled
Every other finding is in `carry-forward.md` with an owner, a target phase and a reason. This covers B02-5, B02-7, B02b-2/4/5/6/8/9/11, B03-6/7/8/10, B03b-1/4/5/6/7/8/9, B04b-1/2/5, the rag R5 carry-overs, Phase 14 wiring, B05-9/10/11, B22-1 to B22-4, the R4 follow-ups, B16a-2 residual, WO29-R1, WO29-H1, the B02-2 residual, the R5b residual (ruling 11), B03-4 (ruling 5), and B35c-1.

## Check evidence
| Check | When | Covers | Result |
|---|---|---|---|
| baseline | Phase 10 check-04 | — | 1,480 tests, 0 failed, 1 skipped, 304 s |
| hook check (orchestrator stop) | 2026-11-20 00:02 | WO 01 files mid-write | failed at scalafmtCheck (4 files unformatted), 2 s |
| WO 01 narrow | 2026-11-20 | adversarialTests/test | Total 95, Failed 3, Passed 73, Skipped 19, 106 s (as the agent observed) |
| check-01 | 00:13-00:19 | WO 01 | FAILED: 1,528 tests, 1,505 passed, 3 failed, 20 skipped, 308 s |
| check-02 | 00:29-00:35 | WO 09 | FAILED: 1,528, 2 failed (CDATA; intermittent LifecycleSuite 400 after 413), 356 s |
| check-03 | 00:42-00:48 | WO 10 | FAILED: 1,532, 1 failed (CDATA), 377 s |
| check-04 | 01:00-01:06 | WO 11 | **PASSED**: 1,541, 0 failed, 1 skipped, 356 s; marker fresh |
| check-05 | 01:29-01:35 | WO 07 | FAILED as expected: 1,599, 9 failed, 361 s |
| check-06 | 01:46-01:52 | WO 12 | FAILED: 1,605, 4 failed (storage), 392 s |
| check-07 | 01:57-02:03 | WO 13 | **PASSED**: 1,608, 0 failed, 1 skipped, 346 s; marker fresh |
| check-08 | 02:19-02:25 | WO 08 | FAILED as expected: 1,645, 12 failed, 362 s |
| check-09 | 02:42-02:48 | WO 14 | FAILED: 1,662, 3 failed (B02b-1 ×2, B02b-10), 362 s |
| check-10 | 02:56-03:02 | WO 15 | FAILED: 1,668, 1 failed (B02b-10), 363 s |
| check-11 | 03:18-03:24 | WO 17 | FAILED: 1,673, 1 failed (B02b-10), 350 s |
| check-12 | 03:28-03:34 | WO 18 | FAILED as planned: 1,676, 5 failed (ApiExamples ×4, B02b-10), 360 s |
| check-13 | 03:35-03:41 | WO 19 | FAILED: 1,676, 1 failed (B02b-10), 367 s |
| check-14 | 03:55-04:01 | WO 21 | FAILED: 1,682, 1 failed (B02b-10), 363 s |
| check-15 | 04:40-04:45 | WO 23 | FAILED as expected: 1,694, 106 failed (v3.1 downstream), 342 s |
| check-16 | 05:03-05:11 | WO 24 | FAILED as expected: 1,722, 105 failed, 465 s |
| check-17 | 05:37-05:44 | WO 25 | FAILED as expected: 1,737, 20 failed, 409 s |
| check-18 | 05:59-06:06 | WO 26 | FAILED as expected: 1,754, 12 failed, 399 s |
| check-19 | 06:21-06:28 | WO 27 | FAILED as expected: 1,768, 12 failed, 376 s |
| check-20 | 06:46-06:53 | WO 28 | FAILED as expected: 1,784, 22 failed, 381 s |
| check-21 | 06:54-07:01 | WO 33 | FAILED as expected: 1,784, 13 failed, 385 s |
| check-22 | 07:20-07:26 | WO 32 | FAILED: 1,798, 1 failed (WO 34 defect), 382 s |
| **check-23** | 14:36-14:43 | WO 34; all Phase 11 changes | **PASSED: 1,800 tests, 1,799 passed, 0 failed, 1 skipped, 388 s; marker fresh** |
| check-24 | 15:05-15:11 | WO 36 | **PASSED**: 1,807, 0 failed, 1 skipped, 398 s; marker fresh |
| **check-25 (final)** | 15:18-15:25 | WO 37; every Phase 11 change | **PASSED: 1,809 tests, 1,808 passed, 0 failed, 1 skipped, 391 s; marker fresh, no newer source** |

Each check has its `check-NN-evidence.txt` and `check-NN-output.txt` in this directory.
