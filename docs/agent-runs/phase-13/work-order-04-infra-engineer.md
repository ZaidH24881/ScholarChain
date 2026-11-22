# Work order 04: infra-engineer (Phase 13 automation under scripts/)

Owner: infra-engineer. Phase 13. Orchestrator, 2026-11-21.

Read first, in full: `docs/agent-runs/phase-13/common-rules.md`, `prompt.md` (the work order, the gate, and P13-R1 to P13-R14; all binding), `human-rulings.md` (Q1 to Q4; binding), and `standing-instructions.md`. Then read every file under `scripts/` and `scripts/README.md`, `infra/terraform/README.md`, and `infra/terraform/docs/infra-design.md`.

The verbatim Phase 13 work order in `prompt.md` is your work order. This file fixes the interfaces and the choices the orchestrator made, so that the parallel work orders agree:
- work order 01, factory-engineer: script-authority rows, ownership, the release-tree text, `/deploy` and `/rollback`;
- work order 03, experiment-engineer: the experiment manifest schema at `experiments/schema/experiment-manifest.schema.json` and the example `experiments/manifests/example-query-load.json`.

Use these names and flags exactly. If one cannot work, stop and report it; do not rename anything.

## Hard limits
- **No Terraform change.** Do not touch any `*.tf`, `*.tfvars`, `*.tfvars.example`, or `.terraform.lock.hcl`. Plan-03 must still show 173 creates (Q3). Documentation under `infra/terraform/README.md` and `infra/terraform/docs/**` may change.
- **No `.github/workflows/**`** (P13-R12).
- **No AWS, no network** except dependency resolution (P13-R1). Execute no script except `scripts/check.sh --skip-sbt` at the end (see Checks). `package.sh` and `collect-evidence.sh` run in later work orders.

## Shared rules for every script (P13-R10, the automation requirements)
- `#!/usr/bin/env bash`, `set -Eeuo pipefail`, an ERR trap that prints `STEP <current> FAIL`, `--help`, and no interactive prompt.
- **Exit codes, the same in every script:**

| Code | Meaning |
|---|---|
| 0 | OK, including a dry run that passed every check |
| 1 | failure during execution |
| 2 | usage error |
| 3 | missing prerequisite (tool absent, wrong JDK, Docker daemon not running) |
| 4 | refused by policy: CLAUDECODE, dirty tree, approval missing or mismatched, wrong account or region, budget, non-releasable manifest, not-approved manifest |

  A dry run that meets a refusal exits 4. Document any script-specific additions in the script header.
- **Timeouts.** Every `aws` and `terraform` call runs through one helper in `scripts/lib/common.sh`, which applies a per-call timeout.
  - macOS has no `timeout` by default. Either implement a portable bash timeout, or require coreutils (`gtimeout`/`timeout`) as a documented prerequisite and fail with exit 3 when it is missing. State which you chose.
  - Long operations (`terraform apply`, `ecs wait`, EMR runs) get explicit, documented upper bounds.
- **Retries.** Only for idempotent reads (describe, get, list, `sts get-caller-identity`) and idempotent puts (an S3 put to the same key with the same bytes, or an ECR push of an existing immutable tag treated as success).
  - Bounded attempts (at most 4), exponential backoff, and every retry logged as `RETRY <n>/<max> <step> <reason>`.
  - Never retry `terraform apply`, `create-*`, `delete-*`, `start-execution`, or `RunJobFlow`.
  - Audit every existing call site and list it in your report: call, timeout, retried yes or no, and why.
