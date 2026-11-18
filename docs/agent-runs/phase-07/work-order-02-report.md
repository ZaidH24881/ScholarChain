# Phase 7, work order 02 report (domain-engineer), condensed by the orchestrator

STATUS: BLOCKED-ON (orchestrator: full sbt check pending)

## Files
- New: `modules/core/src/main/scala/scholarchain/core/LoadableAttributes.scala`, `modules/core/src/test/scala/scholarchain/core/LoadableAttributesSuite.scala` (14 tests).
- Modified: `LoadManifest.scala` (validator, scaladoc, `LoadManifestEntry.sameLogicalContent`), `SchemaVersions.scala` (`load-manifest-v3`), `src/test/resources/wire/load-manifest.json`, `ExportFixtures.scala`, `ExportContractSuite.scala`, `WireContractSuite.scala` (comment only).

## Tests (agent-observed)
- `sbt -batch fmt core/test`: Passed 562, Failed 0 (scalafmt reformatted 3 core sources).
- `sbt -batch scalafmtCheckAll sparkAnalytics/Test/compile`: success after the last change. Spark tests not run.

## Contract
- `RecordKind.LoadManifest` current and only supported version: `load-manifest-v3` (v2 and v1 rejected). The wire shape is unchanged; `LoadManifestId` does not hash the schema version.
- `WindowKey.of(YearWindow)`: `%04d-%04d` of start and end, for 0 <= start <= end <= 9999; `parse`, `isValid`, `windowError`. Spark SQL: `concat(lpad(startYear,4,'0'),'-',lpad(endYear,4,'0'))`. It keys the bounds, not the name (m5 documented).
- `LoadableType` (Text S, Integer N, Decimal N, Flag BOOL, TextList list, metadata only), `LoadableValue`, `DerivedAttribute` (`windowKey` S, `windowStartYear` I, `windowEndYear` I), `LoadableAttribute(name, loadableType, optional, derived)` with `isKeyEligible` (required, Text or Integer), `LoadWindow[A]` givens for CoauthorEdge, ResearcherMetrics, ComponentRecord, CommunityRecord, CommunityMembership, ResearcherBridge, PathResult, PathHopEvidence, SemanticSummary; `LoadableAttributes.byKind`, `forKind`, `find`, `derivedValues`.
- Validator: DynamoDB keys must be key-eligible attributes of the kind; S3 Vectors key, text, and hash fields must be required strings; metadata fields must be loadable (TextList allowed); DYNAMODB and S3_VECTORS entries must be JSONL; S3 entries may be Parquet or JSONL; manifest window years must lie in 0..9999.
- The table of loadable attributes per kind is in the agent's report (relayed in full to the work order 03 and 04 briefs). Never loadable: `window`, `collaborationSpan`, `bridge`, `provenance`, `algorithmParameters`, lists on non-summary kinds. semantic-summary's derived attributes are optional.

## Risks
- Spark compiles but `ExportJob.scala:253-256` will throw on its own manifests: sort key `window` at `Export.scala:508,517,526,535,552`; `"window"` in `VectorMetadataFields` at `Export.scala:804`; DYNAMODB entries reuse the Parquet export (`ExportJob.scala:230`). `PipelineSuite` (`manifestOf`, line 737) will fail. Owner: spark-engineer.
- Equal-bound windows share a key (m5).
- The 2 KB filterable-metadata limit is not enforced in core; `evidenceIds` could exceed it.

## Commands run
64 tool calls, listed in the agent's report. One was a failed `find ... -name *.scala` (unquoted glob, zsh "no matches found"), corrected by the agent; it was not a hook refusal.
