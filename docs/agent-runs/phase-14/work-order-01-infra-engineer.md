# Work order 01: infra-engineer (Phase 14 readiness investigation, read-only)

Owner: infra-engineer. Phase 14, Stage A. Orchestrator, 2026-11-21.

Read first: `docs/agent-runs/phase-14/common-rules.md`, `prompt.md` (P14-R0 to P14-R9), and
`standing-instructions.md`; then `docs/agent-runs/phase-13/carry-forward.md`,
`docs/agent-runs/phase-13/human-gate.md`, `docs/agent-runs/phase-12/carry-forward.md`,
`docs/agent-runs/phase-12/cost-estimate.md` (if present), `docs/reproduce.md`, `scripts/**`,
`infra/terraform/**` (all `*.tf`, `*.tfvars`, README and docs), and
`docs/agent-runs/phase-13/plan-summary-04.txt` and `plan-normalized-04.txt`.

**This work order is read-only. Change no file.** Return your findings as your final report; the
orchestrator assembles `docs/agent-runs/phase-14/readiness-plan.md` from it. Parallel read-only
work orders: 02 storage-engineer (loaders, data, DynamoDB stores), 03 service-engineer (runtime
stores, readiness, entry points).

## Questions (answer each with evidence `path:line`, effort in hours, risk, and the minimal option)

1. **Loader runner (P14-R2 a).** Evaluate a human-run `scripts/load-stores.sh` that calls
   `ecs run-task` on the existing query task definition with command and task-role overrides to the
   existing `<p>-loader-task` role, in the existing private subnets and security group.
   - Does the loader role already have the S3 read, DynamoDB write, S3 Vectors write, and Neptune
     bulk-load permissions the loaders need? List what is missing.
   - Can `run-task` override the task role on a task definition whose execution role and task
     role differ? What `iam:PassRole` is needed, by whom (the human's AccountFullAccessRole
     covers the human; does the ECS service or anything else need it)?
   - Network path: can a task in the query service's security group reach Neptune on 8182? Is there
     an IAM role associated with the Neptune cluster for the bulk loader to read S3, and an S3
     gateway endpoint route for Neptune's subnets?
   - Does the task definition's log configuration, CPU and memory suit a loader run?
   - Compare with alternatives (a separate loader task definition; Step Functions; running from the
     EMR transient cluster). Pick the one with the fewest new resources, and list every Terraform
     change it needs.
   - Sketch the script interface consistent with the Phase 13 script rules (flags, `--env`,
     `--dry-run`, STEP markers, timeouts, exit codes 0-4, CLAUDECODE refusal, approval-record
     binding like `--approval-ref`, run-log path under `~/scholarchain-runs/<phase>/`), and how it
     waits for completion with a bounded timeout and reads the task exit code.
2. **Worker and SQS (P14-R2 d).** The human ruled: no SQS. What SQS, DLQ, worker service, worker
   autoscaling, alarms, or IAM exists in Terraform now (count of resources in plan-04)? Does
   anything else depend on it (alarms, dashboard, outputs, scripts, smoke-test)? What is the
   minimal Terraform change to remove it, or is leaving it at zero cost acceptable? Give the
   resource delta versus plan-04's 173 creates either way.
3. **Query service sizing (P14-R2 c default).** Where are desired count and autoscaling max set?
   What tfvars change pins the query service (and any other service) to desired=1, max=1?
4. **Phase 13 carry-forwards (P14-R2 e), infra part:** P13-3-2 (`sc_on_err` exit status), P13-3-3
   (state-backup paragraphs), P13-3-4 (verify-release-tree header), run logs written to
   `~/scholarchain-runs/<phase>/<utc>-<script>.txt` and collected by `collect-evidence.sh`, the
   pipeline `--approval-ref` binding to a committed approval record, the dry-run WARN-wrap
   cosmetic, the PutAutoTerminationPolicy tag-condition timing risk, and metric-math alarm billing.
   For each: files, effort, whether it needs a factory-engineer change too.
5. **Every Terraform change (P14-R2 f).** List all Terraform changes items 1-3 need, with the
   expected plan delta against plan-04 (add/change/destroy), so the human can explain the approval
   plan against plan-03/04.
6. **Cost and time (P14-R2 g).** From the Phase 12 cost estimate and the Terraform: the expected
   apply duration (Neptune cluster and instance creation), the hourly and daily burn once applied
   (by resource, with the cited price source and which are estimates), the loader run cost, and a
   Neptune stop/start plan: the exact read-only status command and the stop and start commands the
   human would run (`neptune` CLI, us-east-2, cluster id from Terraform outputs), the 7-day
   auto-restart caveat, and what still bills while stopped (storage, NAT, Fargate, API Gateway).
   Project the total from apply to a Tuesday teardown (assume apply on 2026-11-22 morning and
   teardown 2026-11-24 evening, about 60 hours) with and without stopping Neptune when idle,
   against the $20 projection limit and the $24 cap.
7. **Runbook (Stages B to D).** From `docs/reproduce.md` and the scripts, list the exact ordered
   human commands from the committed prep to a passing smoke test: dry runs of deploy and rollback
   from the clean tree, package, plan, approval record, ECR bootstrap plan and
   `deploy.sh --bootstrap-ecr`, the secret puts (names only), the full plan and apply, stabilization,
   digest and task-revision verification, data load, `/readyz`, smoke test. Mark every step whose
   script, flag, or output does not exist yet.

## Report
Your role file's report contract, plus one table per question. No file changes.
