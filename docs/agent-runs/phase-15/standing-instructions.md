Standing instructions for Phase 14 (copied from docs/agent-runs/phase-13/standing-instructions.md by the orchestrator, 2026-11-21, with the Phase 14 rulings added at the end). Everything below remains in force, including the Phase 13 gate decisions (docs/agent-runs/phase-13/human-gate.md) and docs/agent-runs/phase-13/carry-forward.md. Where an earlier ruling conflicts with a Phase 14 ruling for this phase (for example P13-R1 "no AWS in Phase 13"), the Phase 14 ruling governs. Note: docs/agent-runs/phase-14/prompt.md is a byte-for-byte copy of the human-saved docs/agent-runs/phase-14/phase-14-prompt.md (10,923 bytes).

---

Standing instructions for Phase 13 (copied from docs/agent-runs/phase-12/standing-instructions.md by the orchestrator, 2026-11-21, with the Phase 13 rulings added at the end). Everything below remains in force, including the Phase 12 gate decisions and docs/agent-runs/phase-12/carry-forward.md. Where an earlier ruling conflicts with a Phase 13 ruling for this phase (for example P12-R7 "only plan.sh is run"), the Phase 13 ruling governs.

---

Standing instructions for Phase 12 (copied from docs/agent-runs/phase-11/standing-instructions.md by the orchestrator, 2026-11-20, with the Phase 12 rulings added at the end). Everything below remains in force. Where a Phase 11 ruling conflicts with a Phase 12 ruling for this phase (for example Phase 11 R1 "no Terraform"), the Phase 12 ruling governs.

---

Standing instructions for Phase 11 (copied from docs/agent-runs/phase-10/standing-instructions.md by the orchestrator, 2026-11-19, with the Phase 11 rulings added below).

## Carried from Phase 10 (human, 2026-11-18, verbatim)

Same process rules as Phases 6–9 (read-only tools for reading, narrow sbt for agents, the orchestrator runs the full check, one sbt at a time, no process tools, stop on refusal without retry). This Mac has 8 GB RAM: no parallel JVMs. Full check limit 480 s.
First items, the carry-overs: the 41 missing core config keys (domain-engineer, Phase 7) and a services main class (Phase 2).
HTTP library: one small, pinned library published for Scala 3 that works with uPickle (Cask suggested; the JDK HttpServer is acceptable), added through build-engineer. No Akka, Pekko, or other heavy frameworks.
One container image; each service (query, jobs, evidence, graph, explain/audit) is selectable by entry point or configuration, so each can run as its own ECS service and scale independently in Phase 14. Health and readiness on every service.
Authentication: an API key in a request header, read from Secrets Manager in AWS and an environment variable locally; compared in constant time; never logged or echoed. /healthz and /readyz are unauthenticated and expose no secrets or configuration.
Tests: fakes and a deterministic stub LLM only; no paid calls. The end-to-end test reaches an evidence-backed answer through the real routes using bounded fixtures.
Scope: one code-review round; afterwards only true majors get a repair. Do not commit.

Phase 11 note (orchestrator): the Phase 10-specific scope lines above (carry-over first items, HTTP library, image, authentication design, one review round) are historical. For Phase 11 the process rules (first line), the 8 GB / no parallel JVMs / 480 s limit, fakes-only testing, and "Do not commit" stay in force; the review and repair scope is set by the Phase 11 prompt (repair loop until APPROVE or escalation, at most 3 rounds per finding).

## Still in force (prompt, verbatim)

All constitutional files, control rules (including 11 and 12), hooks, the one-sbt-at-a-time rule, and the banned-character re-issue rule remain in force.

Banned-character re-issue rule (Phase 5 rulings-13 item 2, Phase 6 standing instructions): when the guard refuses a command only because a read-only search pattern contained a banned character (for example `>`, `(`, `$`), the orchestrator re-issues the work to a fresh agent with the ban restated, without asking the human, and records the case. Any other refusal stops for a human ruling.

## Phase 11 human rulings (2026-11-19, verbatim)