- **Markers.** `STEP <name> START`, `STEP <name> OK`, `STEP <name> FAIL <reason>`. In dry runs, `STEP <name> DRY-RUN <exact command or action that would run>`, using the same step names and order as the real run.
- **Secrets.** No secret value is printed, logged, or read by any script. `SC_SMOKE_API_KEY` is read from the environment and never echoed (redact it in dry-run output). The services read secret values inside AWS. Existing guards stay: the AKIA refusal, us-east-2 only, and no profile flag.
- **CLAUDECODE refusal (exit 4)** in every human-only script: `deploy.sh`, `rollback.sh`, `run-bounded-pipeline.sh`, `run-experiment.sh`, `archive-evidence.sh`, `cleanup.sh`. It applies in every mode, including `--dry-run` and `--help`. No refusal in `check.sh`, `package.sh`, `plan.sh`, `smoke-test.sh` (its paid query step keeps the B08-5 refusal), `collect-evidence.sh`, or `verify-release-tree.sh`.
- **Dry-run purity (P13-R2).** A `--dry-run` path makes no `aws` call, no `curl` or other network call, no `docker push` or `docker login`, and no `terraform` command that can reach a provider API or a backend. `terraform show -json <plan>` on a saved plan file is allowed only if you confirm it needs no network once the providers are installed. Otherwise skip it in dry runs and print it as a DRY-RUN step. Put a `sc_dry_run_guard` (or equivalent) in front of every network-capable helper so that a dry run that reaches one aborts with exit 1. The reviewer checks this.
- **Local Terraform state for dev (Q3).** `infra/terraform/terraform.tfstate` stays local and gitignored (already ignored by `*.tfstate*`).
  - After every successful or failed `terraform apply` in `deploy.sh` and `rollback.sh`, and before `cleanup.sh` destroys anything, copy the state to `~/scholarchain-tfstate-backups/<env>-<utc>-<git-sha12>-<script>.tfstate` with mode 600 and the directory mode 700.
  - Print `RESULT state_backup=<path> sha256=<hex>`. Print the state's sha256 only; never print its content.
  - No agent and no agent-run script reads the state.

## Script by script

1. **`check.sh` (P13-R6).** Fail fast, stopping at the first failed gate (this changes the current run-all behaviour). It uses this fixed, documented order; each step has markers:
   1. `args`
   2. `tools`: java is JDK 17 via `JAVA_HOME` (spec version 17, else exit 3), `sbt`, `terraform`, `shellcheck`, `python3`, `jq`, `git`, and the timeout tool if you require one; print each tool's version.
   3. `json-config`: `jq empty` on every tracked `*.json` (`git ls-files`). That includes `.claude/settings.json`, `.mcp.json`, `prompts/**`, `experiments/**`, and `datasets/schemas/**`.
   4. `hook-syntax`: `bash -n` on every `.claude/hooks/*.sh` and `.claude/hooks/tests/*.sh`.
   5. `agent-files`: `bash .claude/hooks/validate-agent-files.sh`, which runs the hook tests.
   6. `shell-syntax`: `bash -n` on every `scripts/**/*.sh`.
   7. `shell-lint`: `shellcheck -x`.
   8. `terraform-fmt`
   9. `terraform-init`: `-backend=false`.
   10. `terraform-validate`
   11. `schema-validation`:
       - every JSON Schema file in the repository (`prompts/**`, `experiments/schema/**`, and any others you find) parses and declares `$schema`;
       - every `experiments/manifests/*.json` passes the shared manifest validator (see `run-experiment.sh`) in structure-only mode, so the not-approved example passes structure validation;
       - name any other contract or schema artifact you validate.
   12. `sbt-check`: `sbt -batch check`, which runs scalafmt, verifyLedger, verifyJdkGuard, Test/compile, and all tests, including the contract tests under `tests/contracts` and the core contract tests.
   13. `test-report`: parse the JUnit XML under `**/target/test-reports/` and print `RESULT tests total=<n> passed=<n> failed=<n> errors=<n> skipped=<n>`.
   14. `result`

   Keep `--skip-sbt`; it also skips `test-report`, and the result says so.
   - Contract validation means the contract tests inside `sbt check` plus the schema step. Say so in the header.
   - The dataset manifest validator under `datasets/scripts/` is a human-run gate and is **not** run (docs/agents.md); say so in the header.
   - No AWS credentials are needed. Network use is limited to dependency resolution.
   - It must work in a fresh `git clone` in a temporary directory. Check for dependencies on untracked files.
