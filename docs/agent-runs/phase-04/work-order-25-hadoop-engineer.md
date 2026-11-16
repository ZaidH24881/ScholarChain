# Phase 4 work order 25: hadoop-engineer (persist the run manifest; final repair round)

Owner: hadoop-engineer. Territory: `modules/hadoop/**`. Follow `work-order-17-route.md` for every tool call (Read, Grep, Glob for reading and searching; Write and Edit for files; Bash only for narrow sbt tasks, foreground, timeout 600000, one suite per command, no pipes, redirects, or background; no full `sbt check`; stop on any refusal).

## Finding being repaired (`work-order-24-report.md`, major 1)
`resolveRunId` (HadoopPipeline.scala:181) uses a valid run ID label as given, so the run manifest is never built on that path; `RunSummary` (:402-430) never writes it; `_run-summary.json` has no commit, policy, or manifest fields. The smoke script currently passes a random run ID, so S3 output cannot be traced to its code.

## Ruling (rulings-12 item 1)
1. **Always build and write the full run manifest beside the output**, whether the run ID was derived from the manifest or given: commit, dirty flag, ER key-set and feature-set versions, hadoop code version, record policy version, every `hadoop.*` configuration value, snapshots, inputs, label, and how the run ID was obtained (`derived` or `given`). Write it as a versioned file at the run root, for example `<run root>/_run-manifest.json`, written once, before any job output, and never overwritten (refuse if it exists, consistent with existing-output refusal).
2. **Record the commit in `_run-summary.json`** (at least `build.git-commit` and `build.git-dirty`, plus the record policy version and the run-ID source).
3. **Make the derived run ID discoverable by the smoke script without a random ID.** infra-engineer will change the script to pass a label and to record the derived run ID (work order 26). Provide a documented mechanism, for example a greppable stdout line from `HadoopPipelineMain` (`RUN_ID=<id>`) and/or a small pointer file at a fixed location under `--output-root` named by the label, and state exactly what the script should read. Keep `HadoopPipelineMain`'s existing arguments and the output layout unchanged; if you must add an argument, say so explicitly.
4. **Tests for both paths:** a label-derived run and a given-run-ID run each write the manifest and the summary with the commit; the given path records `given`, the derived path records `derived` and its ID equals the manifest derivation; the manifest is not overwritten on a rerun; the discovery mechanism returns the run ID actually used.

## Scope
Only this major. Everything else from review 24 is a carry-over (rulings-12).

## Verification
Narrow sbt tasks only, for example `sbt -batch "hadoop/testOnly scholarchain.hadoop.<Suite>"` per suite touched, `sbt -batch "hadoop/testOnly scholarchain.hadoop.PipelineIntegrationSuite"`, and `sbt -batch hadoop/scalafmtCheck hadoop/Test/scalafmtCheck`. The orchestrator runs the full check and the local bounded pipeline.

## Report
Your report contract, plus the manifest file name, schema version and fields, the summary fields added, and the exact discovery mechanism for the smoke script.
