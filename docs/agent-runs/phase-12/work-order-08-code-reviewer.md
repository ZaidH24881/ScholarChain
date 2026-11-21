# Phase 12, work order 08: independent review of the infrastructure diff and plan-01

Owner: `code-reviewer` (read-only)
Issued by: orchestrator, 2026-11-20. Authority: `prompt.md` (Gate, P12-R10), the human's instruction of 2026-11-20 (items a to d below), `human-rulings.md`, `human-rulings-02.md`.

## Scope (read every file)
- **Terraform:** everything under `infra/terraform/` except `.terraform/` and `plans/`, including `docs/` and `README.md`.
- **Scripts:** everything under `scripts/`, including `lib/common.sh`, `config/`, and `README.md`.
- **Constitutional diff, for consistency only** (the human ratifies it): `CLAUDE.md`, `docs/agents.md`, `.claude/agents/{deploy,experiment,infra}-engineer.md`, `.claude/agents/incident-responder.md`, `.claude/commands/*`, `.claude/hooks/validate-agent-files.sh`, `.claude/hooks/tests/hooktest.sh`.
- **Plan evidence:** `docs/agent-runs/phase-12/plan-output-01.txt` (6,425 lines) and `plan-summary-01.txt`. Plan-01 was made before work order 06 added one CloudWatch alarm. Judge the plan against the Terraform it was made from, and say which plan-01 facts work order 06 changes. The gate uses plan-02.
- **Context:** `docs/agent-runs/phase-12/prompt.md`, `human-rulings.md`, `human-rulings-02.md`, `work-order-01-report.md` through `work-order-07-report.md`, and `docs/spec/aws-account-setup.md`.
- **Contracts, for the drift check (P12-R5):** `modules/storage/docs/storage-contract.md`, `modules/core/src/main/resources/scholarchain-reference.conf`, `modules/rag/src/main/resources/scholarchain-rag.conf`, the storage code (`RuntimeTables.scala`, `StorageSettings.scala`, `S3Vectors.scala`, `AwsAdapters.scala`, `LoadableAttributes.scala`, `LoadManifest.scala`), and the services auth and config code.

## Human's specific checks (verify each, with file:line evidence)
- (a) `module.emr` `aws_iam_role_policy_attachment.service_managed` attaches `AmazonEMRServicePolicy_v2`, not a deprecated broad EMR policy such as `AmazonElasticMapReduceRole`. Check both the Terraform source and the policy ARN in plan-output-01.txt.
- (b) The deployment role's trust policy names a specific principal, not the account root (`arn:aws:iam::<acct>:root`) or `*`. Report exactly what it trusts in source and in the plan. If it trusts the root, say so as a finding, and propose a specific principal that works in this account: the human uses `aws login` as AccountFullAccessRole, and IAM Identity Center and Organizations are not available.
- (c) Which role performs each load: DynamoDB, S3 Vectors, Neptune bulk load (and the S3 staging reads for it). Check that each loader role is scoped to named resources and has no runtime or deployment powers, and that runtime roles have no loader powers. Work order 03 found that the loaders have no runner yet and that the worker-task (loader) role is gated off. State plainly whether any role in plan-01 can actually perform the DynamoDB and S3 Vectors loads, and whether that is a gap against P12-R6 ("Loader roles are separate from runtime roles").
- (d) No secret value appears in `plan-output-01.txt`. Check for Secrets Manager secret versions or values, API keys, tokens, passwords, private keys, and credential environment variables (`AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`), and for any `sensitive` value printed in clear. Also check the account ID handling: it is not a secret, but note where it appears.

## Gate and rulings checklist (verify each)
1. No unexplained destroy or replacement of stateful resources; deletion safeguards per environment (dev cleanup mode, persistent protection on).
2. IAM is scoped to real resources and actions; every `Resource "*"` is required by AWS and documented (iam-review.md E1 to E4); runtime is read-only except the ruled writes (P12-R6 plus rulings Q3); separate deployment and runtime roles; Bedrock gated off by default.
3. No public bucket or database; public-access blocks; TLS-only policies; Neptune not public; security groups chained by role, with no broad ingress.
4. Default capacity is bounded: ECS desired 1, max 2; EMR on-demand only, managed scaling max at most 4, idle auto-termination at most 900 s; API throttling; log retention 7 days in dev; at most 10 alarms in total, including the AWS-managed target-tracking alarms.
5. No secrets in source, tfvars, or plan. Secret containers only, with no versions.
6. Region `us-east-2` only, from a variable with validation; no profile or credentials in the provider (P12-R2).
7. P12-R4 choices (a to j) are implemented as ruled. Check the cost-estimate arithmetic.
8. P12-R5 drift: every bucket and prefix, table, key, GSI, TTL attribute, S3 Vectors index name, dimension (1024), distance metric, and secret or env name matches the contracts and config exactly (cite both sides). Known: `entity-link-by-target` against storage-contract.md:217 `by-target`.
9. Step Functions failure paths (rulings Q1(b)): the cluster is terminated on every catchable failure, and the retries are bounded.
10. Scripts:
    - strict mode, no prompts, STEP markers;
    - the dirty-tree refusal in deploy;
    - Git SHA tags and immutable ECR;
    - the deployed revision is verified;
    - plan output is never hidden;
    - the CLAUDECODE refusal exactly per rulings-02 item 1;
    - the $8 cap and ledger check in run-bounded-pipeline;
    - cleanup lists before deleting, requires `--confirm-account`, and verifies that nothing billable remains;
    - rulings-02 item 5: cleanup removes EMR-created VPC endpoints and EMR-managed security groups before the network teardown, and smoke-test reports any left over;
    - rulings-02 item 2: the service-linked role is created idempotently in deploy.sh, and the Step Functions role has no `iam:CreateServiceLinkedRole`.
11. Constitutional consistency: the script-authority table, the role files, and the commands agree with rulings-02 item 1 and P12-R9. No privilege is widened.

## Orchestrator observations to verify
- `ls -l scripts/*.sh` shows mode `-rw-r--r--` (not executable) on every script, while `scripts/README.md` and the docs invoke them as `scripts/<name>.sh`. Confirm, and judge whether this is a defect (owner infra-engineer).
- Work orders 06 and 07 ran concurrently. Check that `scripts/README.md` and the script headers agree with the amended script-authority table in `docs/agents.md` (WO 07), including package.sh: refusal removed per WO 06; table env-required `no` while the script requires `--env`.
- Pending human decision (not a finding): the WO 06 Neptune alarm is count-gated, whereas the alternative is retuning the existing 15-minute alarm to 30 minutes.

## Report
Return APPROVE or REQUEST_CHANGES. Then list findings with:
- an id (`B08-n`);
- a severity (critical, major, minor);
- file:line evidence;
- what is wrong and why;
- the owning agent;
- a suggested fix.

Answer items (a) to (d) explicitly in their own section, and mark every finding verified or unverified.
