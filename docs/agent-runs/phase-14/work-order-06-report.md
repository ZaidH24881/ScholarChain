# Work order 06 report: spark-engineer (final report, saved by the orchestrator; command list summarized, commands verbatim)

STATUS: COMPLETE (read-only; no file changed; no sbt, Spark, AWS, network, or paid call; no refusals)
OWNER: spark-engineer

COMMANDS RUN: 45 read-only steps (Read, rg -F, ls, find, git log, git diff, shasum). Calls 31 and 40 used patterns outside the plain-word rule (`#`, `=`, quotes, `>`); neither was refused.

Read-only input checks done:
- `target/er-decisions/slice-er-v3-adjv2/_decision-manifest.json` sha256 85b0e104185389a88901382d2189a2c34ac6e46f8e5ba2d9788a4622e2c758c7 = the value in the p8 run manifest (_run-manifest.json:654).
- Hadoop `_run-manifest.json` sha256 1432e89256a5806e0f312d2fb7695d79d304d9b5c270ffe57ee311b308ad774b = _run-manifest.json:656.
- p8 build identity `build.git-commit: unknown`, `build.git-dirty: true` (_run-manifest.json:610-611).
- `target/spark-graph-p14` does not exist.

## 1. Human command (from /Users/zaidhaidry/ScholarChain, outside Claude Code)
Preconditions: JDK 17; no other JVM (no sbt, Metals, IntelliJ sbt server, docker build); never writes target/spark-graph-p8.

Step A (optional, record p8 hashes):
```
shasum -a 256 target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7/_run-manifest.json target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7/export/manifests/*.json
```
Step B (regeneration):
```
sbt -J-Xmx2g -batch "sparkAnalytics/Test/runMain scholarchain.spark.LocalSliceRun target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7/_run-manifest.json --output-root target/spark-graph-p14 --compare-to target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7" 2>&1 | tee docs/agent-runs/phase-14/human-d2-regeneration.txt
```
- Passing the p8 run manifest makes `SparkGraphJob.loadSpec` reuse its spec and recorded runId (SparkGraphJob.scala:83-88); `run` recomputes the run ID and stops before writing anything if it differs: "recomputed run ID <x> differs from the manifest's run-038f...: inputs, config, or build changed" (SparkGraphJob.scala:127-132).
- `--output-root` is not a run parameter; checkpoints go to `target/spark-graph-p14/_ckpt` (LocalSliceRun.scala:66-75, 92-99). `--compare-to` reads only p8's `_run-summary.json` and writes `_reproducibility.json` (LocalSliceRun.scala:114-161).
- Memory: sbt `-J-Xmx2g` plus a forked test JVM with `-Xmx2g` (build.sbt:238-246), about 4 GB heap; nothing else heavy may run.
- Duration about 4-7 min (Spark 183 s in Phase 8, phase-08/work-order-04-report.md:7).
- Success lines: `SPARK_GRAPH_RUN runId=run-038f46c4fec96549c8eff2ff2e90d2d7`, `SPARK_GRAPH_OUTPUT .../target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7`, `SPARK_GRAPH_COMPARE tables=... logicalMatches=...`. Failure: `SPARK_GRAPH_FAILED ...` (incl. `RunNotLoadable`, no load manifest written; SparkGraphJob.scala:848-880).
- On "recomputed run ID ... differs": stop and report. The spec form (`... LocalSliceRun modules/spark/src/test/resources/local-slice-spec-p8.json --output-root target/spark-graph-p14`) would make a new run ID without an equality check; not to be run without a ruling.

## 2. Inputs
Spec, nonce `local-p6-slice-002`, job `scholarchain-spark-graph` from the p8 run manifest (= local-slice-spec-p8.json with absolute paths). Hadoop run `run-725dd1e580431baee4b60d47c123bb71` at `target/local-pipeline/run_id=run-725dd1e580431baee4b60d47c123bb71/dataset_snapshot=crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13/` (tables per Inputs.scala:116-125). ER decisions `target/er-decisions/slice-er-v3-adjv2/` (Inputs.scala:128). 70 hashed input files recorded in p8; every byte is part of the run ID.

## 3. Expected run ID: identical, run-038f46c4fec96549c8eff2ff2e90d2d7
`RunId.derive` (core/Ids.scala:362-374) parts unchanged: schema `run-manifest-v1`; code `scholarchain-spark-graph-v3` (RunResolution.scala:18); configVersion `1` (RunResolution.scala:218); nonce; inputs; `RunSpec.parameters` (RunSpec.scala:309-357, unchanged since 5c5cf82) plus 5 `upstream.*` and `build.git-commit` / `build.git-dirty` (`unknown` / `true` under `Test/runMain`, RunResolution.scala:56-77, 204-213; build.sbt:409, 417-419). Not part of the run ID: output root, checkpoint dir, listener timeout, load-manifest schema version. Phase 11 changes only affect outputs (v3.1 manifests with runId and expectedCounts, ordering, checkpoint cleanup, distributed topK with the same selection). Expected runManifestHash `sha256:42b2552309a68e443ca42fd2f9624118c4330b3362acefe17b01fdb349bd51e1`; manifest IDs NEPTUNE `lm:1c5ef99ddc8800c1cc1b33235ca4a83d`, DYNAMODB `lm:e956dfbd499dceb3b3ed3ddee5b64460`, S3_VECTORS `lm:fbf734c93b201fdc44207ad9a49afd13`, S3 `lm:13586c739b03fbe01289299a05bd02b6` (ExportIds.scala:129-135). Analysis, not executed.

## 4. Expected counts and verification (R=target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7)
4 manifests `load-manifest-v3.1`, `runId` as above, `expectedCounts` `{"neptune": 129068, "dynamoDb": 184161, "s3Vectors": 6039}`; Neptune NODE 20,977, EDGE 108,091; `_run-summary.json` `invariantFailureCount` 0, `load.loadable` true; `_reproducibility.json` all `logicalMatch` true.
1. `rg -F -n "SPARK_GRAPH_RUN" docs/agent-runs/phase-14/human-d2-regeneration.txt`
2. `jq -c '{target, schemaVersion, runId, manifestId, expectedCounts}' $R/export/manifests/neptune.json` (and dynamodb.json, s3-vectors.json, s3.json)
3. `jq '[.entries[].rowCount] | add' $R/export/manifests/neptune.json` (129068; dynamodb 184161; s3-vectors 6039)
4. `jq -c '[.entries[] | [.neptune.role, .tableName, .rowCount]]' $R/export/manifests/neptune.json`
5. `jq -c '{invariantFailureCount, load}' $R/_run-summary.json` and `jq -c '.export.expectedCounts' $R/_run-summary.json`
6. `jq -c '{runIdA, runIdB, tables, logicalMatches, logicalMismatches}' $R/_reproducibility.json` (logicalMismatches 0)
7. Repeat Step A; p8 hashes unchanged.

## 5. Paid APIs and network
None (sparkAnalytics depends only on core and Provided spark-sql; local file system; Spark UI disabled). Voyage $0.

## 6. If the run ID differs
`prompts/benchmark/collab-benchmark-v2.json:5` and v1, the spec docs, and `modules/rag/src/test/resources/fixtures/phase8-units.jsonl` (5 times) name it; gold plans and evidence ids would change (rag-engineer; human ruling). The command aborts before writing, so the decision comes before data exists.

## Assumptions and risks
The 68 other input files are byte-identical (enforced). A new Phase 11 invariant could fail (RunNotLoadable; report `invariantFailures`). Memory on 8 GB. Build identity stays "unknown/dirty" by design of the local path.