R1. No live AWS in Phase 11. No infrastructure exists until Phase 12, and the budget cap is $25. "Bounded AWS integration tests under the approved profile" are DEFERRED to Phases 14-15. No agent may run aws CLI commands, Terraform, or any live AWS SDK call in this phase, and no agent may read ~/.aws. Neptune timeout, DynamoDB conditional-write conflict, and S3 Vectors throttling/transient failure must be tested with fakes or stubs at the existing client seams. Record each deferred live test (e.g. storageAwsLive, PutVectors overwrite confirmation, EMR smoke runs) in the phase report as "deferred, profile scholarchain, Phase 14/15".

R2. No live paid APIs. No calls to Voyage or Anthropic. Prompt injection, malformed JSON, fabricated identifiers, and unsupported-claim tests use fake embedding and LLM clients. Phase 11 external spend must be $0.00; record that in docs/agent-runs/phase-11/cost-ledger.md.

R3. AWS account facts are now constitutional input: read docs/spec/aws-account-setup.md. The home region is us-east-2, and services outside it are denied. The code-reviewer must flag (under item 2 or 12) every hard-coded or default region of us-east-1, or any other region, in configuration, code, tests, or docs, with the owning agent. The approved profile name is scholarchain (aws login, temporary credentials). No IAM users or long-term access keys may be assumed anywhere.

R4. Web-server dependency vulnerability review (Phase 10 carry-over). Have the dependency-updater agent perform a read-only review of the Cask runtime dependency chain (Undertow, xnio, Java-WebSocket, and any other transitive web-server artifacts): exact resolved versions from the build, known advisories or CVEs, whether ScholarChain's usage is exposed, and the recommended version or mitigation. It reports; it does not change build files in the review pass. Any bump goes through the repair loop to the owning agent, followed by the full check.

R5. Phase 10 carry-overs must be included: the nested-decode carry-over and the seven Phase 10 minors (see docs/agent-runs/phase-10/phase-close-report.md and human-gate.md). The code-reviewer verifies whether each is still present, and each is either fixed in the repair loop or explicitly carried forward with a reason.

R6. Test-engineer boundaries. Only test sources, test resources, and test fixtures may be added or changed. Any change under src/main, build definitions, configuration, or agent and hook files is an ownership violation. Every new failing test that exposes a production defect stays in place, tagged or reported, and goes to the owner. A test is never weakened to pass.

R7. Coverage matrix. Produce docs/agent-runs/phase-11/coverage-matrix.md, mapping each of the 21 required categories, and each production behavior/module, to the test suites and test names that cover it. Mark any gap explicitly.

R8. Evidence. Per rule 11, after each repair round the orchestrator verifies the test marker or the full check itself, and records the exact pass, fail, and ignored counts and the duration. The final full check must pass with zero failures. Record every finding with its id, severity, owner, fix commit range or file list, and rerun evidence in docs/agent-runs/phase-11/repair-log.md.

R9. Escalation. Stop and escalate to me (do not loop more than 3 repair rounds on the same finding) for: any finding that needs a spec or contract change; any dependency major-version bump; any disagreement between the reviewer and an owner about severity; any refusal under rule 12.

## Phase 11 gate carry-forwards (human-gate.md, 2026-11-20)

The Phase 11 human gate decisions and docs/agent-runs/phase-11/carry-forward.md remain in force. Items targeted at Phase 12: B02-5 (region fixed at us-east-2 in Terraform and config), B05-10 (scripts/check.sh and scripts/package.sh; CLAUDE.md wording), B05-11, the R4 follow-ups, WO29-R1, the B03-12 infra part (cleanup inventory), B35a-2/B35a-3 (AWS CLI wording, now P12-R9), and B35a-8. The pipeline $8 per-run cap and the remaining-budget refusal are approved.

## Phase 12 human rulings (2026-11-20, verbatim)