2. **`package.sh` (P13-R5).**
   - Remove the dirty-tree refusal. On a dirty tree, tag the image `<git-sha>-dirty` and write `"releasable": false`. On a clean tree, tag `<git-sha>` and write `"releasable": true`. The image name stays `scholarchain-<env>-services`.
   - Check that the Docker daemon is running first (`docker info` with a timeout). If it is not running, exit 3 with `STEP tools FAIL docker daemon not running`.
   - Build sequentially: `sbt -batch packageJobs`, then `sbt services/assembly`, then `docker build --platform linux/arm64`. Never run them in parallel.
   - Write the manifest `target/package/<git-sha12>[-dirty]/package-manifest.json` (under the build-scratch `target/`, gitignored). Contents:
     - `schema_version`, `git_sha`, `dirty`, `releasable`, `created_utc`, `env`;
     - for each jar: path, bytes, sha256;
     - for each image: name:tag, image ID, platform `linux/arm64`, `repo_digest: null` (not pushed);
     - versions: java, sbt, docker.
   - Print `RESULT manifest=<path> sha256=<hex>`. Refuse to overwrite an existing manifest directory, or document a different rule.
3. **`plan.sh` (P13-R4).**
   - Add a normalized digest computed from `terraform show -json`:
     - for each `resource_changes[]`: address, actions, and the sha256 of the canonical (`jq -S -c`) `change.after` with every path in `change.after_unknown` removed;
     - exclude any timestamp-like value that is known at plan time. Name each exclusion; expected none beyond the unknowns;
     - sort by address.
   - Write the per-resource list as `address<TAB>actions<TAB>value-hash` lines (hashes only, never values) to `<out-dir>/plan-normalized-NN.txt`.
   - The digest is the sha256 of that file. Record both checksums in `plan-summary-NN.txt`: `plan_file_sha256=` and `plan_normalized_digest=`.
   - Explain in the header why two plans of the same commit, env, and account give the same digest.
   - Add `--plan-number <NN>`. It refuses an existing number. The human needs plan-03 in `docs/agent-runs/phase-13/`, and the next free number there would be 01.
   - Extend `--target ecr-bootstrap` so it also targets the 3 Secrets Manager secret containers (`aws_secretsmanager_secret` only, with no `aws_secretsmanager_secret_version`). Find their exact addresses in the Terraform. If targeting them would pull in anything else, stop and report it.
   - `plan.sh` never applies.
4. **`deploy.sh` (P13-R3, Q1, Q3).**
   - Rename `--plan-sha256` to `--approved-plan-sha256` and add a required `--package-manifest <path>`.
   - Refuse with exit 4 on any of these:
     - the plan file's sha256 differs from the approved one;
     - the approval record `releases/approvals/<env>-<plan-sha12>.md` is missing, untracked, not committed at HEAD, or modified;
     - the record does not contain the lines `plan_sha256: <64-hex>`, `env: <env>`, `account: <12-digit>`, `region: us-east-2`, `source_git_sha: <40-hex>`, `approved_by: <non-empty>`, `approved_utc: <ISO-8601>`, or any of them does not match the plan;
     - the plan has `source_git_clean` false;
     - the release-tree rule fails (Q1): HEAD is the plan's `source_git_sha`, or a descendant whose every commit and net diff touch only `docs/agent-runs/` and exactly that approval record; modified or untracked files only under `docs/agent-runs/`;
     - a wrong account or region;
     - the package manifest is not releasable, or its `git_sha` differs from the plan's `source_git_sha`, or its local image ID is not present.
   - Push the packaged image (re-tagged with the ECR URI and the SHA) instead of rebuilding, so that what was packaged is what is deployed. If you keep the worktree build instead, justify it. Bootstrap mode uses the same manifest.
   - Bootstrap (`--bootstrap-ecr`): the plan may contain only creates of the ECR repository, its lifecycle policy, and the 3 `aws_secretsmanager_secret` containers.
   - After the apply, back up the state (see above) and write `releases/deployments/<env>-<utc>-<git-sha12>.json`. Contents:
     - plan file sha256, normalized digest, approval record path;
     - package manifest sha256;
     - ECR repository, tag, and pushed image digest;
     - task definition ARN and revision, ECS service, running task count;
     - state backup path and sha256;
     - start and end UTC.
     
     Note in the header that the human commits this record before the next deploy, because of the release-tree rule.
   - `--dry-run`: every local check above runs (arguments, tools, region variables, plan sha256, approval record, release tree, package manifest). Every AWS, Docker push, and apply step is printed as DRY-RUN. It exits 0, or 4 on a refusal.
