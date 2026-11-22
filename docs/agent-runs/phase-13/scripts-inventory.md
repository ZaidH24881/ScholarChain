# Phase 13 scripts inventory

Orchestrator, 2026-11-21. Sources: the script headers as of WO 14/18, `work-order-04-report.md`, `work-order-09-report.md`, `work-order-14-report.md`, and `docs/reproduce.md` (the full operator page). Environment `dev`, region us-east-2.

## Shared rules

**Exit codes** (`scripts/lib/common.sh`):

| Code | Meaning |
|---|---|
| 0 | OK (a dry run that passed every check also exits 0) |
| 1 | failure during execution |
| 2 | usage error |
| 3 | missing prerequisite |
| 4 | refused by policy |

Carry-forward P13-3-2: an unexpected error can end with the failed command's own status. See `docs/reproduce.md` section 6.

**Markers:**
- `STEP <name> START|OK|FAIL <reason>`
- `STEP <name> DRY-RUN <action>`
- `CMD`, `RESULT`, `EVIDENCE`, `WARN`, `RETRY` (`CMD`, `RETRY`, and logs go to stderr wherever stdout is captured).

**Robustness:**
- Every `aws`, `terraform`, and `curl` call has a timeout (portable `sc_timeout`).
- Retries are used only for idempotent reads and puts, with at most 4 attempts and backoff, and every retry is logged.
- `terraform apply` and `destroy` get SIGTERM only, with INT and TERM trapped and a state backup on every return path.

**Security:**
- No secret value is printed or read.
- Static keys (AKIA) are refused.
- No profile flag is passed.

**Human-only scripts** refuse when `CLAUDECODE` is set (exit 4), in every mode including `--dry-run` and `--help`.

**Dry runs** make no AWS or network call. Network helpers are guarded by `sc_dry_run_guard`.

## Per-script inventory

