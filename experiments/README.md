# Experiments

Owner: `experiment-engineer`.

## Layout

- `schema/experiment-manifest.schema.json`: the manifest contract (JSON Schema draft 2020-12, `schema_version` `scholarchain.experiment-manifest/1`). Its top-level `description` lists the rules that the runner enforces beyond the schema.
- `manifests/<experiment_id>.json`: one manifest per experiment. The file name without `.json` must equal `experiment_id`. Phase 13 ships only `manifests/example-query-load.json`, an example for spec experiment D that is marked not approved, and the runner must refuse it. Phase 15 adds the real manifests for experiments A to F.
- `<experiment_id>/raw/<run-id>/`: raw results of one run. Raw results are append-only: they are never edited or overwritten, and a rerun gets a new `<run-id>` directory. Failed runs are kept and reported.
- Derived tables and plots are produced by scripts from the raw data, so they can be regenerated.

## Running

Only the human runs `scripts/run-experiment.sh --env dev`, outside Claude Code. `experiment-engineer` prepares the exact command and later derives results from the recorded raw data. The runner executes only manifests under `experiments/manifests/` that are approved, within their resource limits, the 8 USD per-run cap, and the remaining budget in the cost ledger.

## Approval pattern

A manifest is runnable only when it says

```json
"approval": { "status": "approved", "record": "releases/approvals/dev-experiment-<experiment_id>.md" }
```

and that record is committed. The human writes the record (agents never write `releases/approvals/**`). It must contain these lines:

```text
experiment_id: <id>
manifest_sha256: <64-hex sha256 of the committed manifest file>
env: dev
approved_by: <name>
approved_utc: <ISO-8601>
max_cost_usd: <number>
```

The runner refuses unless the manifest file is committed and unmodified, the record is committed, and each line matches the manifest. Any change to an approved manifest changes its sha256 and needs a new approval.