P12-R1. Credentials and who runs plan. No agent has or obtains AWS credentials in this phase. No agent runs aws, terraform plan, or terraform apply, or reads ~/.aws. Agents may run terraform fmt, terraform init -backend=false, terraform validate, shellcheck, bash -n, and trivy config. The human runs the non-destructive plan in a separate terminal via scripts/plan.sh, which writes its complete, unfiltered output to docs/agent-runs/phase-12/plan-output-NN.txt and a summary (add/change/destroy counts) to plan-summary-NN.txt. When the code is ready for a plan, stop with STATUS: READY-FOR-HUMAN-PLAN and print the exact command for me to run. After I report the plan, read the files and continue. Any change after a plan requires a fresh human plan before the gate.

P12-R2. Account facts (docs/spec/aws-account-setup.md). Region us-east-2 only; AZs chosen from us-east-2 (two). Profile scholarchain, temporary credentials exported into the environment by the human (aws configure export-credentials). The provider must not hard-code a profile or credentials, and must hard-code no region other than us-east-2 (region comes from a variable, default us-east-2). Advanced features are not activated, so avoid anything requiring AWS Organizations, IAM Identity Center, or management-account billing actions. Mark such items as "human action / not available in this account".

P12-R3. Environments and state. Environment course (cleanup mode: deletion protection off, skip final snapshots, force_destroy on buckets, short log retention) in course.tfvars. A persistent.tfvars.example shows protection on. Phase 12 plans with local state. Document the remote-state design (S3 backend with native lockfile, versioning, encryption, public-access block) in infra/terraform/README.md. The bootstrap apply happens in Phase 14 after my sign-off. No secrets or account-specific credentials in any tfvars.

P12-R4. Cost architecture. The whole project must stay under the $24 AWS spend limit, including Phase 15 pipeline runs. Make these choices unless you escalate with numbers:
 a. Encryption: AWS-managed or AWS-owned keys (SSE-S3, service default encryption). No customer-managed KMS keys unless you justify the cost and a requirement.
 b. Egress: private app and data subnets. One NAT gateway in a single AZ for the course env (document the single-AZ egress risk). It is needed for the Anthropic and Voyage APIs. Gateway endpoints for S3 and DynamoDB (free). No interface endpoints unless justified with their $/hour.
 c. Ingress: HTTPS without a custom domain. Prefer an API Gateway HTTP API with a VPC link to the private service (Cloud Map or an internal ALB, with justification). No plaintext public HTTP endpoint for authenticated requests.
 d. Compute: consolidation approved, if justified in a doc. One query-API Fargate service runs the query workflow stages in-process (graph retrieval, vector retrieval, ranking, synthesis, verification), plus one worker service fed by SQS for async jobs and loaders. Desired count 1, autoscaling max 2. Worker min 0 where feasible. ARM64 if the image supports it. Smallest task sizes that fit the JVM (state the memory basis).
 e. Neptune: a single instance. Compare the smallest provisioned class supported for the chosen engine version in us-east-2 with serverless at minimum capacity; pick the cheaper one per hour and justify it. IAM database authentication on. Backup retention 1 day in course. Encrypted. Not publicly accessible.
 f. EMR: no long-running cluster in Terraform. Terraform provides roles, instance profile, security configuration, security groups, log and bootstrap locations, and the Step Functions definition that creates a transient cluster per run with idle auto-termination of 15 minutes or less and terminates it at the end. Hadoop and Spark applications. Release label is a variable (default emr-spark-8.0.0, documented fallback emr-7.x; the Phase 14 smoke run confirms it). On-demand only: no Spot. Bounded instance count, with managed scaling max no more than 4 instances.
 g. OpenSearch: not deployed (no hot or hybrid tier is implemented). Glue: only if code uses it; otherwise state "not used".
 h. Observability within free-tier limits where possible: log retention 7 days (course), one dashboard, at most 10 alarms. Cover the metrics the work order lists.
 i. Budgets: aws_budgets_budget behind a variable, default false, because the account already has a $24 spend limit with 50/75/90% alerts. Cost-allocation tag activation is a documented human action, possibly unavailable in this account.
 j. Cost table (docs/agent-runs/phase-12/cost-estimate.md): $/hour and $/day for every always-on resource (NAT, Neptune, ingress, Fargate tasks, Secrets Manager, any endpoints), plus the estimated cost of one bounded pipeline run (EMR + loaders). Use published us-east-2 prices, cite source pages, and mark estimates. The projected cost of a 72-hour deployed window must be $12 or less, leaving headroom for pipeline runs. If it cannot be, stop and escalate with options.

