Phase 13: create reproducible build, deployment, and experiment automation.

First, save this entire message verbatim to docs/agent-runs/phase-13/prompt.md, and copy docs/agent-runs/phase-12/standing-instructions.md to docs/agent-runs/phase-13/standing-instructions.md, adding the Phase 13 rulings below. All constitutional files, control rules (including 11 and 12), hooks, permission denies, the one-sbt-at-a-time rule, the banned-character re-issue rule, and all Phase 11 and 12 rulings and carry-forwards remain in force.

Purpose:
Provide source-controlled commands that reproduce validation, packaging, Terraform planning, deployment, bounded pipeline execution, smoke testing, experiments, evidence archiving, and cleanup without depending on a separately administered CI or CD server.

Why:
A project is not reproducible when its successful deployment depends on undocumented commands remembered by one student. The authoritative procedures must live in the repository as inspectable scripts that a grader can run directly.

=== Work order (verbatim) ===

Use the infra-engineer agent to create or finalize the source-controlled automation under scripts/ and any optional GitHub Actions workflows that call those scripts.

Required scripts or equivalent commands:

1. scripts/check.sh
- Validate agent constitution files and JSON configuration.
- Run hook syntax checks.
- Run scalafmt check, sbt Test/compile, sbt test, contract validation, schema validation, and shell syntax checks.
- Run Terraform format and validate.
- Exit nonzero on any failed gate.

2. scripts/package.sh
- Build Hadoop and Spark artifacts.
- Build required service images.
- Record checksums and image tags derived from the Git commit SHA.

3. scripts/plan.sh
- Run Terraform plan for the selected environment.
- Record plan file, plan checksum, commit SHA, target account and Region, and a summary of add, change, destroy, IAM, and stateful-resource actions.
- Never apply automatically.

4. scripts/deploy.sh
- Refuse a dirty tree.
- Require an explicitly approved plan checksum or the documented human-approval mechanism.
- Apply or invoke the approved deployment path exactly as documented.
- Record deployed image digests and revisions.

5. scripts/smoke-test.sh
- Check health and readiness.
- Run a bounded researcher query.
- Fetch evidence for at least one returned claim.
- Verify idempotency and one expected error path.

6. scripts/run-bounded-pipeline.sh
- Run or submit the approved bounded Hadoop and Spark pipeline.
- Record dataset snapshot, run IDs, configuration, and output locations.

7. scripts/run-experiment.sh or an equivalent manifest-driven command
- Execute only approved experiment manifests.
- Record commit SHA, resource limits, start and end times, Region, and metric locations.

8. scripts/archive-evidence.sh
- Gather test reports, plan checksum, image digests, run manifests, selected CloudWatch metric exports, experiment outputs, and release metadata into a versioned evidence directory or approved S3 prefix.

9. scripts/cleanup.sh
- List resources targeted for removal.
- Require the documented human confirmation for destructive actions.
- Preserve required state, logs, or final reports according to the cleanup policy.

Automation requirements:
- Bash strict mode or an equivalently strict scripting language configuration.
- No secrets in source control or command output.
- Timeouts on cloud operations.
- Retry only safe idempotent actions.
- Greppable step markers and explicit exit codes.
- Commands must work from a clean checkout after documented prerequisites are installed.
- Optional GitHub Actions may call these scripts, but the scripts remain the authoritative reproducibility interface.

Run every non-destructive script in the bounded non-production environment.
Report command lines, required environment variables by name, human approval points, generated evidence, and rollback behavior.

=== Gate (verbatim) ===

- A clean checkout can run all non-cloud validation through the documented script.
- Terraform planning is reproducible and the plan checksum is archived.
- Deployment cannot proceed without the documented human approval.
- Smoke tests exercise a real bounded collaboration query.
- The same scripts are used in the README reproduction instructions and final demonstration.

=== Human rulings for Phase 13 ===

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

Deliverables in docs/agent-runs/phase-13/: prompt.md, standing-instructions.md, scripts-inventory.md (per script: purpose, command line, env vars by name, human/agent executor, approval points, evidence written, exit codes, rollback behaviour, first real cloud run phase), check-evidence.txt, package-manifest (or a pointer), the collect-evidence output pointer, dryrun-*.txt (from me), plan-summary-03.txt (from me), review-report.md, repair-log.md, human-rulings.md, cost-ledger.md ($0.00), phase-close-report.md (including the clean-checkout commands for me), and phase-13-status.md. Do not commit, tag, push, or apply. I write human-gate.md.
