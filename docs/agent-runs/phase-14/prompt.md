Phase 14: apply and deploy through human approval.

First, save this entire message verbatim to docs/agent-runs/phase-14/prompt.md, and copy docs/agent-runs/phase-13/standing-instructions.md to docs/agent-runs/phase-14/standing-instructions.md, adding the Phase 14 rulings below. All constitutional files, control rules (including 11 and 12), hooks, permission denies, the one-sbt-at-a-time rule, the banned-character re-issue rule, and all Phase 11-13 rulings and carry-forwards remain in force.

Purpose:
Create the approved cloud environment and deploy the validated application.

Why:
Authoring infrastructure and operating infrastructure are separate duties. The deployment agent executes approved machinery and reports reality; it does not improvise unreviewed resources.

=== Before starting (verbatim) ===

- Human verifies the Terraform plan checksum.
- Human confirms the target AWS account and Region.
- Human confirms cost bounds.
- Human confirms no unexplained destroy or replacement.
- Human approves the documented deployment command and approved Terraform apply path.

=== Work order (verbatim) ===

Use the deploy-engineer agent to deploy the exact approved ScholarChain commit and Terraform plan to the approved course environment.

Requirements:
- Refuse a dirty working tree.
- Record commit SHA, plan checksum, target account, Region, and environment.
- Execute only approved source-controlled deployment scripts.
- Do not edit Terraform, scripts, or application source.
- Wait for service stabilization with a bounded timeout.
- Verify deployed image digests and task revisions.
- Run smoke-test.sh.
- On failure, collect evidence and follow the approved rollback policy.
- Do not perform destructive data repair.
- Return a deployment report with outputs, health status, smoke results, revisions, alarms, and any rollback action.

=== Gate (verbatim) ===

- Services are healthy and ready.
- Deployed image digests match the commit.
- Smoke query returns an evidence-backed response using bounded fixtures or loaded sample data.
- No critical alarm remains active.
- Deployment report is archived.

=== Human rulings for Phase 14 ===

P14-R0. Execution model (already constitutional). The human executes every AWS-mutating script outside Claude Code: deploy.sh, rollback.sh, the loader runner, and anything that writes to AWS. deploy-engineer prepares the exact commands, reads the recorded output, verifies, and writes the deployment report and release records. This is the ratified mapping of "the deploy-engineer executes" in this project; state it in the deployment report. No agent holds AWS credentials or reads ~/.aws. Read-only verification by agents happens only from the outputs and logs that the scripts record.

P14-R1. Stages. Run the phase in five stages, and stop at each STATUS marker:
 Stage A (agents, no AWS): readiness plan (R2), then my rulings, then the prep work (R3-R6), checks, and review. Ends: STATUS: READY-FOR-PREP-COMMIT.
 Stage B (human): I commit the prep, run the deploy.sh and rollback.sh dry runs from the clean tree (exercising the approval, plan-checksum, release-tree and package checks; Phase 13 carry-forward), verify prices, run package.sh (releasable), produce the approval plan, and commit the approval record. You print the exact commands. Ends: STATUS: READY-FOR-HUMAN-APPLY.
 Stage C (human executes; agents verify): bootstrap (ECR plus the 3 secret containers; deploy.sh --bootstrap-ecr including the EMR service-linked role), I put the secret values, then the full approved apply, image push, service stabilization (bounded), digest and task-revision verification. Expected: /healthz 200 while /readyz is 503 (no COMPLETE run yet; fail-closed per Phase 11 ruling 4). That is correct, not a failure.
 Stage D (human executes; agents verify): load the approved sample data (R4), then /readyz 200, then smoke-test.sh with a real researcher (R7).
 Stage E (agents): the deployment report, the alarm check, collect-evidence, the cost ledger, and phase-close. Ends: STATUS: READY-FOR-HUMAN-GATE.

