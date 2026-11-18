# Phase 7, work order 03 report (spark-engineer), condensed by the orchestrator

STATUS: BLOCKED-ON (orchestrator: full sbt check pending)

## Files (all under `modules/spark/src`)
- `main/.../Export.scala`: `LoadDir`, `WindowSortKey` (= `DerivedAttribute.Key.attributeName`), `summaryDir`, `loadPath`; five sort keys now `windowKey`; DynamoDB specs removed from `nodes/researchers` and `nodes/works`; new `VectorMetadataFields`; scaladoc for v3 and JSONL.
- `main/.../ExportWriter.scala`: `jsonLines` writer, `sampleLines`, `JsonOptions`; `stats` counts JSONL lines.
- `main/.../ExportJob.scala`: writes the JSONL copies, points DYNAMODB and S3_VECTORS entries at them, load-ready checks (line count = Parquet rows; strict decode and validation of the first `validationSampleSize` = 500 lines), summary section `export.loadReadyJsonLines`.
- `main/.../ContractRows.scala`: `decodeLine[A]`, `jsonLineByFamily` for the 9 loadable kinds.
- `test/.../PipelineSuite.scala`: one new test, key and metadata assertions, table count 35 to 48.
- `sparkAnalytics/scalafmtAll` reformatted 4 files (not recorded by the stop hook).

## Tests (agent-observed)
- Final `sbt -batch sparkAnalytics/test`: 57 passed, 0 failed, **140 s** (PipelineSuite 103.5 s; GraphAlgorithmsSuite 16.3 s). Over the about-125 s target (Phase 6: 119 s). The cost is 13 JSONL writes, done twice because the re-run test runs the pipeline again. No parallelism added.
- `scalafmtCheckAll` passed after the last edit.

## Slice run `run-31aba07506103c065d031c07c3fd29ed` into `target/spark-graph-p7a/` (213 s, exit 0)
- invariantFailureCount 0; all four manifests valid `load-manifest-v3`; load-ready checks 0 errors, lines = Parquet rows in all 13 tables.

| Manifest | Entries | Rows | Files |
|---|---|---|---|
| NEPTUNE | 9 | 129,068 | 36 |
| DYNAMODB | 8 | 184,161 | 200 |
| S3_VECTORS | 5 | 820 | 19 |
| S3 | 24 | 343,547 | 311 |

- **Logical hash equals the S3 Parquet table's: 13 of 13.** Four hashes also match the Phase 6 r04a S3 manifest.

## For storage
- Paths relative to `<runRoot>/export/`: `load/dynamodb/<logicalTable>/` and `load/s3-vectors/<kind lower-case, _ to ->/`. Windowed tables use `windowName=<name>/` directories with `partitionColumns = ["windowName"]`.
- Read only `part-*.json` files (uncompressed, UTF-8, `\n`); `_SUCCESS` is present.
- Writer options: `ignoreNullFields=false` (None is explicit `null`), `compression=none`, `lineSep=\n`.
- `windowKey`, `windowStartYear`, `windowEndYear` are not in the line; derive them with `LoadableAttributes.derivedValues`.
- DynamoDB keys: coauthor-edges `edgeId`; researcher-metrics, components, communities, community-membership, researcher-bridges `<id>` + `windowKey`; path-results `pathResultId`; path-hops `pathResultId` + `hopIndex`.
- S3 Vectors: key `summaryId`, text `text`, hash `contentHash`, metadata `summaryKind`, `subjectIds`, `windowKey`, `windowStartYear`, `windowEndYear`, `templateVersion` (no `evidenceIds`).

## Assumptions and risks
1. `nodes/researchers` and `nodes/works` were removed from the DYNAMODB manifest, because core gives CanonicalResearcher and CanonicalWork no loadable attributes. They stay in the S3 manifest.
2. JSONL keeps `windowName` partition directories.
3. The JSONL logical hash is reused from the Parquet table; the tests recompute it from the decoded lines.
4. JSONL file-byte stability across processes was not verified; part-file names carry a per-write UUID.

## Commands run
52 tool calls, listed in the agent's report. Step 50 was the agent's own malformed `rg -c` (exit 2), not a hook refusal. The slice run was moved to the background by the harness after 180 s and finished with `[success] Total time: 213 s`.
