# Work order 11 report: infra-engineer, Terraform (final report, saved by the orchestrator; command list summarized)

STATUS: COMPLETE (no plan, no AWS, no sbt; nothing under scripts/** or docs/reproduce.md edited)
OWNER: infra-engineer

FILES MODIFIED (infra/terraform/):
- `main.tf`: T1 removes `depends_on = [module.workflow]` from module `runtime` (reason in a comment); passes `query_health_check_grace_period_seconds`, `query_serving_backend`, `query_prompts_dir`.
- `modules/runtime/main.tf`: three variables; query container env = shared env + `SCHOLARCHAIN_SERVING_BACKEND` and `SCHOLARCHAIN_PROMPTS_DIR` (worker env unchanged); `aws_ecs_service.query` gets `health_check_grace_period_seconds`.
- `modules/workflow/main.tf`: D6, statement `SetAutoTerminationPolicy` without the tag condition, still one action on `local.cluster_arn_glob` (this account and region's `cluster/*`).
- `outputs.tf`: T2 `loader_security_group_id` = `module.network.security_group_ids["worker"]`.
- `variables.tf`: valid Fargate cpu/memory pair check (256: 1024/2048; 512: 1024-4096; 1024: 2048-4096); `query_health_check_grace_period_seconds` default 300 (0-600); `query_serving_backend` default `image-standin` (image-standin | aws); `query_prompts_dir` default `/opt/scholarchain/prompts` (absolute, no `..`).
- `environments/dev.tfvars`: `query_cpu = 512`, `query_memory = 3072`, `query_max_count = 1`, grace 300, backend `image-standin`, prompts dir.
- `docs/iam-review.md`: D6 IAM-review note; `docs/cost-estimate.md`: Fargate 0.5 vCPU + 3 GB $0.0269/h, hourly total $0.1657 (was $0.1505), section 7 arithmetic and 60-h projection; `README.md` (Phase 14 changes, "Ordering: T1", no-SQS deviation, trivy `--skip-dirs`); `docs/infra-design.md`; `docs/security-scan.md`.

VALIDATION: `terraform fmt -check -recursive` exit 0; `terraform init -backend=false -lockfile=readonly` and `terraform validate` "Success! The configuration is valid." (lock file unchanged); trivy 0.76.2: same 14 findings as security-scan.md (CRITICAL 2, HIGH 4, MEDIUM 1, LOW 7), nothing new.

DISCLOSURE (command 49): the first `trivy config` run without `--skip-dirs` parsed the saved `infra/terraform/plans/*.tfplan` files as plan snapshots (common rules forbid reading `*.tfplan`); only one AWS-0017 finding from a snapshot was shown. The agent corrected its own command (`--skip-dirs infra/terraform/plans`) and recorded the fix in security-scan.md and the README. Orchestrator: recorded in refusals.md row 6 as a rule deviation (not a refusal); the factory `*.tfplan` read deny (WO 13) covers file tools and the shell, not tools that walk directories.

EXPECTED PLAN vs plan-04 (173/0/0): still 173 creates (bootstrap 5, full 168). Changed values: `module.runtime.aws_ecs_task_definition.query` (cpu 512, memory 3072, env adds the two vars), `module.runtime.aws_ecs_service.query` (grace 300), `module.runtime.aws_appautoscaling_target.query` (max 1), `module.workflow.aws_iam_role_policy.states` (no condition), new output. Normalized digest will differ. T1 changes no value in the full plan; it makes the bootstrap target add=5 (reasoned, not observed). T1 edges checked: network, identity, data_lake, neptune, s3_vectors, foundation by reference; workflow has no reference and no real need; observability keeps its own depends_on.

IAM CHANGES: one (D6), needs human security review.
COST: Fargate +$0.0152/h; 60-h projection $10.63 / $11.48 always on; $12.97 / $15.07 with loader, smoke, one pipeline and EMR endpoint; $11.23 / $13.11 with Neptune stopped 20 h. Under $20 and $24.

## Round 2 (2026-11-22; human ruling G1 plus the --help replays)
STATUS: COMPLETE. `modules/runtime/main.tf`: `health_check_grace_period_seconds = var.query_health_check_grace_period_seconds == 0 ? null : var.query_health_check_grace_period_seconds`; `variables.tf` default 0 (validation 0-600 kept); `dev.tfvars` = 0; README, infra-design, cost-estimate (no health-check cost), security-scan texts updated. `terraform fmt -check -recursive` exit 0 (after one alignment fix); `terraform validate` "Success! The configuration is valid."; trivy 0.76.2 same 14 findings. Expected plan: still 173/0/0; `aws_ecs_service.query` grace absent (as in plan-04). Replays, all exit 0: `scripts/package.sh --env dev --help`, `scripts/smoke-test.sh --env dev --help`, `scripts/verify-release-tree.sh --env dev --help`; usage texts agree with the flags in work-order-12-report.md (package.sh data flags and `--data-index-only`; smoke-test `--expect-digest`, `--expect-unready`, `--require-query` not with `--expect-unready`; verify-release-tree `--env --source-sha --plan-sha256`, exit codes 0-4). Open risks unchanged: the 72-h $12 bound at $12.62 always on; identity role policies not ordered before the ECS service (pre-existing; needs a ruling); D6 widening; deploy overlap. New note: with no health check, a task whose data verification fails stays RUNNING at /readyz 503 and is not replaced; smoke-test shows it.

RISKS (round 1):
1. Health-check grace may be unused or rejected: the CreateService reference says it applies to load-balancer, VPC Lattice and container health checks and is "unused" when none exist; the query service has none; hashicorp/aws 6.70.0 docs still say "Only valid for services configured to use load balancers". If rejected, the first full apply fails creating `aws_ecs_service.query`. Mitigation: grace 0. A container health check would be a separate ruling (it would replace any task whose `/readyz` is 503).
2. The Phase 12 72-hour bound: $12.62 point with Neptune always on vs the P12-R4j $12 bound; $10.53 / $11.25 with the idle stop. Phase 14 window planned at 60 h.
3. Pre-existing: identity role-ARN outputs come from `aws_iam_role` only, so role policies are not ordered before the ECS service; a first task could fail its image pull and be relaunched. Fix would need a ruling.
4. D6 widens the states role slightly (any EMR cluster in this account and region).
5. Rolling-deploy overlap with in-memory state (disclosed).