P14-R2. Readiness plan first (Stage A, before any change). Produce docs/agent-runs/phase-14/readiness-plan.md: the exact ordered runbook from now to a passing smoke test, and every gap blocking it, each with owner, files, estimated effort, risk, and the minimal option. It must cover at least:
 (a) The loader runner. How the approved data reaches Neptune (private subnet; the bulk loader must be triggered from inside the VPC), DynamoDB and S3 Vectors. Evaluate first: a human-run scripts/load-stores.sh that calls aws ecs run-task on the existing query task definition, with command and task-role overrides to the loader role, in the existing private subnets and security group. Does it need any Terraform change (iam:PassRole for the human is already implied by AccountFullAccessRole; a Neptune security-group path; the loader main class in the image)? Compare with any alternative, and pick the one with the fewest new resources.
 (b) Which data to load. Prefer the locally produced, validated outputs of the DBLP slice run (Phases 6-9), with their load manifest and run summary, so that the Phase 16 evaluation and the gold pairs refer to the same data, and Phase 15's EMR run can be compared against it. State where those outputs live, whether they satisfy the export and manifest contracts (v3.1, the COMPLETE gate), whether the embeddings exist or must be recomputed (Voyage cost estimate), and the total size. If they are unusable, propose the bounded fixture alternative.
 (c) The DynamoDB jobs/idempotency/query-record stores (Phase 11 ruling 5): the effort to implement them now. Default if effort is high: keep the in-memory stores and pin the query service to desired=1, max=1 (a tfvars change, disclosed as a limitation, because in-memory idempotency is per task).
 (d) The worker/SQS decision. My ruling: no SQS in this project. Document the justified deviation (no consumer exists; async jobs run in the query service's jobs role; pipeline loaders run as one-off tasks). Confirm nothing in the plan depends on it.
 (e) The Phase 13 carry-forwards: the reviewer's three additions (a read deny on plan files, generated ownership for deployment records, a committed approval record for pipeline runs); P13-3-2 to P13-3-4; run logs written outside the repo (~/scholarchain-runs/); the Phase 12 open items (loader PassRole, storage-contract wording fixes if any remain).
 (f) Every Terraform change the plan needs. Any Terraform change requires a fresh human plan, and the approval plan must then be explained against plan-03/04 (173 creates).
 (g) A cost and time projection for Stages C-D: apply duration (Neptune creation time), the hourly burn once applied, the loader cost, the smoke cost (LLM and Voyage), and a Neptune stop/start plan for idle periods.
 Stop after the readiness plan with STATUS: BLOCKED-ON human rulings, listing the decisions you need from me, each with options and a recommendation.

P14-R3. Prep implementation (after my rulings). Owners implement only what I approve, with the usual gates: narrow sbt tasks by owners, one full check.sh by the orchestrator (rule 11), and a code-reviewer pass on the full diff (read-only, verified findings, at most 3 repair rounds per finding). New human-only scripts get the CLAUDECODE refusal plus settings denies in every invocation form, a --dry-run, STEP markers, timeouts, and their exit codes in docs/reproduce.md. Constitutional changes are listed for my ratification at the gate.

P14-R4. Data load rules. Load exactly one run, the one I approve in Stage A, through the loaders and the load-manifest COMPLETE gate (Phase 11 rulings 3-4). No destructive data repair: a failed or partial load is never "fixed" by deleting or overwriting. Report it, keep the store not-COMPLETE, and escalate. Record the run ID, the manifest checksum, and per-store counts (expected vs loaded) in the deployment report.

P14-R5. Secrets. Values never pass through an agent, a file in the repo, a log, or command output. Give me commands that read each value with read -s, one variable per command (I run each read -s line on its own), put it with aws secretsmanager put-secret-value, then unset the variable. The service API token is generated locally (openssl rand -hex 32) the same way. Record only the secret ARNs and version IDs.

P14-R6. Cost and window. AWS spend so far: $0.00; cap $24 (spend limit), project cap $25 including APIs.
 - Before the approval plan I verify the Neptune db.t4g.medium and NAT Gateway us-east-2 prices and the free-trial eligibility. Record them in cost-ledger.md.
 - From apply onward, the ledger records the apply timestamp and the hourly burn.
 - After the smoke test passes, stop the Neptune cluster unless Phase 15 work starts within 2 hours. Give me the stop and start commands, and check the status in smoke-test.sh runs.
 - Phase 15's pipeline run and Phase 16's evaluation use this same deployment. Teardown (cleanup.sh) happens after the final demo recording, planned for Tuesday. Projected total through Tuesday must stay at or below $20. Escalate if the ledger's projection exceeds that.

P14-R7. Smoke test. Use a researcher present in the loaded data, taken from the gold pairs. The answer must cite evidence IDs that the evidence endpoint returns. Record the full smoke output (with the API key redacted). Paid calls: one query plus the idempotency replay. Record LLM and Voyage cost in the ledger.

P14-R8. Failure handling. On any Stage C or D failure: stop, collect evidence (script output, ECS events, CloudWatch log excerpts with secrets redacted, the Terraform state backup path), and propose either rollback.sh (per the approved rollback policy) or a fix-forward that needs a new reviewed commit plus plan. Never improvise resources. Escalate to me before any rollback or second apply.

P14-R9. Evidence. The deployment report at releases/deployments/dev-<utc>-<sha12>.md (generated ownership) holds: commit SHA, plan checksums (file and normalized), account, region, env, apply start and end, outputs (non-secret), image digests vs the package manifest, task-definition revisions, /healthz and /readyz, the load record, smoke results, active alarms, Neptune state, cost so far, and any rollback. Run logs live outside the repo (~/scholarchain-runs/phase-14/). collect-evidence.sh copies them into evidence/ at the end. Nothing secret is copied.

Deliverables in docs/agent-runs/phase-14/: prompt.md, standing-instructions.md, readiness-plan.md, human-rulings.md, review-report.md, repair-log.md, the check evidence, the dry-run outputs (from me), the plan summaries (from me), cost-ledger.md, phase-close-report.md, and phase-14-status.md; plus the deployment report under releases/deployments/ and the approval record under releases/approvals/ (mine). Do not commit, tag, push, apply, or run any AWS-mutating script. I write human-gate.md.