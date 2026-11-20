# Phase 11, work order 23 report (domain-engineer, re-issue): rulings 3, 9 and 10. Archived and summarized by the orchestrator on 2026-11-20. Facts are as the agent reported them.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending). No refusals.
OWNER: domain-engineer

## Contract: load-manifest-v3.1 (ruling 3)
- Current version is `load-manifest-v3.1`. Supported versions are {v3, v3.1}. `RecordKind.family` strips `-vN` and `-vN.M`.
- `LoadManifest` gains two fields: `runId: Option[String]` and `expectedCounts: Option[StoreCounts]`.
  - `StoreCounts(neptune, dynamoDb, s3Vectors)` provides `forTarget`, `mismatches(loaded)` and `ServingStores`, and validates that every count is ≥ 0.
  - An 8-argument `apply` still builds the v3 shape (both new fields None).
  - Constants: `V3`, `V3_1`, `V3_1Fields`.
- Codec rules:
  - v3 with None fields writes the exact v3 wire shape.
  - A v3 document that contains either new key is rejected.
  - v3.1 requires both keys.
- v3.1 validation:
  - `runId` is non-blank and equals `provenance.runId`.
  - Counts are ≥ 0.
  - The count for the manifest's own target equals the sum of its entries' `rowCount`.
- `LoadManifest.runSetErrors(manifests)` checks a run set: every manifest is v3.1, targets are distinct, `runId`, `runManifestHash` and `expectedCounts` agree across the set, and every serving store with an expected count above zero has a manifest.
- New enum `LoadRunStatus` {LOADING, COMPLETE, INCOMPLETE}. `afterLoad(expected, loaded)` returns COMPLETE exactly when there are no mismatches.
- Frozen sample `wire/load-manifest-v3.1.json` is new. The v3 sample is unchanged.
- `LoadManifestId` is unchanged because it does not include the version.

## Configuration (ruling 10). All keys are documented in `scholarchain-reference.conf` and fail fast with the key named.
| Key | Default | Range |
|---|---|---|
| `services.query.max-records` (new; `QueryServiceConfig.maxRecords`) | 100 | [1, 1000] |
| `services.http.read-timeout-ms` (new; `HttpConfig.readTimeoutMs`) | 10000 | [1, `operations.synchronous-deadline-ms`] |
| `storage.aws.api-call-timeout-ms` | 10000 | [1, min(300000, workflow bound)] |
| `storage.aws.connection-timeout-ms`, `socket-timeout-ms` | 10000 | [1, 300000] |
| `storage.retry.max-delay-ms` | 20000 | [base-delay, 60000] |
| `storage.retry.total-deadline-ms` | 120000 | [1, 3600000] (upper bound only; loader) |

- `OperationsConfig.workflowBoundMs` = sync deadline × (max-workflow-retries + 1), which is 45000 with the defaults.
- `RuntimeConfigValidation.requestPathFitErrors(c, llmRequestTimeoutMs, llmKey)` is for the services startup check (WO 27). With the defaults it passes when the LLM timeout is ≤ 35000. The rag default of 60000 fails it, which WO 26 fixes.
- config-version stays at 1. `RuntimeKeys` now has 76 keys.

## Other changes
- B16a-5: `excerptTruncated` Scaladoc reworded.
- Core tests: no `us-east-1` remains. The Bedrock region tests now use us-east-2, and the malformed-region cases stay malformed.

## Tests
- New `LoadManifestV31Suite` (19 tests).
- RuntimeConfigSuite gains 7 ruling-10 tests.
- Updates to WireContractSuite (a v3.1 frozen case; the bump-detector regex now accepts a minor suffix), ExportFixtures and ExportContractSuite.
- LogicalTableHashSuite: its parity subject moved to the v3.1 manifest, because v3 omits the new keys by design.
- The adversarial ConfigOmission "21. B02b-10" test now passes and was not edited.

## Results
| Run | Result |
|---|---|
| `core/test` | 623/623 |
| `Test/compile` | success (all modules compile) |
| ConfigOmissionAdversarialSuite | 9/9 |
| `scalafmtCheckAll` | success (after `core/scalafmtAll`, a shell-side write) |

## Downstream impact (expected; fixed by later work orders)
Manifests built with the 8-argument constructor plus `schemaVersion = current` (now v3.1) fail validation:
- spark `Export.scala` and `PipelineSuite` (WO 24)
- storage `Fixtures.scala` and the loader suites (WO 25)
- rag `RagTestSupport.scala` (WO 26)
- `tests/adversarial` `StorageFailureAdversarialSuite` (WO 32)

Full checks run before those work orders will show these failures.

## Risks
- A v3.1 manifest built with the 8-argument apply encodes null fields. Validation catches this; decoding alone does not.
- `max-records` (100) is not checked against `async-queue-capacity`. That is service-engineer's decision in WO 27.
- Lowering `synchronous-deadline-ms` below 10000 now fails config loading.
