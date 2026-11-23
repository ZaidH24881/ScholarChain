# Work order 11: infra-engineer (Terraform prep: T1 to T3, task size, D6, serving env)

Phase 14, Stage A prep, wave 1. Orchestrator, 2026-11-21.
Read first: `common-rules.md`, `prep-interfaces.md` (section 8 binds you), `human-rulings.md` (T1 to T3, D5 to D7, D11, E1 point 3), your `work-order-01-report.md`. Work order 12 (also infra-engineer, scripts only) runs in parallel; do not edit `scripts/**` or `docs/reproduce.md`.

## Task
1. T1: remove `depends_on = [module.workflow]` from module `runtime` (`infra/terraform/main.tf:255`). Check that no real ordering dependency is lost (resource references already carry the needed edges); state each edge you checked.
2. T2: output `loader_security_group_id` = the worker security group id.
3. T3: `query_max_count = 1` in `environments/dev.tfvars`.
4. Task size 512 CPU / 3072 MiB for the query task in dev (variables and validation must allow it) and the ECS service health-check grace period 300 s.
5. D6: drop the tag condition on the EMR PutAutoTerminationPolicy permission, scoped to this account and region's clusters; add the IAM-review note in `infra/terraform/docs/iam-review.md`.
6. Env `SCHOLARCHAIN_SERVING_BACKEND=image-standin` on the query container. `SCHOLARCHAIN_SYNTHESIS_MODEL_ID` stays (D11; work order 05 binds it).
7. `infra/terraform/docs/cost-estimate.md`: the task-size increase (about $0.015/h; compute from the cited Fargate ARM prices) and the new 60-hour projection.
8. `infra/terraform/README.md` and `docs/infra-design.md`: the no-SQS deviation (D4 of the readiness plan: no consumer; async jobs in the query service; loaders as one-off tasks) and the T1 reasoning.

## Checks
`terraform fmt -check -recursive`, `terraform init -backend=false`, `terraform validate`, `trivy config` on `infra/terraform` (triage new findings). No plan (the human runs it). Report the expected plan delta against plan-04: still 173 creates (bootstrap 5, full 168), and the list of addresses whose values change.
