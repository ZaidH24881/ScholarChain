# Phase 12, work order 04: operational scripts

Owner: `infra-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `prompt.md` ("Required scripts", "Script requirements", P12-R7), `human-rulings.md` Q4, and carry-forwards B05-10 and the B03-12 infra part.
Territory: `scripts/**` only. Work order 03 is editing `infra/terraform/**` in parallel: read those files, never write them. The environment is being renamed from `course` to `dev` (Q4), so the var file is `infra/terraform/environments/dev.tfvars`.

## Read first
- `docs/agent-runs/phase-12/common-rules.md` (binding: no pipes, no `head` or `tail`, never execute a script, only `bash -n` and `shellcheck`)
- `docs/agent-runs/phase-12/prompt.md`, P12-R1 and P12-R7
- `docs/agent-runs/phase-12/human-rulings.md`
- `docs/agents.md`, "Approved environments and script authority" (approved environment: `dev`)
- `infra/terraform/outputs.tf`, `variables.tf`, `README.md` (read only)
- The existing `scripts/run-bounded-pipeline.sh` and `scripts/config/*.conf`
- `docker/services/Dockerfile` and the `build.sbt` aliases `packageJobs` and `dockerLocal` (read only)

## Required: every script
- `#!/usr/bin/env bash` and `set -euo pipefail`. No interactive prompts. Every script accepts `--env <name>` and refuses any name except `dev`. The scripts marked env-required in `docs/agents.md` require `--env`.
- `--help` prints usage.
- Greppable markers: `STEP <name> START`, `STEP <name> OK`, `STEP <name> FAIL <reason>`. On error, exit non-zero and print the failing command and its output as evidence.
- Every script except `plan.sh` and `smoke-test.sh` refuses at once (`STEP guard FAIL`) when the environment variable `CLAUDECODE` is set (P12-R7). Implement this exactly as ruled.
- Region `us-east-2` only: refuse any other `AWS_REGION` or `AWS_DEFAULT_REGION`. Never hard-code a profile in AWS calls. Credentials come from the environment (exported by the human with `aws configure export-credentials --profile scholarchain`). Refuse static long-term keys (an access key ID starting with `AKIA`). Never print credentials or secret values.
- Before any mutation, check the caller account against an expected account the user supplies (flag or config), for example with `sts get-caller-identity`.
- Never hide `terraform plan` output (no `-no-color`-only filtering, no `> /dev/null`, no `grep`).

## Required: each script
1. **`scripts/plan.sh --env dev [--out-dir docs/agent-runs/phase-12] [--image-tag <40-hex sha>]`**. The human runs it in Phase 12.
   - Run `terraform -chdir=infra/terraform init -input=false` with local state.
   - Run `terraform plan -input=false -var-file=environments/dev.tfvars -var image_tag=<sha> -out=<plan file>`. The default sha is `git rev-parse HEAD`.
   - Write the complete, unfiltered stdout and stderr to `<out-dir>/plan-output-NN.txt`, where NN is the next free two-digit number. It must never overwrite an existing file.
   - Also write `<out-dir>/plan-summary-NN.txt` with:
     - the add/change/destroy counts, from `terraform show -json <plan>` via `jq`, not from text scraping;
     - the list of resources being deleted or replaced, flagging stateful types (S3, DynamoDB, Neptune, S3 Vectors, secrets);
     - the plan file's sha256, the Git SHA, the dirty flag, the account ID, the region, and the Terraform and provider versions.
   - Keep the binary plan file outside git (`*.tfplan` is ignored) and print its path.
   - Exit non-zero on a plan error, and say so in the summary.
   - plan.sh is read-only on AWS: no apply, no writes.
2. **`scripts/deploy.sh --env dev --plan-file <path> --plan-sha256 <hex> --expect-account <12 digits>`**.
   - Refuse a dirty tree or untracked files (`git status --porcelain`).
   - Verify the plan file checksum. Verify that the plan's `image_tag` equals `git rev-parse HEAD`.
   - Build the image `docker build --platform linux/arm64 -f docker/services/Dockerfile`, tagged with the full Git SHA. Push it to the immutable ECR repository named in the Terraform outputs, and skip the push if the tag already exists.
   - Apply exactly that saved plan file (never a fresh plan).
   - Wait for the ECS query service to reach steady state. Verify the deployed revision: the running task definition image tag equals the SHA, the running count is at least 1, and `/healthz` answers through the API endpoint.
   - First deploy (the ECR repository does not exist before the first apply): document and implement a safe bootstrap order, for example a `--bootstrap-ecr` mode that applies a separately approved targeted plan that creates only the ECR repository, or a plan with the query service at desired count 0. Choose one, explain it in the header, and keep every apply tied to a human-approved plan file and checksum.
3. **`scripts/rollback.sh --env dev --to-sha <40-hex> --plan-file <path> --plan-sha256 <hex> --expect-account <id>`**.
   - Verify that the image for `<sha>` exists in ECR. Verify that the approved plan's `image_tag` is `<sha>` and that the plan changes only ECS task definition and service resources; refuse anything else, especially any destroy.
   - Apply the plan, then verify the revision as deploy.sh does.
4. **`scripts/smoke-test.sh --env dev [--expect-sha <sha>]`**. Read-only.
   - Run `/healthz` and `/readyz` through the API endpoint. Check the ECS service and task image tag. Check that the Neptune cluster is available, that the DynamoDB tables exist, and that the S3 Vectors indexes exist (`list` and `get` only).
   - Optionally, if `SC_SMOKE_API_KEY` is set in the environment, run one authenticated `POST /v1/query` with a fixed bounded question. Never print the key.
   - Exit 0 only when every check passes.
5. **`scripts/run-bounded-pipeline.sh`**. Keep its name, its `--env` handling, the default dry run, and everything already there. Add:
   - The `CLAUDECODE` refusal.
   - `--env dev` as the only environment.
   - The $8 per-run cap. Keep `HARD_MAX_COST_CAP_USD` at 8 or below.
   - A required `--cost-ledger <path>`. The ledger must contain exactly one line `CUMULATIVE_AWS_SPEND_USD=<decimal>`. The project cap is $24 (`SC_PROJECT_CAP_USD`, maximum 24). Refuse (exit non-zero, `STEP budget FAIL`) when the ledger is missing, malformed, or ambiguous, or when the run estimate exceeds 24 minus the cumulative spend. Do this before any upload or AWS mutation, in dry run too.
   - Where Terraform now provides them, use the Terraform outputs (bucket, roles, security configuration, state machine) instead of hand-set values, or document why not.
6. **`scripts/cleanup.sh --env dev --confirm-account <12 digits>`**. Human-only: executors are `none`, and the script refuses under `CLAUDECODE`.
   - First print, without changing anything:
     - `terraform plan -destroy` (complete output);
     - the leftovers outside Terraform: ECR images, S3 objects and all versions and delete markers in every project bucket, S3 Vectors indexes and the vector bucket, any EMR clusters tagged for the project that are not terminated, service-created log groups (`/aws/emr*`, `/aws/vendedlogs/states*`, ECS, Lambda, API Gateway if any), Neptune snapshots, and the Neptune bulk-load staging prefix from the Terraform output `neptune_staging_prefix` and the Spark checkpoint locations (B03-12 infra part: read `NeptuneLoadResult.stagedForCleanup` and the spark summary `checkpoints` in the code to name what to list).
   - Then delete in a safe order: empty the buckets including versions, delete the images, then `terraform destroy` with the same var file, then remove the leftovers.
   - End by checking that nothing billable remains (NAT gateways, EIPs, Neptune clusters, ECS services, EMR clusters, interface endpoints, vector buckets, and buckets with the project tag). Print `STEP verify OK` or a list of what remains with `STEP verify FAIL`.
   - The deletion step must be impossible to reach without `--confirm-account` matching the caller account.
7. **`scripts/check.sh`** (carry-forward B05-10; executors `*`). Full non-cloud validation:
   - `sbt check`
   - `terraform fmt -check -recursive infra/terraform`
   - `terraform -chdir=infra/terraform init -backend=false` and `validate`
   - `bash -n` and `shellcheck` on every script
   - `bash .claude/hooks/validate-agent-files.sh`
   - It must make no AWS calls.
8. **`scripts/package.sh --env dev`** (B05-10). Run `sbt packageJobs` and build the arm64 image tagged with the Git SHA locally. Refuse a dirty tree. No push.

Write a short `scripts/README.md` listing each script, its executors from `docs/agents.md`, its flags, and its markers.

## Checks (run each, report exact output)
- `bash -n scripts/<file>.sh` for each script, one Bash call each. If the hook refuses `bash -n` on a script (for example `cleanup.sh`), report it verbatim and do not retry in any form.
- `shellcheck scripts/<file>.sh` for each script (`shellcheck -x` if you source the config). Fix every warning, or disable it inline with a reason.
- Never execute any script.

## Flag, do not resolve
P12-R7 makes `deploy.sh`, `rollback.sh`, `run-bounded-pipeline.sh`, and `cleanup.sh` refuse under `CLAUDECODE`. The script-authority table names `deploy-engineer` as their executor through Claude Code. Implement the ruling exactly, and list this conflict under RISKS for a human ruling before Phase 14.

## Report
Use your role's report contract.
