# Phase 12, work order 03: Terraform repair round 1 (human rulings Q1 to Q4)

Owner: `infra-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `docs/agent-runs/phase-12/human-rulings.md` (Q1 to Q4), `prompt.md`.
Territory: `infra/terraform/**` only. Work order 04 writes `scripts/**` in parallel, so do not touch `scripts/**`.

## Read first
- `docs/agent-runs/phase-12/common-rules.md` (binding). Also: no pipes, no `head` or `tail` (WO 01 deviated; do not repeat that).
- `docs/agent-runs/phase-12/human-rulings.md` (binding, verbatim)
- `docs/agent-runs/phase-12/work-order-01-report.md`
- Your WO 01 files under `infra/terraform/`

## Required
1. **Q4, environment name.** Rename the course environment to `dev`. Rename `environments/course.tfvars` to `environments/dev.tfvars` (create the new file with Write and delete the old one with `rm`; never delete anything else). Set `environment = "dev"` and update every validation, default, and doc reference. The cleanup-mode semantics stay exactly as they were for course: deletion protection off, skipped final snapshots, `force_destroy` on buckets, 7-day log retention, PITR off, lifecycle expiry for logs and reports. Keep `persistent.tfvars.example` with protection on. In README and docs, say that `dev` is the course (cleanup-mode) environment required by P12-R3, and is named `dev` to match the approved-environment list in `docs/agents.md`.
2. **Q3, runtime writes.** Grant the query-task (runtime) role:
   - conditional `dynamodb:PutItem` and `dynamodb:UpdateItem` on the QuerySessions and EvidenceBundles tables only, with physical names as in the code (`RuntimeTables.scala`);
   - `s3:PutObject` on one named reports prefix only (the oversized-item prefix from `storage-contract.md:134-136`).
   
   Grant no deletes and nothing on other tables. Where IAM can express "conditional" (for example `dynamodb:LeadingKeys` or `dynamodb:Attributes`), use it only if it matches the code's actual key use, and say what you chose. Update `iam-review.md`.
3. **Q2, cost.**
   - Neptune burstable instances: pin CPU credits to standard if Neptune and the provider support it. If they do not, say so with the documentation source, and document the CPU-credit charge ($0.15 per vCPU-hour) as a risk in the estimate.
   - Add a documented "stop Neptune when idle" step (manual human runbook text in README and cost-estimate; it is not a script you run).
   - Mention the 750-hour Neptune free trial for new accounts as unverified.
   - Mark the Neptune and NAT prices "to be verified by the human on the AWS pricing page before sign-off".
4. **Q1, worker.**
   - Keep the worker gated off and invent no names.
   - In `infra-design.md`, state accurately how async jobs and pipeline loaders actually run in the implemented code. Read the services `jobs` role, `scripts/run-bounded-pipeline.sh`, and the storage loader entry points, and cite file and line. Do not assume that "loaders run as Step Functions-launched ECS tasks" unless the code shows it; if loaders run elsewhere (for example as EMR steps or a manual command), say so.
   - Record that the application has no SQS consumer, and the Phase 14 decision rule (queue needed: storage and service define config keys and a worker entry point, then infra sets `worker_queue_name`; not needed: document "not used by the implemented architecture" as a justified deviation).
   - If the worker-task (loader) role exists only for the gated worker, gate it the same way, or justify keeping it.
5. **Q1(b), Step Functions failure paths.** Every Task state that can fail has Retry where safe and a Catch that terminates the EMR cluster, records or logs the failure (CloudWatch logging at ERROR or ALL, and an explicit Fail state with an error and cause), and ends in failure. The cluster must be terminated on every failure path. Bound the retries.
6. **Drift item.** Keep the code's GSI name `entity-link-by-target`, and record in `infra-design.md` that `storage-contract.md:217` says `by-target` (owner: storage-engineer; the orchestrator routes it).
7. Re-run and report the exact output of `terraform fmt -check -recursive infra/terraform`, `terraform -chdir=infra/terraform validate -no-color`, and `trivy config --tf-vars infra/terraform/environments/dev.tfvars infra/terraform` (no pipes; update `security-scan.md` with any new or changed finding). Update the expected add/change/destroy counts.

## Report
Use your role's report contract.