P12-R5. Data and contracts. Resource names, table keys and indexes, S3 Vectors index names, dimension 1024 and distance metric, bucket and prefix layout, and queue names must match the existing storage and service contracts and configuration keys exactly. That includes the DynamoDB jobs, idempotency and query-record table schemas written under Phase 11 ruling 5, and the run-manifest/COMPLETE gate (ruling 3). DynamoDB on-demand; PITR off in course (justify), on in persistent. Lifecycle expiry for logs and reports in course. The code-reviewer must check for drift between infra names and application config.

P12-R6. Identity and secrets. Separate deployment and runtime roles. Runtime roles are read-only on data:
 - Neptune: neptune-db read actions via IAM auth;
 - DynamoDB: Get/Query/BatchGet on named tables and indexes, plus the specific conditional writes for the jobs/idempotency/query-record tables only;
 - S3 Vectors: query/get on named indexes;
 - S3: get on named prefixes.
Loader roles are separate from runtime roles. No Resource "*" except where AWS requires it; document each exception. Terraform creates Secrets Manager secret containers only (Anthropic, Voyage, and the API auth token if the service needs one), with no versions or values. I put the values in out-of-band in Phase 14. Bedrock permissions only behind a variable, default off (the Anthropic API is the default provider).

P12-R7. Scripts. Only plan.sh is run in Phase 12, by me. All others are written and checked (bash -n, shellcheck) but not executed.
 - Every script refuses to run if CLAUDECODE is set in its environment (agent-invoked), except plan.sh and smoke-test.sh, which are read-only.
 - deploy.sh refuses a dirty tree, builds and tags images by Git SHA, pushes to immutable ECR, and verifies the deployed revision.
 - run-bounded-pipeline.sh enforces the $8 per-run cap and refuses to start if the estimate exceeds the remaining budget recorded in the cost ledger (Phase 11 gate).
 - cleanup.sh is human-only and requires --env course --confirm-account <12-digit id>. It first prints terraform plan -destroy plus the non-Terraform leftovers (ECR images, S3 objects and versions, vector indexes, any EMR clusters, service-created log groups), then deletes. It ends by verifying that nothing billable remains.
 - All scripts print greppable markers (for example "STEP <name> START/OK/FAIL").

P12-R8. Checks. terraform fmt -check, terraform init -backend=false plus terraform validate, bash -n and shellcheck on every script, and trivy config on infra/terraform. Triage every trivy finding: fix, or accept with a written reason. A plan by me with zero errors. You may use the terraform and aws-docs MCP servers for provider and registry documentation only.

P12-R9. Constitutional alignment (Phase 11 gate carry-forward). Update CLAUDE.md and the agent docs so AWS CLI access reads: AWS access occurs only through phase work orders, via the aws CLI or Terraform under profile scholarchain (temporary credentials, home region us-east-2), run by the human, or by the deploy and infra agents when a work order authorizes it. The experiment and incident-responder roles may run read-only describe/list/get/logs commands only when a work order authorizes it. The credentials are AccountFullAccessRole, so "read-only" is a procedural control, not an IAM restriction. I ratify this diff at the gate.

P12-R10. Review and repair. The code-reviewer reviews the full infrastructure diff and the plan output against the gate and these rulings, read-only, and returns APPROVE or REQUEST_CHANGES with verified findings. The repair loop is as in Phase 11, with at most 3 rounds per finding. Escalate to me for: any ruling conflict, cost over the R4j bound, any service the account denies, any stateful replacement, any need for credentials.

## Phase 13 still in force (prompt, verbatim)

All constitutional files, control rules (including 11 and 12), hooks, permission denies, the one-sbt-at-a-time rule, the banned-character re-issue rule, and all Phase 11 and 12 rulings and carry-forwards remain in force.

## Phase 13 human rulings (2026-11-21, verbatim)