5. **`rollback.sh`**: the same approval mechanism (an approval record for the rollback plan), the `--approved-plan-sha256` rename, the state backup after the apply, `--dry-run`, and the existing ECS-only change rule. It writes a `releases/deployments/` record of kind `rollback`.
6. **`verify-release-tree.sh` (new; executors `deploy-engineer` and `infra-engineer`).** Usage: `--env dev --source-sha <40-hex> --plan-sha256 <64-hex>`.
   - Read-only `git` only. No AWS call, and it does not read the plan file.
   - It calls the same `scripts/lib/common.sh` function that `deploy.sh` and `rollback.sh` call for the release-tree and approval-record checks (move the logic into one function if it is not shared yet).
   - Exit 0, 2, or 4.
   - Make it work under the `deploy-engineer` shell fence. If the fence refuses a git subcommand the function needs, report that verbatim to the orchestrator; do not work around it.
7. **`smoke-test.sh` (work order item 5).** Read the real routes and models in `modules/services/src/main/scala/scholarchain/services/` (`Routes.scala`, `Api.scala`, `Auth.scala`, `QueryService.scala`; read only). Steps:
   1. `/healthz` and `/readyz`;
   2. a bounded researcher collaboration query. Use `POST /v1/query` with the real request model, a researcher given by `--researcher <id-or-name>` (required for the query step), bounded result count and depth, a client timeout, and an `Idempotency-Key` header;
   3. fetch evidence for at least one returned claim, by the evidence route and the claim's evidence ID;
   4. idempotency: replay the same request with the same key and check that the same response or job ID comes back (check what the API actually returns);
   5. one expected error path: for example no API key gives 401, or a malformed body gives 400, with the typed error body and a trace ID.
   
   Steps 2 to 4 are the paid query. They keep the B08-5 rule: refused under CLAUDECODE with `STEP query FAIL` and a non-zero exit. The error-path step sends no LLM-triggering request, so decide whether it can run under agents and justify the decision.
   - Keep the read-only AWS checks, with timeouts.
   - `--dry-run`: validates the inputs (endpoint from `--terraform-outputs <file>` or `--api-endpoint`, whether the key is present without printing it, the researcher) and prints each request it would send (method, URL, headers with the key redacted, body). It sends nothing.
