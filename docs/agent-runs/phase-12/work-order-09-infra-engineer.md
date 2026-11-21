# Phase 12, work order 09: repair round 1 for review WO 08 (B08-1 to B08-8, B08-11, the Neptune alarm)

Owner: `infra-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `review-report.md` and `human-rulings-03.md` (binding).
Territory: `infra/terraform/**` and `scripts/**`. factory-engineer runs WO 10 in parallel on `docs/agents.md` and `.claude/**`; do not touch those files.

## Read first
- `docs/agent-runs/phase-12/common-rules.md` (binding: no pipes, no compound commands, no `head`/`tail`, plain-word `rg -F` only, never execute a script)
- `docs/agent-runs/phase-12/review-report.md`
- `docs/agent-runs/phase-12/human-rulings-03.md`
- `docs/agent-runs/phase-12/plan-summary-01.txt` (plan-01: add=172, and it already includes `neptune_cpu_sustained[0]`)

## Required
1. **B08-1.**
   - Add the variable `deployment_trusted_role_arns` (list of strings; no default, or an empty default that makes the plan fail). Validate each entry with `^arn:aws:iam::[0-9]{12}:role/.+$`, and refuse any value containing `:root` or `*`. The deployment role trusts exactly these ARNs.
   - plan.sh resolves the human's role ARN read-only:
     1. take the role name from `sts get-caller-identity` (`assumed-role/<name>/...`);
     2. run `iam get-role --role-name <name> --query Role.Arn` to get the ARN with its path;
     3. print it, and pass `-var 'deployment_trusted_role_arns=["<arn>"]'`.
   - An explicit `--deployment-trust-role-arn <arn>` flag overrides the lookup.
   - deploy.sh and rollback.sh: wherever they build or check a plan, the same variable must be part of the approved plan. Do not re-plan.
   - In `iam-review.md` and `README.md`, say the role is reserved for Phase 14 automation and unused by the current scripts. Remove the claim that the deploy scripts use it.
2. **B08-2.**
   - Decouple the loader role from the queue. Create a loader role now, always, with ECS-task trust (`ecs-tasks.amazonaws.com`, conditioned on `aws:SourceAccount` and an `aws:SourceArn` pattern for task definitions in this account and region, if supported). Attach it to no service.
   - It carries the existing loader policy: the DynamoDB writes on the named analytics tables and the registry, ledger and link-cache tables, `PutVectors` on the 5 named indexes, `StartLoaderJob` and the related Neptune loader actions, and S3 get/list on the export prefixes.
   - The gated worker uses this role when it is enabled. Do not duplicate it.
   - Separation stays intact: the loader role has no runtime routes, no secrets, and no ECS, ECR or IAM actions. The runtime role has no loader actions.
   - Update `iam-review.md` (who assumes it, actions, resources) and `infra-design.md` 3.1.
3. **B08-3.** Implement the orchestrator default in `human-rulings-03.md`.
   - plan.sh records the Git SHA in the summary. Its default out-dir is derived, not hardcoded to phase-12 (for example, require `--out-dir`, or derive it from a `--phase` flag; document it).
   - deploy.sh and rollback.sh accept HEAD equal to the plan's SHA, or a descendant whose diff from it (`git diff --name-only <sha> HEAD`) and whose untracked files are all under `docs/agent-runs/`. Anything else is refused.
   - The image is built from the plan's SHA, not from HEAD. Use `git worktree`, or `git archive` into a temporary directory. Never build the image from uncommitted files.
   - Update the README runbook.
4. **B08-4.** Add `s3:GetObject` on the same `<b>-reports/reports/*` resource to query-task. Update `iam-review.md`.
5. **Neptune alarm (rulings-03).** Retune the existing Neptune CPU alarm to above 80% for 30 minutes (period 300, 6 of 6). Remove the count-gated `neptune_cpu_sustained`. Update the alarm budget comments and the docs: dev 6 + 2 = 8 alarms, with the worker 10.
6. **B08-5.** In smoke-test.sh, refuse only the paid `POST /v1/query` step when CLAUDECODE is set (`STEP query FAIL ...` or a clearly marked skip with a non-zero flag; choose one and document it). The read-only checks stay agent-runnable.
7. **B08-6.**
   - In the state machine CheckInput, validate that every step item has `Name` and `HadoopJarStep` (and `HadoopJarStep.Jar`) before CreateCluster. A Map/Pass pattern or a bounded check of the allowed step count both work; use whatever Step Functions supports.
   - Document any remaining uncaught path in `infra-design.md` 3.2.
   - Also verify through aws-docs whether RunJobFlow with an auto-termination policy and managed scaling needs `elasticmapreduce:PutAutoTerminationPolicy` and `PutManagedScalingPolicy` on the states role. Add them, scoped to clusters in this account and region, only if the docs say they are needed, and cite the doc.
8. **B08-7.**
   - In cleanup.sh's verify step, add REMAINING checks filtered by the project name prefix: DynamoDB tables, the ECR repository and images, Cloud Map namespaces, CloudWatch alarms, dashboards and log groups, HTTP APIs and VPC links, and state machines.
   - Set `force_destroy = local.force_destroy` (or the module's cleanup-mode variable) on the Cloud Map service.
9. **B08-8.** README: the human applies Terraform through the human-run deploy.sh. Agents prepare and verify (rulings-02 item 1).
10. **B08-11.** Run `chmod +x` on `scripts/check.sh`, `cleanup.sh`, `deploy.sh`, `package.sh`, `plan.sh`, `rollback.sh`, `run-bounded-pipeline.sh`, and `smoke-test.sh`, one file per command, with a literal path each. Not `scripts/lib/common.sh`. If the hook refuses `chmod` on any script (for example `cleanup.sh`), report it verbatim and do not retry; the human will set that bit.
11. Run and report the exact output:
    - `terraform fmt -check -recursive infra/terraform`
    - `terraform -chdir=infra/terraform validate -no-color`. If validation needs the new variable, state how plan.sh supplies it.
    - `trivy config --tf-vars infra/terraform/environments/dev.tfvars infra/terraform`; update `security-scan.md`.
    - `bash -n` and `shellcheck -x` on every script, one call each.
    - `ls -l scripts` (modes).
    
    Give the expected plan-02 counts by resource address delta against plan-01: +loader role and policy, −neptune_cpu_sustained, and anything else.

## Report
Use your role's report contract, with a table of each finding id and what was done.