| Script | Purpose | Command line (real / dry run) | Env vars (names) | Executor | Approval points | Evidence written | Exit codes (beyond 0/1/2) | Rollback behaviour | First real cloud run |
|---|---|---|---|---|---|---|---|---|---|
| `check.sh` | Full non-cloud validation, fail-fast, 14 steps: args, tools, json-config, hook-syntax, agent-files (validator and hook tests), shell-syntax (plus executable bits), shell-lint, terraform-fmt, terraform-init (`-backend=false`), terraform-validate, schema-validation (parse, `$schema`, structural meta-check, manifests), sbt-check, test-report, result | `scripts/check.sh [--env dev] [--skip-sbt]` (no dry run) | JAVA_HOME | `*` | none | stdout (`RESULT tests total=…`) | 3 prerequisite (JDK not 17, missing tool) | n/a | n/a (local) |
| `package.sh` | Build the hadoop and spark jars, the services assembly, and the linux/arm64 image. Tag `<sha>` or `<sha>-dirty`; labels `org.scholarchain.{git-sha,dirty,releasable}`; write the manifest | `scripts/package.sh --env dev` | JAVA_HOME (Docker daemon running) | infra-engineer, deploy-engineer | none (deploy.sh refuses a non-releasable manifest) | `target/package/<sha12>[-dirty]/package-manifest.json` | 3 Docker daemon not running; 4 manifest directory exists or unapproved env | n/a | n/a (local; Phase 13 run: `package-manifest.json`) |
| `plan.sh` | Terraform plan for the env. Writes the summary (counts, IAM, stateful, account, region, SHA, clean flag), the plan file sha256, and the normalized digest. Never applies | `scripts/plan.sh --env dev --phase NN [--plan-number NN] [--target ecr-bootstrap] --expect-account <id>` | AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY, AWS_SESSION_TOKEN, AWS_REGION (opt.) | human (listed for infra-engineer, but needs credentials) | the human reviews the summary | `plan-output-NN.txt`, `plan-summary-NN.txt` (`plan_file_sha256=`, `plan_normalized_digest=`), `plan-normalized-NN.txt`, `infra/terraform/plans/<env>-NN-<sha12>.tfplan` | 4 account, region, credentials, or existing plan number | n/a (never applies) | Phase 13 (plan-03, by the human) |
| `verify-release-tree.sh` | Read-only release-tree and approval-record check: the same `sc_verify_release_tree` that deploy.sh and rollback.sh use | `scripts/verify-release-tree.sh --env dev --source-sha <40> --plan-sha256 <64>` | none | deploy-engineer, infra-engineer | checks the committed `releases/approvals/<env>-<plan-sha12>.md` | stdout | 3; 4 refused (tree, record, commit not found, more than 200 commits) | n/a | n/a (local git) |
| `deploy.sh` | Apply one approved saved plan. Push the packaged image. EMR service-linked role once. Verify the revision. Bootstrap mode creates ECR and the 3 secret containers | real: `scripts/deploy.sh --env dev --plan-file <p> --approved-plan-sha256 <h> --package-manifest target/package/<sha12>/package-manifest.json --expect-account <id> [--bootstrap-ecr] [--allow-stateful-destroy]`; dry: add `--dry-run` | AWS credentials (as above); Docker daemon | human only | clean-tree plan; sha256 equal to the approval; committed `releases/approvals/<env>-<plan-sha12>.md`; release-tree rule (Q1); account and region; releasable package (image labels, clean tag) | `releases/deployments/<env>-<utc>-<sha12>.json`; `target/deploy/<env>-terraform-outputs.json` (after a successful apply only); `~/scholarchain-tfstate-backups/…` | 3; 4 any refusal | A failed or interrupted apply: state backed up, FAIL, exit 1, outputs file retired (WO 18). Recovery: the human plans again; rollback via rollback.sh | Phase 14 |
| `rollback.sh` | Apply an approved rollback plan to an earlier image (ECS service and task-definition changes only) | `scripts/rollback.sh --env dev --to-sha <40> --plan-file <p> --approved-plan-sha256 <h> --expect-account <id> [--dry-run]` | AWS credentials | human only | the same approval mechanism | deployments record of kind `rollback`; outputs file; state backup | 3; 4 | It is itself the rollback path. A failed apply: backup, then FAIL | Phase 14 (if needed) |
| `smoke-test.sh` | Health and readiness; a bounded researcher query; fetch evidence for a returned claim; idempotency replay; one expected error path (401); read-only AWS checks | agent: `scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json`; human gate: `SC_SMOKE_API_KEY=… scripts/smoke-test.sh --env dev --terraform-outputs … --researcher <id> --require-query`; dry: `--dry-run` | SC_SMOKE_API_KEY (paid steps), AWS credentials | agents: read-only checks and the error path; human: query, evidence, idempotency | none | stdout: `RESULT smoke=full\|partial\|dry-run` | 4 under CLAUDECODE without an outputs file or endpoint; 1 on partial with `--require-query` | n/a (read-only, plus one paid query) | Phase 14 |
| `run-bounded-pipeline.sh` | Submit the approved bounded Hadoop and Spark pipeline (transient EMR through Step Functions). $8 per-run cap and remaining-budget check | `scripts/run-bounded-pipeline.sh --env dev --cost-ledger <L> --terraform-outputs <f> --config <c> (--dry-run \| --execute --approval-ref <r>)` | AWS credentials; SC_* config keys | human only | `--approval-ref`; fully clean tree; budget | `releases/pipeline-runs/<env>-<label>.json` (snapshot, run IDs, configuration, inputs with sha256, outputs) | 4 budget, tree, approval | No deletes; the cluster terminates itself | Phase 14/15 |
| `run-experiment.sh` | Run one approved experiment manifest (kinds: `pipeline`, `query-load`; others refused) within its resource limits. $8 cap and budget | `scripts/run-experiment.sh --env dev --manifest experiments/manifests/<id>.json --cost-ledger <L> --terraform-outputs <f> (--dry-run \| --execute) [--run-id <r>]` | AWS credentials; SC_EXPERIMENT_API_KEY | human only | committed manifest with `approval.status=approved`; committed `releases/approvals/dev-experiment-<id>.md` whose `manifest_sha256` matches; budget; clean tree | `experiments/<id>/raw/<run-id>/run-record.json` (commit, limits, start and end, region, run IDs, metric locations) plus raw results; failed runs are recorded too | 4 refusals (the not-approved example is refused); 1 failed run | n/a (append-only raw results) | Phase 15 |
| `collect-evidence.sh` | Gather local text evidence into a versioned directory. `target` segments become `_target`; ignore self-check; secret screen; size caps | `scripts/collect-evidence.sh [--phase NN]` | none | `*` | none | `evidence/<utc>-<sha12>/` with `index.json` and `SHA256SUMS` | 4 secret pattern, size cap, existing directory, nothing to collect; 1 ignored destination | n/a | n/a (local; Phase 13 run 3: `evidence/20261121T114130Z-7fcb210ff858/`) |
| `archive-evidence.sh` | Verify SHA256SUMS; optionally export selected CloudWatch metrics; upload to `s3://<reports bucket>/reports/evidence/<name>/` (idempotent, write-once) | `scripts/archive-evidence.sh --env dev --evidence-dir evidence/<n> --terraform-outputs <f> [--export-metrics --from <utc> --to <utc>] (--dry-run \| --execute)` | AWS credentials | human only | none beyond the human run | `evidence/<n>-cloudwatch/`; S3 objects | 4 checksum mismatch, overwrite with different bytes | n/a (write-once) | Phase 15 |
| `cleanup.sh` | Inventory (local state plus a Project-tag fallback), preserve `reports/`, back up the state, destroy, remove leftovers, verify nothing billable remains | `scripts/cleanup.sh --env dev --confirm-account <id> [--dry-run \| --list-only] [--no-preserve-reports] [--keep-log-groups]` | AWS credentials | human only, after reviewing the inventory | `--confirm-account`; inventory review | `~/scholarchain-tfstate-backups/…`; `~/scholarchain-cleanup-preserve/<utc>/` | 4 | Irreversible. State backup before the destroy | Phase 15 |

## GitHub Actions
Not used and not configured (P13-R12). The scripts are the reproducibility interface.
