# Phase 6, work order 04: report and acceptance (orchestrator record)

## Agent report (summary)

- **Agent:** `domain-engineer`
- **Status:** `BLOCKED-ON` (orchestrator: full `sbt check`)
- **Files created** (in `modules/core/src/main/scala/scholarchain/core/`): `ExportIds.scala`, `ExportEnums.scala`, `AnalyticsRecords.scala`, `LoadManifest.scala`.
- **Tests created:**
  - `ExportFixtures.scala`
  - `ExportContractSuite.scala` (54 tests)
  - 10 frozen wire examples under `modules/core/src/test/resources/wire/`
- **Files modified:**
  - `SchemaVersions.scala`: 10 new `RecordKind` cases, `RecordKind.family`, and `RecordKind.forVersion`.
  - `WireContractSuite.scala`: 10 frozen entries added.
- **Compatibility:** additions only. All 27 existing frozen examples still pass byte for byte.

## New contracts (schema versions)

| Record | Schema version |
|---|---|
| `ComponentRecord` | `component-v1` |
| `CommunityMembership` | `community-membership-v1` |
| `CommunityRecord` (algorithm, parameters, iterations, converged) | `community-v1` |
| `CrossCommunityEdge` | `cross-community-edge-v1` |
| `ResearcherBridge` (unweighted and weighted participation coefficients kept separate) | `researcher-bridge-v1` |
| `PathResult` | `path-result-v1` |
| `PathHopEvidence`, plus the cross-check `PathEvidence.errors` | `path-hop-v1` |
| `SemanticSummary` (text cap 4096 code points, `contentHash` must equal SHA-256 of the text, at least 1 evidence ID) | `semantic-summary-v1` |
| `CanonicalWork` | `canonical-work-v1` |
| `LoadManifest` with `LoadManifestEntry` and Neptune, DynamoDB and S3 Vectors specs (relative paths only, no physical locations) | `load-manifest-v1` |

- **Enums:**
  - `SummaryKind`
  - `PathStatus`: `FOUND`, `DIFFERENT_COMPONENT`, `NO_PATH_WITHIN_BOUND`, `FRONTIER_CAP`, `ENDPOINT_NOT_IN_WINDOW`
  - `LoadTarget`
  - `FileFormat`: `PARQUET`, `CSV_NEPTUNE_OPENCYPHER` (Neptune manifests only), `JSONL`
  - `GraphElementRole`
- **ID formulas:** `ComponentId`, `CommunityId`, `PathResultId` (`pr:`), `SemanticSummaryId` (`ss:`), `LoadManifestId` (`lm:`), `RunManifestHash`, and `TableContentHash`.

## Agent-reported risks

1. **Spark must change to match the contracts:**
   - rename the path fields;
   - add `pathResultId`;
   - map Spark's `NO_PATH` and `EXHAUSTED` to the core statuses;
   - add the algorithm fields to the community table;
   - add a per-component `ComponentRecord` table.
2. `RunManifestHash` depends on the uPickle encoding of `RunManifest`.
3. Group IDs are unique only per window and run.
4. The known-answer literals were computed with the project's own functions and were not cross-checked independently.

## Orchestrator full `sbt -batch check` (6:54:18 PM, exit 0, total 334 s)

| Project | Passed | Failed |
|---|---|---|
| core | 524 | 0 |
| entityResolution | 301 | 0 |
| sparkAnalytics | 32 | 0 |
| hadoop | 118 | 0 |
| adversarial | 47 | 0 |
| contracts | 4 | 0 |

- `markTestRun` updated the marker.
- `find modules -newer .claude/.last-test-run` returns nothing.
- Accepted on the test gate.
- Runtime: 197 s → 273 s → 301 s → 334 s.
