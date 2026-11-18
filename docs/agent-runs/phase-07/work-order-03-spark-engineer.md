# Phase 7, work order 03: loader-ready DynamoDB and S3 Vectors exports under load-manifest-v3 (Phase 6 carry-over m4, Spark half)

Owner: `spark-engineer`
Issued by: orchestrator, 2026-11-17
Territory: `modules/spark/**` only.

## Standing instructions (Phase 7)

Read `docs/agent-runs/phase-07/standing-instructions.md` first. In short:
- Reading: Read, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple literal patterns: no backslashes, parentheses, `$`, `>`). No pipes, no redirects.
- Bash: only narrow sbt tasks, run bare in the foreground with timeout 600000 (for example `sbt -batch "sparkAnalytics/testOnly scholarchain.spark.PipelineSuite"`, `sbt -batch sparkAnalytics/test`, `sbt -batch scalafmtCheckAll`), plus the one slice run below. **Never the full `sbt check`.** One sbt at a time; never two JVMs at once. **No process tools** (`ps`, `jstack`, `kill`). If a run hangs, stop and report it instead.
- Edits: Write or Edit only, never a shell command (no `sed -i`, no inline interpreter edits).
- Do not pipe sbt output.
- The Mac has 8 GB of RAM: keep heaps as they are, no parallelism.
- Spark rules from `CLAUDE.md`: DataFrame and Java APIs only; no `spark.implicits`, Scala UDFs, encoders, RDD transforms, GraphX.
- A refusal ends that line of work; report it verbatim and do not retry it in another form.
- Do not commit.

## Background

Work order 02 (`docs/agent-runs/phase-07/work-order-02-report.md`) changed the core contract:
- `load-manifest-v3` is the only supported manifest version.
- `DYNAMODB` and `S3_VECTORS` entries must have format `JSONL`. `S3` entries may stay Parquet.
- DynamoDB keys must be key-eligible loadable attributes (required, Text or Integer) of the record kind: own scalar fields, or the derived `windowKey` (`WindowKey.of(window)`, Spark SQL `concat(lpad(startYear,4,'0'),'-',lpad(endYear,4,'0'))`), `windowStartYear`, `windowEndYear`. See `modules/core/src/main/scala/scholarchain/core/LoadableAttributes.scala`.
- S3 Vectors metadata fields must be loadable attributes of `SemanticSummary` (`subjectIds` as a string list is allowed; `window` and `provenance` are not).

Spark compiles, but `ExportJob` now rejects its own manifests (`ExportJob.scala:253-256`): sort key `window` at `Export.scala:508,517,526,535,552`, `"window"` in `Export.VectorMetadataFields` (`Export.scala:804`), and DYNAMODB/S3_VECTORS entries reusing the Parquet export (`ExportJob.scala:230`). `PipelineSuite` will fail.

Why JSONL: the storage loaders (Phase 7, `modules/storage`) are plain JVM code without Parquet or Spark. They read each line with the core `ReadWriter` of the record kind, which uses `@allowUnknownKeys(false)`.

## Required change

1. **Loader-ready JSON Lines.** For every table in the `DYNAMODB` and `S3_VECTORS` manifests, write the rows as JSON Lines under a separate prefix of the export root, for example `load/dynamodb/<logical-table>/` and `load/s3-vectors/<summary-kind>/`. The `S3` manifest keeps its Parquet tables and paths unchanged. Requirements:
   - each line is exactly the core JSON of one record, so `upickle.default.read[<Record>](line)` succeeds under strict decoding: no extra columns (no `windowName` inside the record; it may stay a Hive partition directory), the core field names, enum wire strings, and the core encoding of optional fields and nested structs (`window`, `provenance`). Check Spark's JSON writer options (for example null fields) against what core's `ReadWriter` expects, and say what you chose;
   - deterministic file layout for a given run; report the file counts;
   - the entry's `logicalContentHash` is computed over the same rows as the corresponding Parquet table, so for a table that is in both the `S3` and the `DYNAMODB` (or `S3_VECTORS`) manifest the two logical hashes are **equal**. Do not invent a second hashing path if the existing one can be reused.
2. **Keys.** Replace the sort key `window` with `windowKey` in the five DynamoDB entries (`researcher-metrics`, `components`, `communities`, `community-membership`, `researcher-bridges`). `path-hops` keeps `hopIndex`; the unwindowed tables keep their partition keys. `windowKey` is a derived attribute: the loader computes it from `window`, so it is **not** written into the JSON line.
3. **Vector metadata.** Set `Export.VectorMetadataFields` to `summaryKind`, `subjectIds`, `windowKey`, `windowStartYear`, `windowEndYear`, `templateVersion`. Leave out `evidenceIds`: it can exceed the 2 KB filterable-metadata limit per vector (`docs/agent-runs/phase-07/service-limits.md`); the loader keeps evidence in ordinary S3 behind a pointer.
4. **Manifests.** All four manifests are `load-manifest-v3` and pass `Export.manifestErrors` (core validation).
5. **Tests (small, existing fixture, no new heavy Spark work).**
   - Every JSONL line of every DYNAMODB and S3_VECTORS entry of the fixture run decodes with the core `ReadWriter` of its record kind and passes that record's validator, and the decoded row count equals `rowCount`.
   - For each such table, its logical hash equals the logical hash of the S3-manifest Parquet table of the same rows.
   - The DynamoDB sort keys and vector metadata fields are the ones above.
   - Budget: `sparkAnalytics/test` was 119 s at the end of Phase 6. Keep it at most about 125 s; report the time. If you cannot, stop and report rather than adding parallelism.
6. **One slice run** with the existing run manifest (`run-31aba07506103c065d031c07c3fd29ed` inputs; see `docs/agent-runs/phase-06/phase-06-status.md`) into a fresh root `target/spark-graph-p7a/` (the job refuses an existing output directory). Report:
   - the four manifests' entry, row, and file counts;
   - that every manifest validates;
   - for each DYNAMODB and S3_VECTORS table, whether its logical hash equals the S3 Parquet table's logical hash.
   A second cross-process run is not needed.

## Done criteria

- `sbt -batch sparkAnalytics/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`. Give the exact JSONL paths, the JSON writer options, and the manifest summaries, which the storage work order will cite. `COMMANDS RUN` lists every tool call.
