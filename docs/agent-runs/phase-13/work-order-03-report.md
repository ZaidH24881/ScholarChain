# Work order 03 report (experiment-engineer), as returned (condensed by the orchestrator; substance unchanged)

STATUS: BLOCKED-ON
BLOCKED-ON OWNER: factory-engineer and human (hook policy on four refused validation commands); orchestrator (whether partial validation is acceptable)

FILES CREATED:
- `experiments/schema/experiment-manifest.schema.json`. JSON Schema draft 2020-12, field for field with the work-order table.
  - `additionalProperties: false` everywhere except `parameters`, which has `maxProperties` 50.
  - `approval` is a `oneOf`: not-approved, or approved with a `record` matching the path pattern.
  - All seven `resource_limits` fields are required.
  - The top-level `description` states the rules the runner enforces: the id equals the file name; estimate ≤ cap; the budget check; the record path equals `releases/approvals/dev-experiment-<experiment_id>.md`; the six approval-record lines; manifest and record committed and unmodified; not-approved is always refused; raw results are append-only.
- `experiments/manifests/example-query-load.json`. Spec experiment D, kind `query-load`.
  - The title begins "EXAMPLE ONLY, NOT APPROVED"; approval is not-approved.
  - Limits as ordered: duration 10, EMR 0, ECS 1, concurrency 1, requests 5, LLM calls 5, `max_cost_usd` 0.5. `cost_estimate_usd` is 0.1, an assumption.
  - Metrics: AWS/ECS CPUUtilization (ClusterName `scholarchain-dev`, ServiceName `scholarchain-dev-query`, from `infra/terraform/locals.tf`), and AWS/ApiGateway Latency p50/p95/p99 (Stage `$default`, placeholder `ApiId` `UNRESOLVED-scholarchain-dev-api-id`).
- `experiments/README.md`.

COMMANDS: 27. `jq empty` on both files passed (exit 0). Passed checks: the top-level key set, the approval equality, and the cost bounds including the cross-field rule.

Python `jsonschema` is importable, but it is third-party, so it was not used.

Four `jq -e` checks were REFUSED by guard-dangerous.sh. They were not retried (control rule 12):
- Cmd 22 (top-level consts, enums, pattern, lengths): "ScholarChain policy BLOCKED this action. Blocked: Shell access to secret material '.env' is denied (.env*, keys, credential stores, Terraform state)." The trigger is the jq path `.env`.
- Cmd 24 (resource_limits types and bounds): "ScholarChain policy BLOCKED this action. Blocked: Executing '$r' is denied: it cannot be resolved to a literal repository path."
- Cmd 26 (parameters types) and Cmd 27 (metrics structure): "ScholarChain policy BLOCKED this action. Blocked: Executing 'experiments/manifests/example-query-load.json' is denied: it is not an approved script location." The likely cause is parentheses in the quoted jq program (known limitation 1).

NOT machine-checked: the top-level consts, enums, pattern, and lengths; `resource_limits` types and bounds; `parameters` types; `metrics` structure.

OPEN QUESTIONS:
1. HTTP API metrics are keyed by `ApiId`, which AWS assigns at create time. The root `outputs.tf` has no `api_id` output; only `api_endpoint` has it, as the host label. Should the runner substitute the placeholder from the Terraform outputs, or should a root `api_id` output be added?
2. Should `namespace`, `metric_name`, and the dimension keys and values have `minLength` 1, and should the dimension count be capped at 30 (the CloudWatch limit)?
3. Does the jq validator mirror the schema's `oneOf` for `approval`? `approved` without `record`, and `not-approved` with an extra `record`, must both be refused.
4. Estimate 0 with cap 0.01 is valid as written.

RISKS: until the refused checks are covered, the example has only been checked by reading it. The placeholder would collect no data if an approved copy kept it.

Cost: $0.00.

## Orchestrator disposition (2026-11-21)
- Refusals: recorded in `refusals.md`. They are known-limitation false positives (limitations 1 and 10, and the secret-path rule on `.env` text). None was retried. No hook change was requested in Phase 13; any loosening is a human and factory-engineer decision for the gate.
- Remaining validation: the example is validated by the shared manifest validator that WO 04 builds into `scripts/check.sh` (step `schema-validation`). That step was ordered in WO 04 before these refusals and runs for every manifest. code-reviewer also checks the example against the schema by reading it. The human is asked at the gate to confirm that this is not a retry of the refused intent (control rule 12).
- Open question 1: the orchestrator's default is that the runner resolves `ApiId` from the Terraform outputs (the host label of `api_endpoint`). A new root output would be a `.tf` change, which Phase 13 does not allow (plan-03 must equal plan-02's resource set). Routed to infra-engineer.
- Open questions 2 and 4: minors. Open question 2 goes to experiment-engineer in the repair round. Open question 4 is accepted as written.
- Open question 3: routed to infra-engineer (the validator must mirror the `oneOf`).