P13-R1. No AWS and no paid APIs in Phase 13. AWS spend $0.00 and external spend $0.00. As in Phase 12, no agent holds or obtains AWS credentials, runs aws, terraform plan/apply, or any AWS-mutating script, or reads ~/.aws. Real cloud runs of smoke-test.sh, run-bounded-pipeline.sh, run-experiment.sh, the archive upload, and cleanup.sh happen in Phases 14-15 with these same scripts. Record each as "first real run: Phase 14/15".

P13-R2. Dry-run modes. deploy.sh, rollback.sh, run-bounded-pipeline.sh, run-experiment.sh, the archive upload script, and cleanup.sh each get a --dry-run mode that makes NO AWS calls and no network calls. It validates arguments, prerequisites, the approval inputs, the git state and the manifests, then prints the exact ordered steps it would take, with the same greppable STEP markers, and exits 0 or with the documented refusal code. smoke-test.sh gets a --dry-run that validates its inputs and prints the requests it would send. These scripts stay human-only (CLAUDECODE refusal plus the settings denies), so I run the dry-runs. When the scripts are ready, stop with STATUS: READY-FOR-HUMAN-DRY-RUN and print the exact commands. Each command must write its output to docs/agent-runs/phase-13/dryrun-<script>.txt (use tee in the printed command). Include at least one expected refusal, e.g. deploy.sh --dry-run refusing the dirty tree.

P13-R3. Approval mechanism (deploy.sh). The approval is: a plan file produced by plan.sh from a CLEAN tree whose git SHA equals HEAD; the human passes --approved-plan-sha256 <sha>, which must equal the plan file's sha256; and an approval record releases/approvals/<env>-<plan-sha12>.md exists, written by the human and committed. deploy.sh refuses on any mismatch, a dirty tree, a different account or region, or a missing record. Document the exact steps in docs/reproduce.md. Agents never write approval records.

P13-R4. Plan reproducibility. Plan files embed timestamps, so file checksums differ between runs. plan.sh must also record a normalized digest of the plan's resource changes (sorted address + action + a stable hash of the planned values, excluding unknowns and timestamps). Two plans of the same commit, env and account must produce the same normalized digest. plan.sh archives both checksums in the summary. After the changes are done, I will run one plan (plan-03) to confirm the summary includes the normalized digest. If Terraform files are unchanged since plan-02, the resource set must match plan-02 (173 creates).

P13-R5. package.sh builds locally only (no push to ECR; pushing belongs to the human-run deploy.sh). It is agent-runnable, with no CLAUDECODE refusal. It builds the Hadoop and Spark artifacts and the service image(s) for linux/arm64 (the Fargate platform chosen in Phase 12), records sha256 checksums and image IDs/digests to a manifest, and tags images <git-sha>. On a dirty tree it tags <git-sha>-dirty and marks the manifest not-releasable; deploy.sh refuses non-releasable manifests. Docker must be running. If it isn't, package.sh fails loudly with that reason. Run package.sh once in Phase 13 and archive the manifest. My Mac has 8 GB RAM: never run docker builds concurrently with an sbt process (one heavy job at a time).

P13-R6. check.sh. It covers every item in work-order section 1, including contract and schema validation and the agent-file validator, in a fixed documented order with STEP markers, and exits nonzero on the first failed gate. Hook tests run inside it. It must run with no AWS credentials and no network beyond dependency resolution. Run it in Phase 13 (orchestrator, rule 11) and record counts and duration.

P13-R7. Clean-checkout proof. Agents cannot commit, so the clean-checkout run is mine at the gate: after I commit Phase 13 (before tagging), I clone the repo into a fresh temp directory and run scripts/check.sh there. Print the exact commands for that in the phase-close report, including the prerequisites to verify first (JDK 17 via JAVA_HOME, sbt, terraform, shellcheck, python3, jq, docker for package.sh only). Prerequisites, with versions, go in docs/reproduce.md.

