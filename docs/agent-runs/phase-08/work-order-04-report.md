# Phase 8, work order 04 report (spark-engineer): slice rerun with every canonical work

Transcribed by the orchestrator from the agent's final report (2026-11-18). STATUS: BLOCKED-ON (orchestrator, full sbt check pending).

## Change
- Created `modules/spark/src/test/resources/local-slice-spec-p8.json`: a copy of `local-slice-spec.json` with `summaries.workLimit` 200 → 10000, `outputRoot` `target/spark-graph-p8`, `checkpointDir` `target/spark-graph-p8/_ckpt`. Nonce unchanged (`local-p6-slice-002`); the run ID differs because `summaries.work-limit` is a run parameter. No code, template, or test change (`RunSpec.errors` only requires `workLimit >= 0`).
- `sbt -batch "sparkAnalytics/Test/runMain scholarchain.spark.LocalSliceRun modules/spark/src/test/resources/local-slice-spec-p8.json"`: exit 0, 183 s. `scalafmtCheckAll` passed. `sparkAnalytics/test` not run (no Scala source changed).

## Run
- Run ID `run-038f46c4fec96549c8eff2ff2e90d2d7`; root `target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7`.
- invariantFailureCount 0; referential, path-evidence, and contract-validation errors 0; all four manifests `load-manifest-v3` (also checked by `Export.manifestErrors` before writing).

| Manifest | ID | Entries | Rows | Files |
|---|---|---|---|---|
| NEPTUNE | lm:1c5ef99ddc8800c1cc1b33235ca4a83d | 9 | 129,068 | 36 |
| DYNAMODB | lm:e956dfbd499dceb3b3ed3ddee5b64460 | 8 | 184,161 | 200 |
| S3_VECTORS | lm:fbf734c93b201fdc44207ad9a49afd13 | 5 | 6,039 | 19 |
| S3 | lm:13586c739b03fbe01289299a05bd02b6 | 24 | 348,766 | 311 |

## S3_VECTORS units

| Kind | Rows | Longest text (code points; bound 4096) | subjectIds max | evidenceIds max |
|---|---|---|---|---|
| researcher-profile | 500 | 1,134 | 1 | 9 |
| community | 100 | 410 | 1 | 12 |
| collaboration-path | 8 | 883 | 2 | 15 |
| work | 5,419 | 390 | 1 | 10 (code bound 12) |
| topic | 12 | 206 | 1 | 2 |
| **Total** | **6,039** | | | |

- 2 of 5,421 canonical works have no WORK summary: both have no resolved author (`worksWithoutAuthors` = 2), so no publication-team row. 2 works without a year still render "(year unknown)".
- Only 4 works have topics (12 links); no abstracts, so paper units are short.
- `listLimit` = 5 bounds listed authors, members, works, and topics per summary.

## Notes and risks
- WORK strict decode covered a 500-line sample (`validationSampleSize`); line counts checked in full; other entries decoded in full.
- WORK selection uses an unpartitioned global window (Spark warning); cheap at 5,421 works, would need a partitioned selection at full scale (carry-over, spark-engineer).
- Corpus 6,039 < 10,000: instructor guidance applies.
- 39 tool calls, listed in the agent's report. No refusals.
