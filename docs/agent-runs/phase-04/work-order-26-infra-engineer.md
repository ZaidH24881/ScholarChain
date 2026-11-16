# Phase 4 work order 26: infra-engineer (smoke script passes a label and records the derived run ID; final repair round)

Owner: infra-engineer. Territory: `scripts/**`. Follow `work-order-17-route.md` for every tool call. You need no Bash. Never execute the script.

## Ruling (rulings-12 item 1)
Change the smoke script to pass a label instead of a random run ID, and to record the derived run ID.

## Contract from hadoop-engineer (work order 25; read `work-order-25-report.md`)
- `HadoopPipelineMain --run-id <label>`: a label that is not `run-<32 hex>` is turned into a run ID derived from the full run manifest (commit, dirty flag, versions, config, snapshots, recorded inputs, label). Arguments are unchanged.
- Before the first job it writes, write-once: `<output-root>/_run-index/label=<escaped label>/run_id=<runId>/dataset_snapshot=<tag>.json` (schema `hadoop-run-index-v1`; fields include `runId`, `runRoot`, `runManifest`, `build.git-commit`, `build.git-dirty`), and `<run root>/_run-manifest.json`. After the jobs: `<run root>/_run-summary.json` (`hadoop-run-summary-v2`, with commit and dirty flag).
- It also prints `RUN_ID=`, `RUN_ID_SOURCE=`, `RUN_ROOT=`, `RUN_MANIFEST=`, `RUN_INDEX=` lines on stdout before the first job (step logs may lag).
- Label escape: `A-Z a-z 0-9 . _ -` unchanged; other UTF-8 bytes become `~XX`. Use only those characters in generated labels so no escaping is needed.

## Required changes
1. Generate (or accept via `--label`) a label made only of `A-Z a-z 0-9 . _ -`, unique per invocation and traceable (for example `smoke-<env>-<UTC yyyymmddThhmmssZ>-<short git sha>`). `--run-id` with a `run-<32 hex>` value may stay as an explicit override for reruns; say how it is handled. Remove the random run ID.
2. Stage the jar and inputs under a **label-based** prefix that does not depend on the run ID (hadoop-engineer's risk 1: staging under the derived ID is circular). Keep never-overwrite and never-delete. Note that the derived ID depends on the staging URIs, because recorded inputs are full URIs.
3. Preflight: refuse if `_run-index/label=<label>/` already has any object, and if the staging prefix exists. Read-only listing only.
4. After the step: read the derived run ID from the single index object under `_run-index/label=<label>/` (fall back to the `RUN_ID=` stdout line only if the index is missing), print it as a greppable `RESULT run-id <id>` line, and use it for the post-run checks (`_run-manifest.json`, `_run-summary.json`, `j07-export/`). Fail clearly if there is not exactly one index entry.
5. The cluster name and tags currently use the run ID; use the label (and the Git SHA) instead, since the run ID is not known before the step. Record both label and derived run ID in the final output.
6. Update usage text, the header comment, the approval checklist, and the example config if any key changes. Keep every other behavior and bound unchanged. Use only constructs already present in the script; list changed line ranges so the human can re-run `bash -n`.

## Report
Your report contract, plus: the label format, the staging prefix layout, the preflight and post-run steps for the run ID, the changed line ranges, and anything the human must re-check.