P13-R8. archive-evidence (split approved in Phase 12):
 (a) scripts/collect-evidence.sh: agent-runnable, local only. It gathers test reports, plan summaries and checksums, package manifests, run and experiment manifests already on disk, and release metadata into evidence/<utc-timestamp>-<git-sha12>/ with a SHA256SUMS file. It never includes secrets, .env files, tfstate or .tfplan binaries.
 (b) scripts/archive-evidence.sh: human-only. It optionally exports the selected CloudWatch metrics and uploads the collected directory to the approved reports/evidence prefix. Timeouts and idempotent retries only.
 Run (a) once in Phase 13. Decide and document whether evidence/ is committed or gitignored: commit small text evidence; never commit binaries.

P13-R9. run-experiment.sh is manifest-driven. It executes only manifests under experiments/manifests/ whose approval field references a committed approval record (same pattern as P13-R3), with resource limits, and enforces the $8 per-run cap and the remaining-budget check from the cost ledger (as run-bounded-pipeline.sh does). Phase 15 writes the actual experiment manifests; Phase 13 provides the runner, the manifest schema, and one example manifest marked not-approved.

P13-R10. Cloud-operation robustness. Every aws and terraform call in every script has a timeout. Retries only for idempotent reads and idempotent puts, with bounded attempts and backoff, and each retry is logged. Exit codes are documented in docs/reproduce.md (a table per script). No script prints secret values. Secret values are read only inside AWS by the services, never by the scripts.

