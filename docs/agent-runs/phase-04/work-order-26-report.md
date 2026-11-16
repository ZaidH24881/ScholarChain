# Phase 4 work order 26: infra-engineer report (summary recorded by orchestrator)

STATUS: COMPLETE (authoring only). No Bash, no refusals, script never executed. `bash -n`, shellcheck, and a security scan not run.

## Changes (`scripts/run-bounded-pipeline.sh`; example conf comment lines 20-24)
- Label: default `smoke-<env>-<UTC yyyymmddThhmmssZ>-<git sha 12>`; `--label` must match `^[A-Za-z0-9._-]{1,128}$` and must not look like `run-<32 hex>`. `--run-id run-<32 hex>` stays as an explicit rerun override, exclusive with `--label`; it becomes the index label and a `RunId` tag, the preflight also refuses an existing `run_id=<id>/`, and the post-run check fails if the recorded ID differs. Random ID generation removed (`od` no longer required; `date` now always required).
- Staging: `_staging/label=<label>/dataset_snapshot=<tag>/job/<jar>` and `.../input/<source>/<file>`, conditional puts, never overwrite or delete. The derived ID depends on staging URIs (full input URIs recorded).
- Preflight (read-only): refuse if any object under `_run-index/label=<label>/` or `_staging/label=<label>/`.
- Post-run (read-only): list `_run-index/label=<label>/`; more than one entry fails; exactly one must match `run_id=run-<32 hex>/dataset_snapshot=<tag>.json` and its body must contain the ID; none falls back to the single `RUN_ID=` line in stdout.gz, else fails. Prints `RESULT run-id <id>` and a label/source/prefix line. Fetches `_run-manifest.json` (warns if it does not contain the 12-char SHA), `_run-summary.json`, checks `j07-export/` under the derived prefix.
- Cluster name `<project>-<env>-bounded-hadoop-<label>`; tag `RunLabel` replaces `RunId` (added only for `--run-id`); `GitSha` kept.
- New success conditions (for human confirmation): exit 0 also requires `_run-manifest.json` present and the run ID taken from the index; a stdout fallback is reported "not proven" and exits 1.

## Changed line ranges (for `bash -n`)
17-53, 141-142, 185-190, 319, 333, 347-349, 379-386, 567, 626-676, 712-717, 743, 773-777, 787-801, 891-969, 996-1002.

## Risks
Syntax unverified; two invocations in the same second from the same commit share a label (the conditional jar put makes one fail before any cluster); stdout fallback can lag; step numbers unchanged; parts of the file not re-read after editing (unedited).
