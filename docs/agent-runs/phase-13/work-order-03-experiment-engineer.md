# Work order 03: experiment-engineer (experiment manifest schema and one example, P13-R9)

Owner: experiment-engineer. Phase 13. Orchestrator, 2026-11-21.

Read first: `docs/agent-runs/phase-13/common-rules.md`, `prompt.md` (P13-R9, P13-R3), `human-rulings.md`, and the Phase 15 section of `docs/spec/project-spec.md` (Experiments A to F and their rules).

In Phase 13 you write the manifest contract and one example only. Phase 15 writes the real manifests. infra-engineer (work order 04, running in parallel) writes `scripts/run-experiment.sh` and a shared jq validator against the contract below. Keep the field names, types, and bounds exactly as written. If you find a problem with the contract, do not change it on your own: report it as an open question.

## Deliverables

1. **`experiments/schema/experiment-manifest.schema.json`**: JSON Schema draft 2020-12. Every object sets `additionalProperties: false`, except `parameters`.

| Field | Type and bounds |
|---|---|
| `schema_version` | const `"scholarchain.experiment-manifest/1"` |
| `experiment_id` | string, pattern `^[a-z0-9][a-z0-9-]{2,62}$`; must equal the file name without `.json` |
| `title` | string, 1 to 120 characters |
| `description` | string, 1 to 2000 characters |
| `spec_experiment` | enum `"A"`, `"B"`, `"C"`, `"D"`, `"E"`, `"F"` (the spec experiment it implements) |
| `kind` | enum `"pipeline"`, `"query-load"`, `"retrieval-modes"`, `"embedding-backlog"`, `"failure-recovery"` |
| `env` | const `"dev"` |
| `region` | const `"us-east-2"` |
| `dataset_snapshot` | string, 1 to 200 characters |
| `approval` | either `{ "status": "not-approved" }`, or `{ "status": "approved", "record": "releases/approvals/dev-experiment-<experiment_id>.md" }`, where the record path pattern is `^releases/approvals/dev-experiment-[a-z0-9-]+\.md$` |
| `resource_limits` | object; all fields required, integers unless noted (see below) |
| `cost_estimate_usd` | number, 0 to 8, and not more than `resource_limits.max_cost_usd` (the runner enforces the cross-field rule; state it in the schema description) |
| `parameters` | object; kind-specific; at most 50 properties; values are strings, numbers, booleans, or arrays of those |
| `metrics` | array, 1 to 30 items; each `{ "namespace": string, "metric_name": string, "dimensions": object of string to string, "stat": enum "Average", "Sum", "Maximum", "Minimum", "SampleCount", "p50", "p95", "p99", "period_seconds": integer 60 to 3600 }` |
| `notes` | optional string, at most 4000 characters |

   `resource_limits` fields:
   - `max_duration_minutes`: 1 to 240;
   - `max_emr_instances`: 0 to 4;
   - `max_ecs_tasks`: 0 to 2;
   - `max_concurrency`: 1 to 100;
   - `max_requests`: 0 to 20000;
   - `max_llm_calls`: 0 to 5000;
   - `max_cost_usd`: number, greater than 0 and at most 8 (the per-run cap).

   The approval record itself is human-written. Document its required lines in the schema's `description`:
   - `experiment_id: <id>`
   - `manifest_sha256: <64-hex sha256 of the committed manifest file>`
   - `env: dev`
   - `approved_by: <name>`
   - `approved_utc: <ISO-8601>`
   - `max_cost_usd: <number>`

   The runner checks that the manifest file is committed and unmodified, that the record is committed, and that each line matches.

2. **`experiments/manifests/example-query-load.json`**: one example for spec experiment D.
   - `experiment_id` `"example-query-load"`;
   - `kind` `"query-load"`;
   - approval `{ "status": "not-approved" }`;
   - small limits: concurrency 1, `max_requests` 5, `max_cost_usd` 0.5, `max_duration_minutes` 10, `max_emr_instances` 0, `max_ecs_tasks` 1, `max_llm_calls` 5;
   - plausible `parameters` (for example `"concurrency_levels": [1]` and `"question_set": "smoke"`);
   - metrics for the ECS service CPU and the API Gateway latency in `us-east-2`.
   
   For the dimension values, use the resource names from the Terraform configuration (read `infra/terraform/**`; never read state or plans). The `title` must say that this is an example and is not approved. The runner must refuse it.

3. **`experiments/README.md`** (short): where manifests live, the approval pattern, and the statement that raw results go to `experiments/<experiment_id>/raw/<run-id>/` and are append-only. Phase 15 adds real manifests.

## Checks

- `jq empty` on both JSON files.
- Validate the example against the schema by inline `python3 -c` with the standard library only, **only if** that is possible without third-party modules. Otherwise check each required field and bound by `jq` expressions in separate Bash calls.
- Never execute any script under `scripts/` or `experiments/`.

Report `STATUS: COMPLETE` with the file contents summary and every command with its exit code.