P13-R11. Carry-forwards. Fix B16-2 (deploy-engineer's pre-deploy git check weaker than the script's: make them identical, or have deploy-engineer call the script's own check) and B16-3 (/deploy first-deploy bootstrap variant: remote-state bucket bootstrap, then the EMR service-linked role, then the human puts the secret values, then apply) here, since they are script and command work. Fix the storage-contract.md wording (by-target; "project KMS key" -> the AWS-managed encryption actually used), owner storage. Everything else on the Phase 12 carry-forward list stays for Phase 14.

P13-R12. GitHub Actions: not used in this project. Document that the scripts are the reproducibility interface and that CI is optional and not configured. Do not add workflows.

P13-R13. Documentation. Write docs/reproduce.md:
 - prerequisites with versions;
 - the one-time AWS setup facts (link to docs/spec/aws-account-setup.md);
 - the exact ordered command sequence for the full lifecycle (check, package, plan, approve, deploy, smoke-test, pipeline, experiments, collect/archive evidence, cleanup), with who runs each (human or agent), the required environment variables by NAME only, the approval points, the evidence each writes, the exit codes and the rollback behaviour.
 Phase 17's README will link to it and use the same commands. The README itself is not written in this phase.

P13-R14. Review and repair. The code-reviewer reviews the full Phase 13 diff read-only (scripts, settings, docs, constitutional changes), checking strict mode, timeouts, retry safety, secret leakage, approval bypasses, dry-run purity (no AWS or network calls in dry-run paths) and the consistency of docs/reproduce.md with the actual scripts. It returns APPROVE or REQUEST_CHANGES with verified findings. The repair loop is as before, at most 3 rounds per finding. Escalate for ruling conflicts, any need for credentials, any constitutional change beyond R2/R5/R11, or a Terraform change (which requires a fresh human plan).

## Orchestrator note on carry-forward numbering (2026-11-21)

P13-R11 names "B16-2 (deploy-engineer's pre-deploy git check weaker than the script's)". In docs/agent-runs/phase-12/carry-forward.md that description is B16-1; B16-2 there is the CLAUDECODE-rule gap. The orchestrator follows the ruling's description (the pre-deploy git check, carry-forward B16-1) and leaves the CLAUDECODE-rule item (carry-forward B16-2) for Phase 14 unless the human rules otherwise. This is recorded as open question Q1 in human-rulings.md.

## Phase 14 still in force (prompt, verbatim)

All constitutional files, control rules (including 11 and 12), hooks, permission denies, the one-sbt-at-a-time rule, the banned-character re-issue rule, and all Phase 11-13 rulings and carry-forwards remain in force.

## Phase 14 human rulings (2026-11-21, verbatim)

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


## Phase 15 human rulings (2026-11-23, verbatim from phase-15/prompt.md)

=== Human rulings for Phase 15 ===

P15-R0. Deadline and operating mode. The submission is due Wednesday 2026-11-25 23:00 CST; Phases 16-17 and a demo video still follow. The target is for Phase 15 to close by Tuesday 2026-11-24 12:00 CST. Start with a 30-minute plan (docs/agent-runs/phase-15/plan.md) listing the work orders, owners, estimates, the ONE consolidated deploy cycle, and the human-run steps. Then PROCEED without waiting for me. Stop only for: an item exceeding its time-box by more than 50%; a decision outside these rulings; any AWS spend beyond R7; or a constitutional change not listed here. Batch questions; do not stop for each one.

P15-R1. Priorities (strict order; later items are cut first if time runs out):
 P0-a. Carry-forward 0: the state-read guard fix (factory-engineer), with hook tests. Carry-forward 34: the collect-evidence secret screen must exclude files under ~/scholarchain-secrets/ and any file whose name or content looks like a token (key, token, secret in the name; a 64-hex single-line file), with tests.
 P0-b. Three independently deployable runtime services from the same image, by role: query (max 1, in-memory request state, as ruled), graph (graph retrieval and graph API routes), evidence (evidence and explain routes). Separate ECS services, task definitions, Cloud Map entries and API Gateway routes. graph and evidence are stateless and autoscale: target tracking on CPU (or ALBRequestCount-equivalent if available) with min 1, max 3, a short scale-in cooldown suitable for a demo, and a p95-latency alarm on graph. Add an alarm on running task count below desired (Phase 14 incident). Task-count evidence: enable ECS Container Insights during the experiment window only (or justify the alternative: ECS service events plus Application Auto Scaling activities, which are free). Dashboard: per-service running tasks, CPU, memory, API latency p50/p95, 5xx, and the autoscaling alarms.
 P0-c. Loaders (carry-forward D3/D4): the loader subcommand on Main plus human-only scripts/load-stores.sh (--upload-only, --load-only, --dry-run; CLAUDECODE refusal, settings denies, STEP markers, timeouts) that loads the approved run (run-038f...) into Neptune (bulk loader from S3, triggered inside the VPC via ecs run-task with the loader role), DynamoDB, and S3 Vectors, through the load-manifest COMPLETE gate, recording per-store expected vs loaded counts. Its approval record: releases/approvals/dev-load-<run-id>.md already exists.
 P0-d. Experiment A on EMR: run-bounded-pipeline.sh with a DBLP-slice inputs config (the 8 MiB slice plus the OpenAlex, Crossref and ORCID samples), Hadoop MapReduce stage then Spark stage consuming the Hadoop outputs, minimum capacity (1 primary + 1 core), the $8 per-run cap and budget check, and a committed pipeline approval record. Record the counters, durations, shuffle and failures; compare the outputs' logical hashes with the local run-038f... where the inputs match, and explain any difference honestly. If emr-spark-8.0.0 fails, try the documented emr-7.x fallback once, and record both.
 P0-e. Experiment D (elasticity): a load generator under load-tests/ (manifest-driven, run by me via run-experiment.sh) at concurrency 1, 10, 25 and 50 (100 only if the graph service handles 50 under the 3-task max without errors), mostly against non-LLM graph and evidence endpoints, so the scaling is CPU-driven and cheap. Hold each level long enough for target tracking to scale out, then a cooldown phase long enough to show scale-in. A small fixed number of full /v1/query calls (at most 20 in total across D and E) for LLM latency. Measure everything the work order lists that exists; for anything that does not exist (SQS backlog, for example), say so.
 P1-a. Track 2-min (the AWS read path), now required for the minimum criteria ("graph loaded into Neptune and answers graph queries", "embeddings stored and queried in S3 Vectors", "runtime executes a graph plus vector RAG workflow"): graph retrieval reads Neptune (openCypher) and vector retrieval queries S3 Vectors, behind serving backend = aws for exactly the ports the query path uses; everything else may stay on the baked data. Prove it with the storageAwsLive tests against the loaded stores, then switch the dev query service to aws and rerun smoke (Mengying Zhao) to smoke=full. Time-box: Tuesday 2026-11-24 10:00 CST. If not passing by then, keep image-standin and record the deviation honestly, with the live-test evidence that Neptune, DynamoDB and S3 Vectors are loaded and answer queries.
 P1-b. Experiment E: graph-only vs S3-Vectors-only vs fused, on a small fixed question set (at most 10 questions x 3 modes, counting toward the 20-call LLM limit only if the modes need the LLM; otherwise retrieval-level metrics only). Use whichever backend is live at the time, and say which.
 P1-c. Experiment F: during a low-concurrency load run, stop one graph task (aws ecs stop-task, run by me), and show ECS replacing it, the error and latency blip and recovery on the dashboard, plus an idempotent query replay. Document it as the second failure-and-recovery example.
 P2. Experiment B: only if everything above is done by Tuesday 08:00. One run with EMR managed scaling (min 1, max 3 core) on a larger partition count or the full slice. Otherwise record it as not run, with the reason (the bounded corpus is too small to trigger managed scaling meaningfully within the budget).
 CUT. Experiment C: record it as a justified deviation. No SQS consumer exists (Phase 14 ruling D-worker); embeddings are produced offline in the pipeline with a cache, so there is no runtime embedding backlog. State it in the results and the README.

P15-R2. One consolidated deploy cycle. Batch every Terraform and image change (P0-b, P0-c, plus P1-a code paths behind config) into one prep commit, then: package, plan, approval, release tree, dry run, deploy, the readiness checks, and the smoke test, exactly like Phase 14. Predict the plan counts first; any unexplained replace stops. Then load-stores.sh. Then the Track 2 switch, as a config/env change in a second small cycle only if P1-a passes its live tests.

P15-R3. Experiment manifests. Each experiment (A, D, E, F, and B if run) has a committed JSON manifest under experiments/manifests/ with approval: a committed releases/approvals/dev-experiment-<id>.md (mine), resource limits, a cost estimate, and the stop conditions. run-experiment.sh refuses unapproved manifests (already built). Raw output goes to ~/scholarchain-runs/phase-15/ and is copied immutably into evidence/ by collect-evidence.sh with SHA256SUMS. Plots and tables come from committed scripts (Python with pinned versions, or Scala) that read only the raw data; the outputs go under experiments/results/.

P15-R4. Timestamps: all metrics in UTC ISO-8601 with the same clock source, aligned on CloudWatch metric periods (60 s); the load generator logs per-request UTC timestamps.

P15-R5. Honesty rules: report every run, including failed and partial ones, with its reason; never re-run silently; no tuning mid-experiment; state the data scale honestly (a bounded slice, not full DBLP).

P15-R6. Human-run steps: I run every AWS-mutating or paid step outside Claude Code: load-stores.sh, run-bounded-pipeline.sh, run-experiment.sh, aws ecs stop-task, the Container Insights toggle if it is a CLI step, and deploys. Neptune is currently STOPPED: tell me when to start it (about 10 minutes). Give me commands in the same unwrapped style as Phase 14, with one variable-free approval command per record (no reliance on earlier shell variables).

P15-R7. Budget. AWS spend so far: about $1.25 conservative (I will put in the Billing figure); the spend limit is $24; the project target is at most $20 total. Phase 15 allowance: at most $6 AWS (EMR A plus B if run, the extra Fargate tasks, Container Insights, NAT data) and at most $1 external APIs (at most 20 full queries; Voyage $0, using the cache). Estimate before each run; stop if the ledger projection exceeds the allowance.

P15-R8. Results: experiments/results/summary.md (each experiment's question, setup, results, plots, cost, limitations, deviations B and C), plus the plots. These feed Phase 16 and the final report.

Deliverables in docs/agent-runs/phase-15/: prompt.md, standing-instructions.md, plan.md, human-rulings.md, review-report.md, repair-log.md, cost-ledger.md, phase-close-report.md, phase-15-status.md, the work-order files and reports; plus experiments/manifests/*, experiments/results/*, load-tests/*, the evidence directory, the deployment and load records. Do not commit, tag, push, or run AWS-mutating or paid steps. I write human-gate.md.