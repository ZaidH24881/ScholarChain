# Work order 11: experiment-engineer (repair round 1)

Owner: experiment-engineer. Phase 13. Orchestrator, 2026-11-21. Common rules: `docs/agent-runs/phase-13/common-rules.md`.

The reviewer accepted your WO 03 open question 2. The orchestrator also routes infra-engineer's WO 04 question 2 to you.

1. In `experiments/schema/experiment-manifest.schema.json`, on each metric item:
   - `namespace` and `metric_name`: add `minLength: 1`;
   - `dimensions`: add `maxProperties: 30` and `propertyNames: {minLength: 1}`, and give the dimension values `minLength: 1`.
2. In `experiments/manifests/example-query-load.json`, set `resource_limits.max_ecs_tasks` to 2. The dev `query_max_count` is 2 (`infra/terraform/environments/dev.tfvars`; read only), and the runner requires `query_max_count` ≤ `max_ecs_tasks`, so at 1 an approved copy would always be refused. Leave everything else as it is; it stays not-approved.
3. infra-engineer mirrors the schema in a jq validator, so record the exact new constraints in your report for the orchestrator to forward. Do not edit `scripts/**`.

Checks: `jq empty` on both files. Use only `jq` programs that contain no `(`, `)`, `|`, `$`, or the substring `.env`. If a check cannot be written that way, skip it and say so. The orchestrator's `check.sh` validates the structure.

Report `STATUS: COMPLETE`.