8. **`run-bounded-pipeline.sh` (work order item 6).** Verify that its existing dry run makes no AWS or network call, and fix it if it does. Make sure the run record holds the dataset snapshot, run IDs, configuration, and output locations. Move the $8 cap and the remaining-budget check from the cost ledger into a shared `common.sh` function, so that `run-experiment.sh` uses the same code. Add timeouts and retries per the shared rules.
9. **`run-experiment.sh` (new; human-only; P13-R9).**
   - Usage: `--env dev --manifest experiments/manifests/<id>.json --cost-ledger <path> --terraform-outputs <file> (--dry-run | --execute) [--run-id <id>]`.
   - Shared validator in `common.sh`, `sc_validate_experiment_manifest <file> [structure|full]`, using jq, matching `experiments/schema/experiment-manifest.schema.json`. The field table is in `work-order-03-experiment-engineer.md`; read it.
   - Full mode also checks:
     - the manifest lies under `experiments/manifests/` and is committed and unmodified;
     - `approval.status == "approved"`;
     - the record is committed, its `manifest_sha256` equals the file's sha256, and `experiment_id`, `env`, and `max_cost_usd` match;
     - `cost_estimate_usd <= max_cost_usd <= 8`, and the estimate fits the remaining budget (the shared budget function);
     - a clean tree.
   - Kinds implemented now: `pipeline` (starts the transient-EMR state machine with the manifest's bounded parameters, bounded by `max_emr_instances` and `max_duration_minutes`) and `query-load` (bounded concurrent requests to `/v1/query`, at most `max_concurrency` and `max_requests`, with per-request timeouts, recording each latency and status). The other kinds exit 4 with "kind not implemented by runner v1" until Phase 15 extends the runner. Never fake a result.
   - It writes `experiments/<id>/raw/<run-id>/run-record.json`: commit SHA, manifest sha256, approval record, resource limits, start and end UTC, region, run IDs, and metric locations (namespace, metric, dimensions, stat, period, time window; log groups; S3 prefixes). It also writes the raw results. It refuses to write into an existing run directory (append-only).
   - The CLAUDECODE refusal applies, and `--dry-run` is pure. The example manifest must be refused (approval not-approved, exit 4), both in `--dry-run` and in `--execute`.
10. **`collect-evidence.sh` (new; agent-runnable `*`; P13-R8 (a)).**
    - Local only. It writes `evidence/<utc-YYYYmmddTHHMMSSZ>-<git-sha12>/` and refuses an existing directory.
    - It gathers:
      - the JUnit XML test reports;
      - `docs/agent-runs/phase-*/plan-summary-*.txt` and `plan-normalized-*.txt`;
      - `docs/agent-runs/phase-*/check-*evidence*.txt`;
      - `target/package/*/package-manifest.json`;
      - pipeline run manifests and experiment run records already on disk (`experiments/*/raw/**/run-record.json` and the manifests);
      - `releases/approvals/*.md` and `releases/deployments/*.json`.
      
      Optional `--phase <NN>` limits the `docs/agent-runs` part.
    - It writes `index.json`: source path, destination, bytes, sha256, git SHA, dirty flag, and created UTC. It also writes `SHA256SUMS` in `shasum -a 256` format, covering every file including `index.json`.
    - Hard exclusions, checked by name and by content:
      - `.env*`, `*.pem`, `*.key`, `*.tfstate*`, `*.tfplan`, `.terraform/`, `*.jar`, image tarballs, and any non-text file (an extension allowlist of `.txt`, `.md`, `.json`, `.xml`, `.csv`, plus a NUL-byte check);
      - files over 5 MB, and a total over 50 MB;
      - any file that matches a secret pattern (AKIA or ASIA key IDs, `aws_secret_access_key`, `-----BEGIN`, `sk-ant-`, and the Voyage key prefix if one is known). Report the file path and pattern name only, never the match.
    - Exit 4 if a secret pattern is found in a file that would otherwise be included.
    - Decision (P13-R8): `evidence/` is committed (small text only), not gitignored. Document this in the header and in `scripts/README.md`.
11. **`archive-evidence.sh` (new; human-only; P13-R8 (b)).**
    - Usage: `--env dev --evidence-dir evidence/<name> --terraform-outputs <file> [--export-metrics --from <utc> --to <utc>] (--dry-run | --execute)`.
    - It verifies `SHA256SUMS` before doing anything.
    - Optional CloudWatch export (`get-metric-data` for the dashboard and alarm metrics, bounded window, time-out reads with retries) goes into a new sibling directory `evidence/<name>-cloudwatch/` with its own `SHA256SUMS`. The collected directory is never modified.
    - It uploads both directories to the approved reports prefix: `s3://<reports bucket from Terraform outputs>/reports/evidence/<name>/`. Confirm that the bucket and prefix exist in the Terraform and match what the query-task role writes (`reports/*`).
    - The upload is idempotent: it skips objects whose ETag or checksum already matches, and refuses an overwrite with different bytes. It then lists the uploaded objects and checks them.
    - The CLAUDECODE refusal applies, and `--dry-run` is pure.
12. **`cleanup.sh` (work order item 9).**
    - `--dry-run` makes no AWS call: it prints the ordered inventory, the preserve and delete steps, and the verify steps.
    - It uses the local state, and as a fallback finds leftovers by the `Project` tag (Resource Groups Tagging API `get-resources`, read-only, retried). These leftovers appear in the inventory and in the final verify.
    - Cleanup policy, written in the header and in `scripts/README.md`:
      - before the destroy, back up the state;
      - preserve the `reports/` prefix (including `reports/evidence/`) by downloading it to `~/scholarchain-cleanup-preserve/<utc>/` before the buckets are emptied, unless `--no-preserve-reports` is given;
      - log groups keep the 7-day retention and are deleted after the export decision is recorded;
      - the local `evidence/` directory is never touched.
    - The confirmation stays `--env dev --confirm-account <id>`. Justify any change.
13. **Documentation.**
    - Update `scripts/README.md`: the table, flags, markers, exit codes, the dry-run rules, and "GitHub Actions are not used; the scripts are the reproducibility interface; CI is optional and not configured" (P13-R12).
    - In `infra/terraform/README.md` and `infra/terraform/docs/infra-design.md`, record the local-state decision for dev and its rationale, as the human wrote it in Q3. The remote-state design stays documented as the path for persistent environments. Remove the "Phase 14 bootstrap of remote state" step for dev.
    - Update the first-deploy order to Q3 (d).
    - Do not write `docs/reproduce.md`; documentation-engineer writes it from your report.

## Checks
In this order, foreground, one at a time:
- `bash -n` and `shellcheck -x` on every `scripts/**/*.sh`. If `bash -n` on a human-only script is refused, report the refusal verbatim and rely on shellcheck.
- `terraform fmt -check -recursive infra/terraform`, then `terraform -chdir=infra/terraform init -backend=false` and `validate`.
- `jq empty` on every JSON file you wrote.
- Finally, `scripts/check.sh --skip-sbt` once, and report its full STEP output and exit code. If factory-engineer's validator changes are not in place yet, `agent-files` may fail; report it and stop there.

No sbt run in this work order.

## Report (in addition to your role contract)
1. Every changed or new file.
2. **Per script, for `scripts-inventory.md`:** purpose; exact command lines (real run and dry run); required environment variables by NAME; executor (human or agent); approval points; evidence written (paths); exit codes; rollback behaviour; first real cloud run (Phase 14 or 15, P13-R1).
3. The timeout and retry audit table.
4. The dry-run purity argument per script: which helpers are guarded.
5. **The exact human command block for STATUS: READY-FOR-HUMAN-DRY-RUN.** For each of `deploy.sh`, `rollback.sh`, `run-bounded-pipeline.sh`, `run-experiment.sh`, `archive-evidence.sh`, `cleanup.sh`, and `smoke-test.sh`, give one `--dry-run` command run from the repository root, writing `docs/agent-runs/phase-13/dryrun-<script>.txt` via `2>&1 | tee` and appending `exit=<code>` (use `PIPESTATUS`). Include:
   - at least `deploy.sh --dry-run` refusing the dirty tree (expected exit 4);
   - `run-experiment.sh --dry-run` refusing the not-approved example (expected exit 4).
   
   State the expected exit code of each command. Use placeholder inputs that exist in the repository, for example `scripts/config/bounded-pipeline.dev.example.conf` and a terraform-outputs example file. If none exists, say what the human must supply and why the dry run still works.
6. **The exact human command for plan-03**, run in a separate terminal with temporary credentials (profile scholarchain): `--plan-number 03`, output to `docs/agent-runs/phase-13/`. Also an optional plan-04 at the same HEAD, to show that the normalized digests are equal.
7. Open questions for the human.

Report `STATUS: COMPLETE` only if every check above passed. You change no source or build files, so the stop-hook sbt rule does not apply.
