# Reproducing ScholarChain: build, deploy, experiment, and clean up

Owner: `documentation-engineer`. Written in Phase 13 (P13-R13), 2026-11-21. Updated in repair
round 1 (work order 12, findings P13-1-B08-1, -10, -11, and the work order 09 script changes),
2026-11-21. Updated in repair round 2 (work order 16, findings P13-2-1, -5, -6, -7, the human
ruling on the outputs file, and the work order 14 script changes), 2026-11-21. Updated with the
observed Phase 13 dry-run and plan results, the work order 18 script changes (P13-3-1, P13-3-5),
and the gate rulings 2, 5, 6, and 8 (work order 19), 2026-11-22 (UTC).

**Commands verified by: the human dry runs (Phase 13, observed; section 10) and the clean-checkout check.sh run; cloud steps first run in Phase 14/15.**

This page was written from the scripts themselves (`scripts/*.sh`, `scripts/lib/common.sh`) as
they stand after the work order 09, 14, and 18 repairs. The documentation agent executed
none of the commands on this page: the human-only scripts may not run under an agent, and the work order allowed only
`ls` and `find` for link checks. Where a result is quoted, its evidence file is linked. Where the
scripts and an earlier report disagree, this page follows the scripts.

Contents:

1. [Purpose](#1-purpose)
2. [Prerequisites with versions](#2-prerequisites-with-versions)
3. [One-time AWS setup facts](#3-one-time-aws-setup-facts)
4. [Terraform state](#4-terraform-state)
5. [Lifecycle, as an ordered command sequence](#5-lifecycle-as-an-ordered-command-sequence)
6. [Exit codes](#6-exit-codes)
7. [Timeouts and retries](#7-timeouts-and-retries)
8. [Evidence and the evidence/ directory](#8-evidence-and-the-evidence-directory)
9. [First real cloud run per script](#9-first-real-cloud-run-per-script)
10. [Observed Phase 13 results: dry runs and plan reproducibility](#10-observed-phase-13-results-dry-runs-and-plan-reproducibility)

## 1. Purpose

The scripts under [`scripts/`](../scripts/README.md) are the reproducibility interface of
ScholarChain. Validation, packaging, Terraform planning, deployment, smoke testing, the bounded
pipeline, experiments, evidence archiving, and cleanup each have one source-controlled script, and
this page gives the order in which to run them.

GitHub Actions and CI are **not used and not configured** in this project. CI is optional: a
workflow could call these same scripts, but none exists, and the scripts stay the authoritative
interface (P13-R12; [`scripts/README.md`](../scripts/README.md)). The Phase 17 README will link
here and use the same commands.

Who may run what is set by the script-authority table in [`docs/agents.md`](agents.md). In short:

- **Agent-runnable** (local, no AWS state change): `check.sh` (any agent), `package.sh`,
  `verify-release-tree.sh`, `collect-evidence.sh`, and the read-only parts of `smoke-test.sh`.
  Under an agent, `smoke-test.sh` must be given `--terraform-outputs` (or `--api-endpoint`);
  otherwise it exits 4, because it would read the local Terraform state (section 5, step 8).
- **Human-only** (executor `none`): `deploy.sh`, `rollback.sh`, `run-bounded-pipeline.sh`,
  `run-experiment.sh`, `archive-evidence.sh`, `cleanup.sh`. Each refuses to run when the
  `CLAUDECODE` variable is set, in every mode including `--dry-run` and `--help` (exit 4,
  `STEP guard FAIL CLAUDECODE is set: ...`), so it runs only in the human's own terminal outside
  Claude Code. Each has a `--dry-run` mode that makes no AWS call and no network call
  (P13-R2). For `run-bounded-pipeline.sh` the dry run is also the default when `--execute` is not
  given.
- **`plan.sh`** is listed for `infra-engineer`, but it needs AWS credentials, and no agent holds
  credentials (P13-R1), so in practice the human runs it.

## 2. Prerequisites with versions

"Observed" is the version printed by `scripts/check.sh` step `tools` in the orchestrator's full
run of 2026-11-21 ([`check-01-output.txt`](agent-runs/phase-13/check-01-output.txt), lines 5 to
13; summary in [`check-evidence.txt`](agent-runs/phase-13/check-evidence.txt)), except Docker,
which `check.sh` does not use: its version is the one `package.sh` recorded in the Phase 13
package manifest ([`package-manifest.json`](agent-runs/phase-13/package-manifest.json),
`versions.docker`; [work order 05 report](agent-runs/phase-13/work-order-05-report.md)). "Pinned"
is the version the repository enforces.

| Tool | Needed for | Observed | Pinned by the repository |
|---|---|---|---|
| JDK 17, found through `JAVA_HOME` | `check.sh`, `package.sh` (sbt) | 17.0.21+9 (Temurin) | Java specification version 17 exactly: `sc_require_jdk17` in `scripts/lib/common.sh` exits 3 otherwise; the sbt build's JDK guard refuses any other JDK; `javaRelease = "17"` in [`project/Versions.scala`](../project/Versions.scala) |
| sbt | `check.sh`, `package.sh` | 1.13.1 (see note 1) | `sbt.version=1.13.1` in [`project/build.properties`](../project/build.properties), mirrored from `Versions.sbt`; the launcher fetches that version |
| Terraform | `check.sh` (fmt, init `-backend=false`, validate); `plan.sh` and the human-only apply scripts | 1.17.2 | `required_version = "= 1.17.2"` in [`infra/terraform/versions.tf`](../infra/terraform/versions.tf) |
| hashicorp/aws provider | Terraform | 6.70.0 (`check-01-output.txt`, lines 1259 to 1260) | `version = "= 6.70.0"` in `versions.tf`, plus the committed `.terraform.lock.hcl` (init runs `-lockfile=readonly`) |
| shellcheck | `check.sh` step `shell-lint` | 0.11.0 | not pinned |
| python3 | `check.sh` steps `schema-validation` (the standard-library structural meta-check, `python3 -I -c`) and `test-report` (JUnit XML parse) | 3.13.1 | not pinned |
| jq | every script | 1.7.1 (`jq-1.7.1-apple`) | not pinned |
| git | every script | 2.50.1 (Apple Git-155) | not pinned |
| bash | every script | 3.2.57 (macOS `/bin/bash`) | scripts are written for bash 3.2 or later (`scripts/lib/common.sh`, "Portability") |
| awk, find, grep, sed, shasum or sha256sum, curl | various scripts (`sc_require_tools` checks each script's list) | not recorded | not pinned |
| Docker (daemon running; builds `linux/arm64`) | `package.sh`; also `deploy.sh`, including its `--dry-run` (see note 2) | 29.4.0 (`package-manifest.json`, `versions.docker`, from the Phase 13 `package.sh` run) | not pinned; the build uses `docker build --platform linux/arm64` |
| AWS CLI v2 | human cloud steps only: `plan.sh`, `deploy.sh`, `rollback.sh`, `smoke-test.sh`, `run-bounded-pipeline.sh --execute`, `run-experiment.sh --execute`, `archive-evidence.sh --execute`, `cleanup.sh` | not recorded (no agent runs it) | not pinned by the repository. The AWS CLI User Guide states that `aws login` (the sign-in path in section 3) needs AWS CLI 2.32.0 or later (https://docs.aws.amazon.com/cli/latest/userguide/cli-configure-sign-in.html, "Prerequisites", checked 2026-11-21) |

Notes:

1. The sbt value printed by `check.sh` is read from `project/build.properties`
   (`scripts/check.sh`, step `tools`), not from the installed launcher, so it is the version the
   build runs, not the launcher version installed on the machine.
2. `scripts/deploy.sh` requires the `docker` tool in step `tools` and a running daemon in step
   `package-manifest` (`sc_require_docker_daemon`, then `docker image inspect` of the packaged
   image, its labels, and its local tag), and these checks also run in `--dry-run`, because a
   deploy pushes the exact local image that `package.sh` built. `rollback.sh` builds and pushes
   nothing and does not need Docker.
3. **8 GB RAM practice (P13-R5).** Run one heavy job at a time: never run a Docker build and an
   sbt process at the same time. `package.sh` runs its three builds one after another for this
   reason. Only one sbt process runs at a time (`CLAUDE.md`, standing sbt practice).
4. Network: `check.sh` needs the network only for dependency resolution (sbt artifacts, and the
   Terraform provider registry when the provider is not cached). It makes no AWS call and needs no
   credentials.

## 3. One-time AWS setup facts

Source: [`docs/spec/aws-account-setup.md`](spec/aws-account-setup.md) (human-owned, 2026-11-19).
Summary:

- Home Region **us-east-2** (Ohio). Regional services outside it are denied by the account's service
  control policy. Every script refuses any other `AWS_REGION` or `AWS_DEFAULT_REGION` (exit 4) and
  pins both to us-east-2.
- CLI sign-in: `aws login --profile scholarchain` gives temporary project credentials as
  AccountFullAccessRole. Re-run it when the session expires.
- **No IAM users and no long-term access keys.** The scripts refuse a static key (an access key ID
  that starts with `AKIA`, exit 4) and warn when the key ID does not start with `ASIA`.
- Tools that do not read login credentials directly (Terraform, the scripts) get them through the
  human's shell:

  ```text
  eval "$(aws configure export-credentials --profile scholarchain --format env)"
  ```

  This sets `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN` (and, when available,
  `AWS_CREDENTIAL_EXPIRATION`). No script passes a profile to any AWS call: the scripts unset
  `AWS_PROFILE` and `AWS_DEFAULT_PROFILE` and use only the exported credentials.
- The account has a $24 per month spend limit. The pipeline and experiment runners enforce an 8 USD
  per-run cap and a remaining-budget check against the cost ledger (section 5, steps 9 and 10).
- No agent holds or obtains AWS credentials (P13-R1). Every cloud step on this page is run by the
  human.

## 4. Terraform state

The `dev` environment uses **local** Terraform state on the operator's machine for the whole course
window (human ruling Q3). The human's rationale, quoted from
[`human-rulings.md`](agent-runs/phase-13/human-rulings.md), Q3:

> "single operator, short-lived environment; the Phase 12 gate requires the remote-state design to
> be documented, which it is, as the path for persistent environments."

What this means in practice (from `scripts/lib/common.sh`, `sc_backup_state` and `sc_tf_apply`,
and the script headers):

- The state file is `infra/terraform/terraform.tfstate`. It is gitignored (`*.tfstate*`).
- `deploy.sh` and `rollback.sh` copy the state after every apply, whether it succeeded, failed,
  timed out, or was interrupted by INT or TERM (the copy is made after Terraform has exited).
  `cleanup.sh` copies it before it deletes anything (`-cleanup.tfstate`) and again after its
  destroy apply (`-cleanup-destroy.tfstate`). The copies go to
  `~/scholarchain-tfstate-backups/<env>-<utc>-<git-sha12>-<script>.tfstate` (directory mode 700,
  file mode 600). Each prints `RESULT state_backup=<path> sha256=<hex>`. The content is never
  printed. If no state file exists, the script prints `RESULT state_backup=none sha256=none`.
- **Apply timeout: SIGTERM only, no upper bound after it** (P13-1-B08-7, P13-2-7;
  `sc_kill_grace_for`, `_sc_watchdog`, and `sc_tf_apply` in `scripts/lib/common.sh`).
  `terraform apply` (and the cleanup destroy apply) gets SIGTERM when it exceeds its 3600 s bound,
  and **never SIGKILL**. After the SIGTERM there is **no further bound**, by design: any automatic
  kill could cut Terraform off while it writes the local state, which no backend could restore.
  The script prints a `WARN` (wait; do not press Ctrl-C again; do not kill Terraform; if you must
  stop it, first copy `infra/terraform/terraform.tfstate` to a safe place), and repeats a `WARN`
  every 300 s (`SC_TF_STOP_NOTICE_SECONDS`) with the seconds since the SIGTERM while Terraform is
  still stopping. When Terraform has exited, the state is backed up and the step fails
  (`STEP <step> FAIL terraform apply timed out after 3600 s and stopped on SIGTERM (exit 124; ...)`,
  where `<step>` is `apply` in `deploy.sh` and `rollback.sh` and the destroy step in `cleanup.sh`);
  the script exits 1. Consequence: a hung Terraform keeps the script waiting indefinitely.
- **The one exception to the bounded-runtime and timeout rule (gate ruling 2).** Every other
  `aws`, `terraform`, Docker, HTTP, and local build call in the scripts has an upper bound
  (section 7; P13-R10; `CLAUDE.md`, "Bounded runtime"). The absence of
  an upper bound after the SIGTERM on `terraform apply` and on the cleanup destroy apply is **the
  one exception** to that rule. The human accepted it at the Phase 13 gate, because protecting the
  local state outranks the timeout rule ([`human-rulings.md`](agent-runs/phase-13/human-rulings.md),
  "Dry-run and plan results, and the gate rulings", ruling 2: "No time limit on terraform apply
  after SIGTERM: accepted. Protecting local state outranks the timeout rule; document it as the one
  exception in docs/reproduce.md."; [`carry-forward.md`](agent-runs/phase-13/carry-forward.md),
  row "P13-2-7 residual", closed at the gate).
- **INT (Ctrl-C) and TERM during an apply** are trapped by the script and **not forwarded**. The
  script prints a `WARN`, waits until Terraform has exited by itself, backs up the state, and exits
  1 with `STEP <step> FAIL interrupted by SIG<INT|TERM> during terraform apply (not forwarded); ...`.
  The apply runs in a background job that starts with INT ignored, so Ctrl-C cannot kill `tee` and
  break Terraform's output pipe. A Ctrl-C at the terminal also reaches Terraform itself, which then
  stops gracefully and writes its state; a second Ctrl-C makes Terraform exit at once and can lose
  state. A TERM sent to the script alone does not reach Terraform, which then runs the apply to its
  end. The `WARN` printed on the signal (`_sc_apply_on_signal`) and the timeout `WARN`
  (`_sc_watchdog`) both say **"Do not press Ctrl-C again"** (work order 18, P13-3-5).
- **Outputs file after a failed apply (work order 18, P13-3-1).** Before every failure exit of
  `sc_tf_apply` (a failed, timed-out, or interrupted apply or destroy apply), the script calls
  `sc_retire_outputs_file "<env>" "terraform apply did not complete"`: a previous
  `target/deploy/<env>-terraform-outputs.json` is renamed to
  `target/deploy/<env>-terraform-outputs.json.stale-<utc>`, so a copy that no longer matches the
  state cannot be passed as `--terraform-outputs`. This applies to `deploy.sh`, `rollback.sh`, and
  `cleanup.sh` (after a destroy, retiring the file is correct as well).
- **Interrupt while Terraform still exits 0 (work order 18, P13-3-1).** When a signal arrived
  during the apply but Terraform finished with exit 0 (for example, only a TERM reached the script,
  so Terraform ran the apply to its end), the script still exits 1, and the post-apply steps
  (`outputs`, the bootstrap image push, `verify`, `record`; in `cleanup.sh`, `remove-leftovers` and
  `verify`) do **not** run. The chosen behaviour, stated in the `sc_tf_apply` comment and the
  `deploy.sh`, `rollback.sh`, and `cleanup.sh` headers: the signal asks the script to stop, and the
  post-apply steps call AWS for up to 20 minutes. The output is, in this order, the
  `RESULT state_backup=...` line, the `EVIDENCE` of the apply, the outputs-file retirement, this
  exact `WARN` (from `sc_tf_apply`, `scripts/lib/common.sh`; `<outputs file>` is the path that
  `sc_outputs_file_path` prints for the environment):

  ```text
  WARN apply completed (exit 0) after an interrupt (SIG<INT|TERM>); the outputs file <outputs file> and the deployment record were NOT written, and the post-apply steps did not run; review the outputs with: terraform -chdir=infra/terraform output -json; then re-run verification: for deploy.sh or rollback.sh make a new plan with scripts/plan.sh from the clean tree (it should show no changes), approve it, and run the script again with it, which writes the outputs file and the record; for cleanup.sh run it again (remove-leftovers and verify did not run)
  ```

  and then `STEP <step> FAIL interrupted by SIG<INT|TERM> during terraform apply (not forwarded); ...`
  with exit 1. **Recovery:** review the outputs (`terraform -chdir=infra/terraform output -json`,
  human only); for `deploy.sh` or `rollback.sh`, make a new plan with `scripts/plan.sh` from the
  clean tree (it should show no changes), approve it (step 5), and run the script again with it,
  which writes the outputs file and the record; for `cleanup.sh`, run it again.
- **Operator procedure during an apply:** wait. If you have pressed Ctrl-C once, **do not press
  Ctrl-C again** (a second Ctrl-C makes Terraform exit at once and can lose the local state), and
  do not kill Terraform. If you must stop the apply anyway, first copy
  `infra/terraform/terraform.tfstate` to a safe place.
- Timeout watchdogs are registered in the script's temporary directory and stopped when their
  command ends or the script exits (`sc_stop_watchdogs`), so none outlives the script.
- The signal and watchdog paths, and the work order 18 changes, were checked by `bash -n` and
  `shellcheck` only (work order 14 report, risks; `bash -n` and `shellcheck -x` on `common.sh`,
  `deploy.sh`, `rollback.sh`, and `cleanup.sh` after work order 18,
  [phase-close report](agent-runs/phase-13/phase-close-report.md), section 2), not in a run. A dry
  run never starts `terraform apply` (the Phase 13 cleanup dry run prints the destroy apply only as
  `STEP terraform-destroy DRY-RUN`, [`dryrun-cleanup.txt`](agent-runs/phase-13/dryrun-cleanup.txt),
  lines 79 to 82), so the first real deploy is the first run that exercises the apply path
  (carry-forward "Runtime verification of the signal, watchdog, ECR-digest, outputs-file, and
  label paths", Phase 14 first deploy).
- `cleanup.sh` reads names from the local state and, as a fallback, finds leftovers by the tags
  `Project=scholarchain` and `Environment=<env>` (Resource Groups Tagging API, read-only).
- **No agent-run script reads the state.** After every successful apply, `deploy.sh` and
  `rollback.sh` write the non-sensitive Terraform outputs to `target/deploy/<env>-terraform-outputs.json`, and
  the other scripts take their resource names from that file (section 5, "The Terraform outputs
  file").
- There is **no remote-state bootstrap** step for `dev`. The remote-state design (S3 backend with
  the native lockfile, versioned, SSE-S3, one key per environment) is the path for persistent
  environments; see [`infra/terraform/README.md`](../infra/terraform/README.md), "Remote state
  design (persistent environments)", and
  [`infra/terraform/docs/infra-design.md`](../infra/terraform/docs/infra-design.md), section 5.
- **Agents never read the state file, its backups, or a saved plan file.** Agents take plan values
  from the human-recorded plan summary.

## 5. Lifecycle, as an ordered command sequence

All commands run from the repository root. `<NN>` is a two-digit phase number. Placeholders in angle
brackets are filled by the human; this page never writes the account ID and uses
`<12-digit account id>` instead. (The committed Phase 13 evidence does contain it: `plan.sh`
writes it into the plan summaries, and the recorded cleanup dry run prints it.) Environment
variables are given by name only.

Shared environment variables of every cloud step (the "AWS session variables" below):
`AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN` (required for real runs, not for
dry runs), `AWS_CREDENTIAL_EXPIRATION` (optional, logged only), `AWS_REGION` and
`AWS_DEFAULT_REGION` (optional; if set, they must be `us-east-2`). `AWS_PROFILE` and
`AWS_DEFAULT_PROFILE` are unset by the scripts. Scripts that write outside the repository also use
`HOME`.

### Recording the output of a command

The helpers write their `CMD`, `RETRY`, `WARN`, and log lines to **stderr** and keep stdout for
data (P13-1-B08-2; [`scripts/README.md`](../scripts/README.md), "Markers"). A plain `| tee` would
therefore lose those lines. Every prepared command that records its output uses both streams:

```text
<command> 2>&1 | tee docs/agent-runs/phase-<NN>/<name>.txt
```

For the Phase 13 human dry runs, `<name>` is `dryrun-<script>` (P13-R2). In a pipeline the shell
reports the exit code of `tee`, not of the script; run `set -o pipefail` first (bash and zsh) so
that the recorded exit code is the script's. The Phase 13 dry runs also appended the script's
own exit code with `echo "exit=${PIPESTATUS[0]}" | tee -a <file>` in bash
([phase-close report](agent-runs/phase-13/phase-close-report.md), section 3a); that is the
`exit=` line at the end of each `dryrun-*.txt` (section 10).

**Real runs in Phases 14 and 15 (gate ruling 5).** The human ruled that real-run logs go
**outside the repository**, to `~/scholarchain-runs/<phase>/<utc>-<script>.txt`, so that the
Git tree stays clean for the runners, and that `collect-evidence.sh` copies them into `evidence/`
afterwards ([`human-rulings.md`](agent-runs/phase-13/human-rulings.md), "Dry-run and plan
results, and the gate rulings", ruling 5). **The current scripts do not yet do either:** no
script writes to `~/scholarchain-runs/`, and `collect-evidence.sh` does not collect from it
(section 8 lists what it gathers). This is a Phase 14 carry-forward for `infra-engineer`
([`carry-forward.md`](agent-runs/phase-13/carry-forward.md), row "Real-run logs outside the
repository"). Until then, the human tees each real run to that path by hand, creating the
directory first (`tee` does not create directories), for example:

```text
mkdir -p ~/scholarchain-runs/<phase>
<command> 2>&1 | tee ~/scholarchain-runs/<phase>/<utc>-<script>.txt
```

The ruling does not fix the format of `<phase>` and `<utc>`. Agents read recorded output under
`docs/agent-runs/phase-<NN>/` or in the work order (`docs/agents.md`, script-authority notes), so
until `collect-evidence.sh` gathers these logs the human also copies each log there after the run.
The real-run commands in section 5 use this form; the dry-run commands keep the Phase 13 form.

Why outside the repository: `tee` creates its file before the script starts its checks, so a new
file under `docs/agent-runs/` is untracked when the script looks at the tree. `deploy.sh`,
`rollback.sh`, and `plan.sh` allow untracked files under `docs/agent-runs/`, but
`run-experiment.sh` (every mode, dry run included) and `run-bounded-pipeline.sh --execute` require
a fully clean tree, so for those the `tee` target must lie outside the repository in every case
(steps 9 and 10).

### The Terraform outputs file

`deploy.sh` and `rollback.sh` (human-run) write `target/deploy/<env>-terraform-outputs.json` in
their step `outputs`, **after every successful apply** (human ruling on the work order 10 open
items, item 3, in [`human-rulings.md`](agent-runs/phase-13/human-rulings.md); `sc_tf_outputs` and
`sc_save_outputs`, `scripts/lib/common.sh`):

- it holds the `terraform output -json` entries whose `sensitive` is `false`; every other output is
  dropped, and only the dropped names are printed (a `WARN` line), never their values.
  `infra/terraform/outputs.tf` has no sensitive root output today;
- it replaces the previous copy on every successful apply: it is the latest state of the outputs,
  not a record. It lies under the ignored `target/`, so it is not committed and does not make the
  tree dirty. The deployment record names it in `terraform_outputs_file`;
- the script prints `RESULT terraform_outputs_file=<path> outputs=<n> dropped_sensitive=<names> sha256=<hex>`;
- **stale file (`sc_retire_outputs_file`):** if `terraform output -json` fails after the apply,
  returns something other than a JSON object, or returns an empty document, the previous file is
  renamed to `target/deploy/<env>-terraform-outputs.json.stale-<utc YYYYmmddTHHMMSSZ>` with a
  `WARN` (do not pass it as `--terraform-outputs`), and the step fails (exit 1). If the rename
  itself fails, the `WARN` says the file is STALE and must be deleted or renamed before any use.
  With no previous file, nothing is renamed;
- **failed, timed-out, or interrupted apply (work order 18, P13-3-1):** the previous file is
  renamed to `.stale-<utc>` in the same way (`sc_retire_outputs_file "<env>" "terraform apply did
  not complete"` in `sc_tf_apply`), in `deploy.sh`, `rollback.sh`, and `cleanup.sh`, and no new
  file is written, also when an interrupted apply ended with Terraform exit 0 (section 4);
- in bootstrap mode (`--bootstrap-ecr`) it is written only when the targeted apply left root
  outputs; otherwise a previous file is renamed to `.stale-<utc>` in the same way, a `WARN` says
  the file was not written, the step continues, and the full deploy writes it.

It is the `--terraform-outputs` input of `smoke-test.sh`, `run-bounded-pipeline.sh`,
`run-experiment.sh`, and `archive-evidence.sh`, **for agents and for the human alike**, so that no
run reads the local state. Under `CLAUDECODE`, `smoke-test.sh` without `--terraform-outputs` or
`--api-endpoint` exits 4. For dry runs before any apply, use the placeholder document
[`scripts/config/terraform-outputs.dev.example.json`](../scripts/config/terraform-outputs.dev.example.json).

### Step 1. Clean-checkout check

- **Who:** the human, at the phase gate, after committing (P13-R7). Agents cannot commit, so they
  cannot produce a clean checkout.
- **Commands** (the exact form is printed in the Phase 13 phase-close report; this is its shape):

  ```text
  # verify the prerequisites of section 2 first
  "$JAVA_HOME/bin/java" -version     # must report 17
  sbt --version
  terraform version                  # 1.17.2
  shellcheck --version
  python3 --version
  jq --version
  git --version
  docker info                        # only needed for package.sh

  WORK="$(mktemp -d)"
  git clone <path or URL of the repository> "$WORK/ScholarChain"
  cd "$WORK/ScholarChain"
  set -o pipefail
  scripts/check.sh 2>&1 | tee "$WORK/check-clean-checkout.txt"
  ```

- **Environment variables:** `JAVA_HOME`.
- **Approval points:** none.
- **Evidence:** the recorded output; the human copies it under `docs/agent-runs/phase-<NN>/`.
- **Rollback behaviour:** nothing to roll back; the temporary clone can be deleted.

### Step 2. `scripts/check.sh`

- **Who:** either (executor `*`). By standing practice only the orchestrator runs the full check;
  other agents run `scripts/check.sh --skip-sbt`.
- **Command:** `scripts/check.sh [--env dev] [--skip-sbt]`
- **What it runs** (fixed order, stops at the first failed gate): `args`, `tools`, `json-config`,
  `hook-syntax`, `agent-files` (runs `.claude/hooks/validate-agent-files.sh`, which runs the hook
  tests), `shell-syntax`, `shell-lint`, `terraform-fmt`, `terraform-init` (`-backend=false`),
  `terraform-validate`, `schema-validation`, `sbt-check` (`sbt -batch check`), `test-report`,
  `result`. `--skip-sbt` skips `sbt-check` and `test-report` and marks the result as partial.
- **`schema-validation`** (P13-1-B08-12): every JSON Schema file under `prompts/schemas/`,
  `experiments/schema/`, and the module resource trees declares `$schema` and passes a structural
  meta-check (standard library only): a known draft URI, valid `type` names, `required` entries
  present in `properties`, patterns that compile with Python `re`, numeric and count keywords of
  the right type, non-empty `enum` and combinators, and resolvable local `$ref`, recursively. Not
  checked: the full official meta-schemas, unknown keywords, remote `$ref`, `format`, and
  ECMA-262 versus Python regular-expression differences (header of `check.sh`). Every
  `experiments/manifests/*.json` also passes the shared manifest validator in structure mode.
- **Environment variables:** `JAVA_HOME`.
- **Approval points:** none.
- **Evidence written:** none by the script (stdout, with `RESULT` lines such as
  `RESULT tests total=<n> passed=<n> failed=<n> errors=<n> skipped=<n>`). The orchestrator's
  Phase 13 run recorded exit 0 in 479 s, `total=1809 passed=1808 failed=0 errors=0 skipped=1`
  ([`check-evidence.txt`](agent-runs/phase-13/check-evidence.txt)). That run predates the work
  order 09 changes to `check.sh`; the work order 09 report records `scripts/check.sh --skip-sbt`
  exit 0 after them ([work order 09 report](agent-runs/phase-13/work-order-09-report.md),
  "Checks"). The test marker `.claude/.last-test-run` is written by sbt's `markTestRun` task
  inside `sbt check`.
- **Rollback behaviour:** read-only apart from build output in the ignored `target/` and
  `infra/terraform/.terraform/`; nothing to roll back.

### Step 3. `scripts/package.sh`

- **Who:** either: `infra-engineer` or `deploy-engineer` through a work order, or the human. Local
  only: no AWS call, no ECR login, no push.
- **Command:** `scripts/package.sh --env dev`
- **Environment variables:** `JAVA_HOME`. The Docker daemon must answer `docker info` within 20 s,
  else `STEP tools FAIL docker daemon not running` and exit 3.
- **What it does:** `sbt -batch packageJobs` (Hadoop and Spark assembly jars), then
  `sbt -batch services/assembly` and `docker build --platform linux/arm64`, one after another.
- **Clean or dirty:** "dirty" means a modified or untracked file outside `docs/agent-runs/` (the
  same rule as `plan.sh`). Clean: image tag `<git-sha>`, `"releasable": true`. Dirty: tag
  `<git-sha>-dirty`, `"releasable": false`, which `deploy.sh` refuses.
- **Image labels** (P13-1-B08-3): `org.scholarchain.git-sha=<sha>`,
  `org.scholarchain.dirty=<true|false>`, `org.scholarchain.releasable=<true|false>`, and
  `org.opencontainers.image.revision=<sha>`. `deploy.sh` checks the labels on the image itself, so
  a hand-edited manifest cannot make a dirty image releasable.
- **Approval points:** none. Run it at the exact commit that `plan.sh` planned.
- **Evidence written:** `target/package/<sha12>[-dirty]/package-manifest.json` (schema
  `scholarchain.package-manifest/1`: Git SHA, dirty, releasable, jars with sha256, image name, tag
  and image ID, platform, labels, tool versions), printed as `RESULT manifest=<path> sha256=<hex>`.
  The local image `scholarchain-dev-services:<tag>`.
- **Rollback behaviour:** an existing manifest directory is refused (exit 4) and never overwritten;
  to rebuild the same commit, remove `target/package/<sha12>[-dirty]/` (build scratch) first.
- **Phase 13 run** ([work order 05 report](agent-runs/phase-13/work-order-05-report.md)):
  `scripts/package.sh --env dev`, exit 0, on the uncommitted Phase 13 tree at
  `7fcb210ff858564520c7d88bad7c9bb0a4a37c50`. It produced a **dirty, non-releasable** manifest,
  `target/package/7fcb210ff858-dirty/package-manifest.json` (sha256
  `3fc65db75abd5a71b26e65b2ea6da6884747291f67b7e7a50ecc854454109c94`), archived by the
  orchestrator as [`package-manifest.json`](agent-runs/phase-13/package-manifest.json), and the
  local image `scholarchain-dev-services:7fcb210ff858564520c7d88bad7c9bb0a4a37c50-dirty`. That run
  predates the image labels, so `deploy.sh` would refuse its image even if it were clean; package
  again at the approved commit (work order 09 report, risks).

### Step 4. `scripts/plan.sh`

- **Who:** the human (needs AWS credentials; listed executor `infra-engineer`, but no agent holds
  credentials). Read-only on AWS; never applies; no `CLAUDECODE` refusal.
- **Command (full plan):**

  ```text
  scripts/plan.sh --env dev --phase <NN> --expect-account <12-digit account id>
  ```

  Options: `--plan-number <NN>` (refused if taken), `--out-dir <dir>` instead of `--phase`,
  `--image-tag <40-hex sha>` (rollback plans, step 12), `--deployment-trust-role-arn <arn>`
  (overrides the read-only lookup of the caller's role), `--target ecr-bootstrap` (first deploy,
  step 7).
- **Precondition:** commit first, so nothing outside `docs/agent-runs/` is modified or untracked.
  Otherwise the plan records `source_git_clean=false` and `deploy.sh` and `rollback.sh` refuse it.
- **Environment variables:** the AWS session variables.
- **Approval points:** the human reviews the summary and output before step 5.
- **Evidence written:**
  - `docs/agent-runs/phase-<NN>/plan-output-<NN>.txt`: the complete init and plan output;
  - `docs/agent-runs/phase-<NN>/plan-summary-<NN>.txt`: counts, deletes and replacements (stateful
    types flagged), IAM changes, `plan_file_sha256=`, `plan_normalized_digest=`, Git SHA, dirty
    flags, deployment trust ARN, account, Region, Terraform and provider versions;
  - `docs/agent-runs/phase-<NN>/plan-normalized-<NN>.txt`: one
    `address<TAB>actions<TAB>value-hash` line per resource change; its sha256 is the normalized
    digest, which is equal for two plans of the same commit, environment, account, and state
    (P13-R4), while `plan_file_sha256` differs because the plan file embeds a timestamp;
  - the binary plan `infra/terraform/plans/dev-<NN>-<sha12>.tfplan` (gitignored).
- **Rollback behaviour:** nothing changes in AWS. A failed plan exits 1 and the summary says
  `status: FAILED`.

### Step 5. Approve: the human writes and commits the approval record

- **Who:** the human only. Agents never write `releases/approvals/**` (ownership `human`, Phase 13
  ruling Q2 (3)).
- **File:** `releases/approvals/dev-<plan-sha12>.md`, where `<plan-sha12>` is the first 12 hex
  characters of `plan_file_sha256` from the plan summary.
- **Template.** `sc_verify_release_tree` (`scripts/lib/common.sh`), which `deploy.sh`,
  `rollback.sh`, and `verify-release-tree.sh` call, requires **exactly one** line for each key, in
  the form `<key>: <value>`:

  ```text
  plan_sha256: <64-hex plan_file_sha256 from plan-summary-NN.txt>
  env: dev
  account: <12-digit account id>
  region: us-east-2
  source_git_sha: <40-hex "git sha" from plan-summary-NN.txt>
  approved_by: <name>
  approved_utc: <ISO-8601, for example 2026-11-21T10:00:00Z>
  ```

  `plan_sha256` must equal `--approved-plan-sha256`; `account` must be 12 digits and equal
  `--expect-account`; `region` must be `us-east-2`; `source_git_sha` must equal the plan's source
  commit; `approved_by` must not be empty; `approved_utc` must be ISO-8601. Other lines are allowed
  and ignored.
- **Commit it.** The record must be tracked, committed at HEAD, and unmodified. Committing it moves
  HEAD past the planned commit; that is allowed (human ruling Q1) as long as every later commit and
  the net diff touch only `docs/agent-runs/` and exactly this record. The plan evidence under
  `docs/agent-runs/phase-<NN>/` may be committed in the same or another commit.
- **Evidence:** the committed record itself.
- **Rollback behaviour:** a wrong record is replaced by a new plan and a new record; any edit makes
  the record "modified" and the deploy is refused.

### Step 6. `scripts/verify-release-tree.sh`

- **Who:** an agent (`deploy-engineer` or `infra-engineer`), or the human. Read-only git only; no
  AWS call; it does not read the plan file.
- **Command:**

  ```text
  scripts/verify-release-tree.sh --env dev --source-sha <40-hex source_git_sha> --plan-sha256 <64-hex plan_file_sha256>
  ```

- **What it checks:** exactly the same function as `deploy.sh` and `rollback.sh`
  (`sc_verify_release_tree`): no modified or untracked file outside `docs/agent-runs/`; the approval
  record committed at HEAD and unmodified; HEAD equals the source SHA or descends from it through
  commits that touch only `docs/agent-runs/` and that record (at most 200 such commits); the record
  lines of step 5. It cannot check the plan's own sha256, `source_git_clean`, account, Region, or
  contents; `deploy.sh` and `rollback.sh` check those.
- **Environment variables:** none.
- **Approval points:** `deploy-engineer` prepares a deploy or rollback command only after exit 0.
- **Evidence written:** none (stdout, `RESULT release tree OK: ...`).
- **Rollback behaviour:** read-only.

### Step 7. `scripts/deploy.sh`

- **Who:** the human only, outside Claude Code (refuses under `CLAUDECODE`). `deploy-engineer`
  prepares the exact command and verifies the recorded output.
- **Dry run first:** add `--dry-run` to either command below and record it with `2>&1 | tee`. The
  dry run runs every local check (arguments, tools, Region variables, the dirty tree, the plan
  file's sha256 on the private copy, the approval record and release tree, the package manifest
  path and contents, the packaged image's labels and local tag) and prints every AWS, Terraform,
  Docker push, apply, outputs, and HTTP step as `STEP <name> DRY-RUN`. It takes the planned commit
  from the record's `source_git_sha`; the plan's contents are checked only in the real run.
- **Environment variables:** the AWS session variables (not needed for `--dry-run`); `HOME` (state
  backup).
- **Private plan copy** (P13-1-B08-5): at step `plan-checksum` the `--plan-file` is copied **once**
  into a mode-700 directory in the run's temporary directory (file mode 600). The checksum,
  `terraform show -json`, and `terraform apply` all use that copy, so a change to the original
  during the run (for example during the image push) has no effect. The deployment record names
  the original path. A missing plan file or a symbolic link exits 2.
- **Package manifest rule** (P13-1-B08-3, P13-2-6): `--package-manifest` must resolve to exactly
  `target/package/<sha12>/package-manifest.json` of this repository, where `<sha12>` is the first
  12 characters of the plan's `source_git_sha` (the Git commit that `package.sh` built), not of the
  plan file's sha256 (`deploy.sh`, header and step `package-manifest`). In this page, `<sha12>`
  in a package path always has this meaning, and `<plan-sha12>` (step 5) is the plan-file prefix
  used only for the approval record. (Physical path; a
  `-dirty` directory, a copy elsewhere, or a symbolic link is refused, exit 4). The manifest must
  be schema `scholarchain.package-manifest/1`, releasable, not dirty, of the plan's
  `source_git_sha` and of the environment, with image `scholarchain-dev-services:<sha>` and a
  sha256 image ID. Then the image itself is checked in the local Docker daemon
  (`sc_verify_packaged_image`): the labels `org.scholarchain.releasable=true`,
  `org.scholarchain.dirty=false`, and `org.scholarchain.git-sha=<plan source_git_sha>`, and the
  local tag `scholarchain-dev-services:<sha>` (never a `-dirty` tag) must resolve to the
  manifest's image ID. These checks run in `--dry-run` too.
- **ECR digest rule** (P13-1-B08-6): the packaged image is tagged `<ecr repository uri>:<sha>`
  and pushed. If the immutable tag already exists, the push is skipped only when the image under
  the tag is the packaged image, matched by one of three rules (`sc_ecr_digest_is_local`): (a) the
  local image's `RepoDigests` contain `<uri>@<ECR digest>`; (b) the ECR digest equals the local
  image ID (containerd image store); (c) the config digest of the ECR manifest (its
  `linux/arm64` entry for an index), read with the read-only `ecr batch-get-image`, equals the
  local image ID (classic image store). Otherwise the tag holds a different image and the deploy is
  refused (exit 4). After a push the digest in ECR is read again and checked the same way. The
  deployment record stores the digest (`pushed_digest`) and the rule used
  (`digest_match_rule`: `a`, `b`, or `c`).
- **Apply:** exactly the saved plan (the private copy), once, never planned again and never
  retried; bounded by 3600 s with SIGTERM only on expiry and no bound after it (the one exception
  to the timeout rule, gate ruling 2); INT and TERM trapped and not forwarded (section 4). While
  it runs: wait; do not press Ctrl-C again after a first Ctrl-C; if you must stop, first copy
  `infra/terraform/terraform.tfstate` to a safe place.
- **Refusals (exit 4):** plan sha256 differs from `--approved-plan-sha256`; record missing,
  untracked, modified, or with a mismatched line; `source_git_clean` not true; `image_tag` not equal
  to `source_git_sha`; environment, Region, `allowed_account_ids`, or trust role ARNs not matching;
  a dirty tree; HEAD outside the release-tree rule; caller account not equal to
  `--expect-account` or the record's account; a package manifest at any path other than
  `target/package/<sha12>/package-manifest.json`, not releasable, of another commit or
  environment, or whose image is not in the local Docker daemon, lacks the clean labels, or is not
  what the clean local tag resolves to; an existing ECR tag that holds a different image; a
  stateful delete or replacement without `--allow-stateful-destroy`.

#### 7a. First deploy (bootstrap variant, human ruling Q3 (d), B16-3)

Order, exactly (from the `deploy.sh` header, [`scripts/README.md`](../scripts/README.md), and
[`/deploy`](../.claude/commands/deploy.md)):

1. The human, from a clean tree, runs
   `scripts/plan.sh --env dev --phase <NN> --target ecr-bootstrap --expect-account <12-digit account id>`.
   The plan creates only the ECR repository, its lifecycle policy, and the 3 Secrets Manager secret
   containers (no secret versions or values).
2. At that commit, `scripts/package.sh --env dev` (agent executor or human) writes a releasable
   manifest with the clean image labels.
3. The human writes and commits `releases/approvals/dev-<plan-sha12>.md` for the bootstrap plan
   (step 5 template).
4. `deploy-engineer` runs `scripts/verify-release-tree.sh` (step 6) and prepares; the human runs:

   ```text
   scripts/deploy.sh --env dev --bootstrap-ecr --plan-file <plan file> --approved-plan-sha256 <plan_file_sha256> --package-manifest target/package/<sha12>/package-manifest.json --expect-account <12-digit account id> 2>&1 | tee ~/scholarchain-runs/<phase>/<utc>-deploy-bootstrap.txt
   ```

   Steps: `guard`, `args`, `tools`, `region`, `credentials`, `git-tree`, `plan-checksum`,
   `plan-verify`, `release-tree`, `package-manifest`, `account`, `emr-service-linked-role`,
   `apply`, `outputs`, `image-push`, `record`. It creates the EMR service-linked role (idempotent:
   the "has been taken in this account" error counts as success after a read-only `iam get-role`),
   applies, backs up the state, writes the outputs file if the targeted apply left outputs, and
   pushes the packaged image as `<ecr repository uri>:<sha>` under the ECR digest rule. A bootstrap
   plan with any other change is refused (exit 4).
5. The human puts the 3 secret values, outside Claude Code. No agent sees, prepares, or logs a value.
6. The human commits the bootstrap evidence and the deployment record, runs the full
   `scripts/plan.sh` from the clean tree and `scripts/package.sh` at that commit, and writes and
   commits the approval record for the full plan.
7. The normal deploy (7b).

There is no remote-state step (section 4).

#### 7b. Normal deploy

```text
scripts/deploy.sh --env dev --plan-file <plan file> --approved-plan-sha256 <plan_file_sha256> --package-manifest target/package/<sha12>/package-manifest.json --expect-account <12-digit account id> 2>&1 | tee ~/scholarchain-runs/<phase>/<utc>-deploy.txt
```

Steps: `guard`, `args`, `tools`, `region`, `credentials`, `git-tree`, `plan-checksum`,
`plan-verify`, `release-tree`, `package-manifest`, `account`, `image-push`,
`emr-service-linked-role`, `apply`, `outputs`, `verify`, `record`. It pushes the packaged image
(no rebuild; an existing immutable tag is not pushed again when the digest rule matches), applies
exactly the saved plan, backs up the state, writes
`target/deploy/dev-terraform-outputs.json`, checks that the output `image_tag` is `<sha>`, waits
for the ECS service to stabilize, checks that every running task uses the image tag `<sha>` and
that `GET <api_endpoint>/healthz` answers, and writes the record.

- **Approval points:** the committed approval record and `--approved-plan-sha256`.
  `--allow-stateful-destroy` only with the human's explicit approval of each stateful replacement.
- **Evidence written:** `releases/deployments/dev-<utc>-<sha12>.json` (schema
  `scholarchain.deployment-record/1`, kind `deploy` or `bootstrap-ecr`: plan file and sha256 and
  normalized digest, approval record, package manifest path, sha256, and image ID, ECR repository,
  repository URI, tag, pushed digest and digest match rule, the outputs file path, task definition
  ARN and revision, ECS cluster, service, and running count, API endpoint, state backup path and
  sha256, start and end UTC). **The human commits this record before the next plan**: an
  untracked file outside `docs/agent-runs/` makes the next plan `source_git_clean=false`. Also the
  state backup (section 4) and `target/deploy/dev-terraform-outputs.json` (not committed). The
  human tees the terminal output to `~/scholarchain-runs/<phase>/` (gate ruling 5) and copies it
  under `docs/agent-runs/phase-<NN>/` (section 5, "Recording the output of a command").
- **Rollback behaviour:** Terraform applies the saved plan once and nothing is retried. After a
  failed, timed-out, or interrupted (INT or TERM) apply the state is still backed up after
  Terraform has exited, a previous outputs file is renamed to `.stale-<utc>`, the script exits 1
  with evidence, and the human plans again from the current HEAD and approves a new plan. If the
  apply was interrupted but Terraform exited 0, the script still exits 1 with the `WARN` of
  section 4 and writes neither the outputs file nor the deployment record; the recovery is to
  review the outputs, make a new plan (it should show no changes), approve it, and run `deploy.sh`
  again. Returning the service to an earlier image is `rollback.sh` (step 12).

### Step 8. `scripts/smoke-test.sh`

- **Who:** either. Listed executors `infra-engineer`, `deploy-engineer`, `incident-responder`
  (read-only checks and the unauthenticated error path; needs AWS credentials, so only under a work
  order that authorizes read-only AWS access); the **paid** steps (`query`, `evidence`,
  `idempotency`) only by the human: with `SC_SMOKE_API_KEY` set under `CLAUDECODE`, step `query`
  fails with "refused under CLAUDECODE" and nothing is sent.
- **Command (agent, read-only checks):**

  ```text
  scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json --expect-sha <40-hex sha>
  ```

  Agents **must** pass `--terraform-outputs target/deploy/dev-terraform-outputs.json` (or
  `--api-endpoint <https url>`, which skips the AWS checks). Under `CLAUDECODE` without either,
  the script exits 4 before any Terraform command (human ruling Q3 (a)).
- **Command (human, release gate):** the gate needs the full result, so the human runs it with the
  paid steps and `--require-query`:

  ```text
  scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json --researcher <id-or-name> --expect-sha <40-hex sha> --require-query 2>&1 | tee ~/scholarchain-runs/<phase>/<utc>-smoke-test.txt
  ```

  with `SC_SMOKE_API_KEY` set in the human's shell.
- **Researcher for the real smoke test (gate ruling 8).** The real smoke test uses a researcher
  who is present in the loaded data, taken from the gold pairs, **not** the dry-run placeholder
  `Ada Lovelace` that the Phase 13 dry run used
  ([`dryrun-smoke-test.txt`](agent-runs/phase-13/dryrun-smoke-test.txt), line 2;
  [`human-rulings.md`](agent-runs/phase-13/human-rulings.md), "Dry-run and plan results, and the
  gate rulings", ruling 8). `deploy-engineer` prepares that command and the human runs it in
  Phase 14 ([`carry-forward.md`](agent-runs/phase-13/carry-forward.md)). Which gold-pair
  researcher is used is not yet chosen. The same ruling records that the Phase 15 pipeline run
  needs its own inputs configuration for the DBLP slice (step 9); the committed
  `scripts/config/bounded-pipeline.inputs.conf` names only 8 committed sample files, 199,067
  bytes ([`dryrun-run-bounded-pipeline.txt`](agent-runs/phase-13/dryrun-run-bounded-pipeline.txt),
  lines 7 and 28 to 36). `--require-query` without
  `SC_SMOKE_API_KEY` exits 2. The human also passes `--terraform-outputs`; without it the human's
  run reads `terraform output -json` from the local state (timed), which the script still allows
  outside Claude Code.
- **Dry run:** `--dry-run` needs `--terraform-outputs` or `--api-endpoint` (exit 2 otherwise),
  validates the inputs, and prints every request (key shown as `<redacted>`) and AWS call. Before
  the first apply, use the placeholder
  [`scripts/config/terraform-outputs.dev.example.json`](../scripts/config/terraform-outputs.dev.example.json).
- **Steps:** `args`, `tools`, `region`, `credentials`, `outputs`, `http-healthz`, `http-readyz`,
  `ecs`, `neptune`, `dynamodb`, `s3-vectors` (only with an outputs file), then with the key `query`
  (one bounded `POST /v1/query`, sync mode, 90 s, 1 MiB response limit), `evidence`
  (`GET /v1/evidence/<id>` of the first evidence ID), `idempotency` (the same request replayed with
  the same `Idempotency-Key`), then `error-path` (unauthenticated `POST /v1/query`, expected typed
  401 with a trace ID), `emr-network-leftovers`, `result`.
- **Result line** (P13-1-B08-13). The last line is one of:
  - `RESULT smoke=full`: the query, evidence, and idempotency steps all ran and passed, and the
    AWS checks ran;
  - `RESULT smoke=partial (<what was not run>)`, for example `(query not run)`,
    `(aws checks not run)`, or both separated by `; `: every check that ran passed, but not all
    ran. Exit 0, or exit 1 with `--require-query`;
  - `RESULT smoke=dry-run`: a dry run that passed its input checks.

  A failed check ends with `STEP result FAIL failed checks: ...` and exit 1 instead. Only
  `RESULT smoke=full` with exit 0 passes the release gate.
- **Environment variables:** `SC_SMOKE_API_KEY` (optional; enables the paid steps; never printed;
  passed to curl through a mode-600 header file); the AWS session variables (not for `--dry-run`).
- **Approval points:** none in the script; the paid query is human-run.
- **Evidence written:** none by the script (stdout, including `RESULT emr_network_leftovers=<n>`
  and the result line); the runner records the output under `docs/agent-runs/phase-<NN>/`.
- **Rollback behaviour:** read-only AWS checks; the paid query runs model and embedding calls
  (cost) and nothing in the script undoes it. On a failed smoke test after a deploy,
  `deploy-engineer` names the prior approved revision and the rollback goes through step 12.

### Step 9. `scripts/run-bounded-pipeline.sh`

- **Who:** the human only (refuses under `CLAUDECODE`). `deploy-engineer` prepares the command.
- **Dry run (the default; no AWS, network, or Terraform call):**

  ```text
  scripts/run-bounded-pipeline.sh --env dev --cost-ledger <cost ledger> --terraform-outputs target/deploy/dev-terraform-outputs.json --dry-run 2>&1 | tee docs/agent-runs/phase-<NN>/dryrun-run-bounded-pipeline.txt
  ```

- **Execute:**

  ```text
  scripts/run-bounded-pipeline.sh --env dev --cost-ledger <cost ledger> --terraform-outputs target/deploy/dev-terraform-outputs.json --execute --approval-ref <reference to the human approval record> 2>&1 | tee ~/scholarchain-runs/<phase>/<utc>-run-bounded-pipeline.txt
  ```

  For the Phase 15 run on the DBLP slice, pass its own `--inputs <file>`; that configuration does
  not exist yet (gate ruling 8; carry-forward owners `dataset-engineer` and `infra-engineer`).

  `--terraform-outputs` takes an optional file. With a file, the values come from it. Without a
  file, an execute run reads `terraform output -json` from the local state (timed), and a dry run
  leaves the values as placeholders. Use the outputs file of section 5 so that no run reads the
  state.

  Other options: `--stage hadoop` (the default and the only implemented stage), `--config <file>`
  (default `${XDG_CONFIG_HOME:-$HOME/.config}/scholarchain/bounded-pipeline.dev.conf`, outside the
  repository; `--execute` refuses a file inside the repository), `--inputs <file>` (default
  [`scripts/config/bounded-pipeline.inputs.conf`](../scripts/config/bounded-pipeline.inputs.conf)),
  `--label <text>` or `--run-id run-<32 hex>`, `--[no-]user-classpath-first`. The keys of the
  environment config are listed in
  [`scripts/config/bounded-pipeline.dev.example.conf`](../scripts/config/bounded-pipeline.dev.example.conf).
- **Cost ledger:** a file with exactly one line `CUMULATIVE_AWS_SPEND_USD=<decimal>`, for example
  [`docs/agent-runs/phase-13/cost-ledger.md`](agent-runs/phase-13/cost-ledger.md). Step `budget`
  refuses (exit 4) when the ledger is missing or ambiguous, the estimate exceeds 8 USD, or it
  exceeds the project cap (`SC_PROJECT_CAP_USD`, default and maximum 24) minus the recorded spend.
- **Environment variables:** the AWS session variables (`--execute`); `SC_*` configuration keys,
  which override the config file; `SC_PROJECT_CAP_USD` (optional, may only lower the cap);
  `XDG_CONFIG_HOME` and `HOME` (default config path).
- **Approval points:** `--approval-ref` (required with `--execute`; a reference string checked only
  for its characters, not against a committed file); a **fully clean Git tree** for `--execute`
  (`git status --porcelain` must print nothing; unlike `deploy.sh` there is no `docs/agent-runs/`
  exception); the budget check; the account check before any upload. Because the tree must be
  fully clean, the `tee` target of an execute run must lie outside the repository: `tee` creates
  its file when the pipeline starts, before the script checks the tree, so an untracked file under
  `docs/agent-runs/` would make the run refuse (exit 4). Copy the file into
  `docs/agent-runs/phase-<NN>/` after the run. The dry run has no clean-tree check, so its output
  may go to `docs/agent-runs/` directly.
- **Evidence written** (execute mode): `releases/pipeline-runs/dev-<run label>.json` (dataset
  snapshot, run label and run ID, cluster and step IDs, non-secret configuration, inputs with
  sha256, jar sha256, Git SHA, output locations, start and end UTC), written once at the end whether
  or not the run proved out; the human commits it before the next run. In S3: the label-based
  staging prefix and the job's `run_id=<id>/` outputs.
- **Rollback behaviour:** it never deletes or overwrites S3 data (every upload is a conditional put
  that fails if the key exists; an existing label or run ID is refused). It creates one transient
  EMR cluster with auto-termination and an idle timeout, and past the maximum runtime it terminates
  the cluster it created. A rerun uses a new label.

### Step 10. `scripts/run-experiment.sh`

- **Who:** the human only (refuses under `CLAUDECODE`). `experiment-engineer` prepares the command
  and later derives results from the raw data.
- **Commands:**

  ```text
  scripts/run-experiment.sh --env dev --manifest experiments/manifests/<id>.json --cost-ledger <cost ledger> --terraform-outputs target/deploy/dev-terraform-outputs.json --dry-run 2>&1 | tee <path outside the repository>/dryrun-run-experiment.txt
  scripts/run-experiment.sh --env dev --manifest experiments/manifests/<id>.json --cost-ledger <cost ledger> --terraform-outputs target/deploy/dev-terraform-outputs.json --execute [--run-id <id>] 2>&1 | tee ~/scholarchain-runs/<phase>/<utc>-run-experiment-<id>.txt
  ```

  Both modes check for a fully clean tree (below; the dry run runs every local check), and `tee`
  creates its file before the script checks the tree, so the `tee` target must lie outside the
  repository; copy it into `docs/agent-runs/phase-<NN>/` afterwards. (The Phase 13 dry run of the
  not-approved example was refused at step `manifest-approval`, exit 4, before any tree check, so
  its output could go to `docs/agent-runs/` directly; observed, section 10.) The script
  never runs Terraform; the outputs file is its only source of resource names.
- **Manifest:** must match
  [`experiments/schema/experiment-manifest.schema.json`](../experiments/schema/experiment-manifest.schema.json)
  and have `"approval": {"status": "approved", "record": "releases/approvals/dev-experiment-<id>.md"}`.
  A not-approved manifest is refused with exit 4, dry run included. The only Phase 13 manifest,
  [`experiments/manifests/example-query-load.json`](../experiments/manifests/example-query-load.json),
  is marked not-approved and is refused by design. Runner v1 implements the kinds `pipeline` and
  `query-load`; other kinds exit 4.
- **Experiment approval record** `releases/approvals/dev-experiment-<id>.md`, written and committed
  by the human, with exactly one line for each key (`sc_validate_experiment_manifest`,
  `scripts/lib/common.sh`; [`experiments/README.md`](../experiments/README.md)):

  ```text
  experiment_id: <id, equal to the manifest file name without .json>
  manifest_sha256: <64-hex sha256 of the committed manifest file>
  env: dev
  approved_by: <name>
  approved_utc: <ISO-8601>
  max_cost_usd: <number, equal to resource_limits.max_cost_usd>
  ```

  Any change to the manifest changes its sha256 and needs a new record.
- **Environment variables:** `SC_EXPERIMENT_API_KEY` (query-load with `--execute`; never printed);
  the AWS session variables (`--execute`).
- **Approval points:** the committed, unmodified manifest and approval record; the budget
  (`cost_estimate_usd <= max_cost_usd <= 8`, and `max_cost_usd` within the remaining budget of the
  ledger); a **fully clean Git tree** (no modified or untracked file at all); the configured EMR
  and ECS maxima in `infra/terraform/environments/dev.tfvars` within the manifest's limits.
- **Steps:** `guard`, `args`, `tools`, `manifest-structure`, `manifest-approval`, `kind`,
  `outputs`, `limits`, `region`, `credentials`, `run-id`, `account`, `run-dir`, `run`,
  `run-record`. Every refusal check (approval, budget, tree, Region, account) runs **before**
  `run-dir` creates the append-only raw directory (P13-1-B08-14).
- **Run status** (`run-record.json` field `status`, with an `expectations` object):

  | Status | Meaning | Exit |
  |---|---|---|
  | `completed` | query-load: every planned request was sent and answered HTTP 200; pipeline: the execution status is `SUCCEEDED` | 0 |
  | `partial` | query-load only: some requests answered 200 and some did not, or the deadline stopped the run before every planned request was sent; a `WARN` line is printed and the counts are recorded | 0 |
  | `failed` | query-load: no request answered 200; pipeline: any final status other than `SUCCEEDED`, including a stop at `max_duration_minutes` | 1 |

- **Failed-run record:** a run that aborts after `run-dir` created the raw directory (for example
  on a failed AWS call) still writes `run-record.json` with `status: failed` and
  `"aborted": {step, exit_code}` (an EXIT hook). A run is never silently discarded.
- **Evidence written:** `experiments/<id>/raw/<run-id>/run-record.json` (commit SHA, manifest
  sha256, approval record, resource limits, start and end UTC, Region, run IDs, resolved metric
  dimensions and locations, status, expectations) plus `requests.tsv` (query-load) or
  `execution.json` and `start-execution.json` (pipeline). Raw results are append-only: an existing
  run directory is refused (exit 4).
- **Rollback behaviour:** nothing is retried except read-only polls. A pipeline run past
  `max_duration_minutes` gets one `stop-execution`; the state machine's idle auto-termination ends
  the cluster. Failed runs are kept and reported; a rerun gets a new run ID.

### Step 11. `scripts/collect-evidence.sh`, then `scripts/archive-evidence.sh`

**11a. Collect (local).**

- **Who:** either (executor `*`). No AWS, network, or Terraform call.
- **Command:** `scripts/collect-evidence.sh [--env dev] [--phase <NN>]`
- **Steps:** `args`, `tools`, `discover`, `screen`, `name`, `destinations`, `write`, `checksums`,
  `ignore-check`.
- **Environment variables:** none.
- **Evidence written:** `evidence/<utc YYYYmmddTHHMMSSZ>-<git-sha12>/` with the copied files (every
  path segment `target` stored as `_target`), `index.json`, and `SHA256SUMS` (section 8).
- **Rollback behaviour:** an existing directory is refused; nothing is overwritten. On a secret
  pattern, a duplicate destination, or a destination that `.gitignore` would hide, nothing is
  written. If the `ignore-check` after writing fails, the directory is left for inspection and
  must not be committed.

**11b. Archive (cloud).**

- **Who:** the human only (refuses under `CLAUDECODE`). `deploy-engineer` prepares the command and
  verifies the archive.
- **Commands:**

  ```text
  scripts/archive-evidence.sh --env dev --evidence-dir evidence/<name> --terraform-outputs target/deploy/dev-terraform-outputs.json --dry-run 2>&1 | tee docs/agent-runs/phase-<NN>/dryrun-archive-evidence.txt
  scripts/archive-evidence.sh --env dev --evidence-dir evidence/<name> --terraform-outputs target/deploy/dev-terraform-outputs.json [--export-metrics --from <YYYY-MM-DDTHH:MM:SSZ> --to <YYYY-MM-DDTHH:MM:SSZ>] --execute 2>&1 | tee ~/scholarchain-runs/<phase>/<utc>-archive-evidence.txt
  ```

  `<name>` is `<utc>-<sha12>`, the name of a directory written by `collect-evidence.sh`.
- **What it does:** verifies every line of `SHA256SUMS` first (a missing, changed, or unlisted file
  is refused); with `--export-metrics` (window at most 14 days) exports the alarm and dashboard
  metrics into the new sibling directory `evidence/<name>-cloudwatch/`; uploads both directories to
  `s3://<reports bucket>/reports/evidence/<name>/` (and `.../<name>-cloudwatch/`). It only walks
  the directory and `SHA256SUMS`, so the `_target` mapping needs no special handling.
- **Environment variables:** the AWS session variables (`--execute`).
- **Approval points:** none beyond the human running it.
- **Evidence written:** `evidence/<name>-cloudwatch/` (with `queries.json`, `source.json`,
  `metric-data-<n>.json`, and its own `SHA256SUMS`) and the S3 copies. The dev reports bucket
  expires objects after 30 days, so the committed `evidence/` directory is the durable copy.
- **Rollback behaviour:** idempotent: an object with the same ETag is skipped; a different ETag is
  refused (exit 4); new objects use a conditional put that never overwrites. The collected
  directory is never modified. A dry run creates no directory.

### Step 12. `scripts/rollback.sh`

- **Who:** the human only (refuses under `CLAUDECODE`). An `incident-responder` may recommend a
  rollback; the orchestrator routes it through [`/rollback`](../.claude/commands/rollback.md);
  `deploy-engineer` prepares the command and verifies.
- **Rollback plan** (the human, at the current HEAD, from a clean tree):

  ```text
  scripts/plan.sh --env dev --phase <NN> --image-tag <earlier approved 40-hex sha> --expect-account <12-digit account id>
  ```

- **Approval:** the human writes and commits `releases/approvals/dev-<plan-sha12>.md` for the
  rollback plan (step 5 template; `source_git_sha` is the configuration commit that was planned, not
  the target image SHA). Then `scripts/verify-release-tree.sh` (step 6) against that source SHA.
- **Command** (add `--dry-run` first):

  ```text
  scripts/rollback.sh --env dev --to-sha <earlier approved 40-hex sha> --plan-file <rollback plan file> --approved-plan-sha256 <plan_file_sha256> --expect-account <12-digit account id> 2>&1 | tee ~/scholarchain-runs/<phase>/<utc>-rollback.txt
  ```

- **Steps:** `guard`, `args`, `tools`, `region`, `credentials`, `git-tree`, `plan-checksum` (the
  same private plan copy as `deploy.sh`), `plan-verify`, `release-tree`, `account`,
  `image-check`, `apply`, `outputs`, `verify`, `record`.
- **Checks:** the plan's `image_tag` equals `--to-sha`; `source_git_clean` is true; the plan changes
  only the ECS service (in-place update) and the ECS task definition (create or replace); anything
  else is refused (exit 4). The image `<ecr repository uri>:<to-sha>` must already exist in ECR;
  nothing is built or pushed.
- **Environment variables:** the AWS session variables (not for `--dry-run`); `HOME`.
- **Evidence written:** `releases/deployments/dev-<utc>-<to-sha12>.json` (kind `rollback`), which the
  human commits before the next plan; the state backup
  `~/scholarchain-tfstate-backups/dev-<utc>-<to-sha12>-rollback.tfstate`; and, after a successful
  apply, `target/deploy/dev-terraform-outputs.json` (replaced; if `terraform output -json` fails,
  or the apply itself fails, times out, or is interrupted, the previous file is renamed to
  `.stale-<utc>`, sections 4 and 5).
- **Apply:** the same `sc_tf_apply` as `deploy.sh`: 3600 s, SIGTERM only on expiry and no bound
  after it (the one exception to the timeout rule, gate ruling 2); INT and TERM trapped, not
  forwarded, state backed up after Terraform exits, then exit 1 (section 4). While it runs: wait;
  do not press Ctrl-C again after a first Ctrl-C; if you must stop, first copy
  `infra/terraform/terraform.tfstate` to a safe place.
- **Rollback behaviour:** a failed, timed-out, or interrupted apply leaves Terraform's partial
  state (backed up); the human plans again from the current HEAD and approves a new plan. Nothing
  is retried. An interrupted apply that Terraform finished with exit 0 still exits 1 and writes
  neither the outputs file nor the rollback record (section 4); the recovery is to review the
  outputs, make a new plan (it should show no changes), approve it, and run `rollback.sh` again.

### Step 13. `scripts/cleanup.sh`

- **Who:** the human only (refuses under `CLAUDECODE`), after reviewing the inventory. Agents
  prepare the command and verify the `REMAINING` lines.
- **Commands, in order:**

  ```text
  scripts/cleanup.sh --env dev --confirm-account <12-digit account id> --dry-run 2>&1 | tee docs/agent-runs/phase-<NN>/dryrun-cleanup.txt
  scripts/cleanup.sh --env dev --confirm-account <12-digit account id> --list-only 2>&1 | tee ~/scholarchain-runs/<phase>/<utc>-cleanup-inventory.txt
  scripts/cleanup.sh --env dev --confirm-account <12-digit account id> [--no-preserve-reports] [--keep-log-groups] 2>&1 | tee ~/scholarchain-runs/<phase>/<utc>-cleanup.txt
  ```

  `--dry-run` makes no AWS or Terraform call and prints the ordered steps with names from the
  naming conventions. `--list-only` makes real read-only calls, prints the destroy plan and the
  leftover inventory, and changes nothing.
- **Inventory** (read-only, printed in full first): `terraform plan -destroy`; ECR images; S3
  objects, versions, and delete markers; the Neptune staging prefix; Spark checkpoint directories;
  S3 Vectors indexes and bucket; EMR clusters; EMR-created VPC endpoints and security groups;
  service-created log groups; Neptune manual snapshots; resources still tagged
  `Project=scholarchain`, `Environment=dev`.
- **Confirmation:** `--confirm-account` must equal the caller account, checked before the inventory
  and again immediately before the first deletion. There is no interactive prompt.
- **Preservation policy:** (1) state backup before anything is deleted, and again after the
  destroy apply (section 4); (2) the `reports/` prefix (including `reports/evidence/`) is
  downloaded to `~/scholarchain-cleanup-preserve/<utc>/` unless `--no-preserve-reports`; (3) log
  groups keep their 7-day retention until the cleanup: record the export decision under
  `docs/agent-runs/` first (an `archive-evidence.sh --export-metrics` run, or a note that no export
  is needed); `--keep-log-groups` leaves them to expire; (4) the local `evidence/` directory is
  never touched.
- **Delete order:** empty the buckets, delete the images, terminate EMR clusters, remove the
  EMR-created network resources, apply the saved destroy plan (through `sc_tf_apply`: SIGTERM only
  on expiry and no bound after it; INT and TERM trapped and not forwarded; state backed up after
  Terraform exits; a failed, interrupted, or timed-out destroy apply retires a previous outputs
  file to `.stale-<utc>` and exits 1, also when an interrupted destroy ended with Terraform exit
  0, in which case `remove-leftovers` and `verify` do not run and the recovery is to run
  `cleanup.sh` again; section 4), remove the leftovers, then `verify` (`STEP verify OK`, or
  `REMAINING` lines and `STEP verify FAIL`). During the destroy apply: wait; do not press Ctrl-C
  again after a first Ctrl-C; if you must stop, first copy `infra/terraform/terraform.tfstate` to a
  safe place.
- **Environment variables:** the AWS session variables (not for `--dry-run`); `HOME`.
- **Evidence written:** the state backups, the preserved reports, and the terminal output, which the
  human tees to `~/scholarchain-runs/<phase>/` and copies under `docs/agent-runs/phase-<NN>/`
  (section 5, "Recording the output of a command").
- **Rollback behaviour:** **irreversible.** Deleted data is not recoverable from the script; only
  the preserved reports, the state backups, and the committed evidence remain. The tagging API can
  lag a deletion by minutes, so a `REMAINING` tagged resource may need a rerun to confirm.

## 6. Exit codes

Shared meaning (headers of every script and `scripts/lib/common.sh`; P13-R10):

| Code | Meaning |
|---|---|
| 0 | OK, including a dry run that passed every check |
| 1 | failure during execution |
| 2 | usage error |
| 3 | missing prerequisite (tool absent, wrong JDK, Docker daemon not running) |
| 4 | refused by policy (`CLAUDECODE`, dirty tree, approval missing or mismatched, wrong account or Region, budget, non-releasable package manifest, not-approved experiment manifest, unapproved environment) |

An unapproved `--env` value exits 4 in every script. A missing `--env` exits 2 where it is
required (every script except `check.sh` and `collect-evidence.sh`, where it is optional).
`sc_fail` without an explicit code exits 1. An unexpected error is reported by the ERR trap
(`EVIDENCE unexpected failure at <script> line <n> (exit <rc>): <command>`, then
`STEP <name> FAIL unexpected error (exit <rc>)`); the trap itself does not call `exit`, so under
`set -e` the script ends with that command's own non-zero status, which the script headers count
as exit 1 ("failure during execution") but which can be another value, for example 128 from a
failed `git` command. This is a reading of `sc_on_err` and `sc_init` in `scripts/lib/common.sh`,
not an observed result. It is review finding P13-3-2, carried to Phase 14 for `infra-engineer`
and `factory-engineer` (human ruling Q5; [`carry-forward.md`](agent-runs/phase-13/carry-forward.md)).

Because every script runs with `set -E`, a command substitution inherits the ERR trap. A command
whose non-zero exit is an expected outcome is therefore never run as the last command of a
`$(...)`; it runs as a plain command that writes a temporary file, or the substitution starts with
`trap - ERR` (P13-2-1, P13-2-2; [`scripts/README.md`](../scripts/README.md), "Markers"). Before
work order 14 this was not so in `collect-evidence.sh` (and, by the same mechanism, at the
P13-2-2 sites in `run-bounded-pipeline.sh` and `scripts/lib/common.sh`), and the collect-evidence
run 2 printed false `STEP ... FAIL` markers while the steps passed (section 8).

Per script, as stated in each script header and, for the apply paths, in `sc_tf_apply` of
`scripts/lib/common.sh` (the additions from work order 09 are in the
`smoke-test.sh`, `collect-evidence.sh`, `deploy.sh`, and `run-experiment.sh` rows; from work
order 14 in the `verify-release-tree.sh`, `deploy.sh`, `rollback.sh`, and `cleanup.sh` rows):

| Script | 0 | 1 | 2 | 3 | 4 |
|---|---|---|---|---|---|
| `check.sh` | all gates passed | a gate failed | usage | missing prerequisite (tool, JDK 17) | environment not approved |
| `package.sh` | OK | build failure | usage | tool, JDK, or Docker daemon missing (`STEP tools FAIL docker daemon not running`) | environment not approved; manifest directory exists |
| `plan.sh` | OK | failure, including a failed plan | usage (also a missing var file or output directory) | missing prerequisite | environment, Region, static key, account mismatch, plan number taken |
| `verify-release-tree.sh` | pass | failure during execution: a git command that fails (for example `git rev-list`, `git diff-tree`, or `git diff`; the step stops with the command's stderr as `EVIDENCE`), or an unexpected error | usage (also a malformed `--source-sha` or `--plan-sha256`) | git or awk missing | refused: dirty tree, planned commit not in the repository, record missing or mismatched, HEAD outside the rule, more than 200 commits after the planned commit |
| `collect-evidence.sh` | OK | failure, including a destination path that `.gitignore` would hide (checked before writing, nothing written) or a written path it hides (checked after writing) | usage | missing prerequisite | secret pattern found, total over 50 MB, output directory exists, two sources map to one destination, nothing to collect |
| `smoke-test.sh` | every check that ran passed (`RESULT smoke=full` or `smoke=partial`), or a clean dry run (`smoke=dry-run`) | a check failed, including the `CLAUDECODE` refusal of the paid query; with `--require-query`, a partial result | usage, bad input (dry run too), `--dry-run` without `--terraform-outputs` or `--api-endpoint`, `--require-query` without `SC_SMOKE_API_KEY`, a missing or malformed outputs file | missing prerequisite | environment, Region, static key, outputs of another environment, the `terraform output` path under `CLAUDECODE` (no `--terraform-outputs` and no `--api-endpoint`) |
| `deploy.sh` | success or clean dry run | failure (including a failed, timed-out, or INT- or TERM-interrupted apply, also when an interrupted apply ended with Terraform exit 0; a failed `terraform output` after the apply, with the previous outputs file renamed to `.stale-<utc>`; a failing git command in the release-tree check) | usage, plan file or package manifest missing or a symbolic link | missing prerequisite | refused by policy (section 5, step 7), including a manifest at any other path than `target/package/<sha12>/package-manifest.json`, an image without the clean labels or not behind the clean local tag, and an existing ECR tag that holds a different image |
| `rollback.sh` | success or clean dry run | failure (including a failed, timed-out, or INT- or TERM-interrupted apply, also when an interrupted apply ended with Terraform exit 0; a failed `terraform output` after the apply, with the previous outputs file renamed to `.stale-<utc>`; a failing git command in the release-tree check) | usage, plan file missing or a symbolic link | missing prerequisite | refused by policy, including a plan with changes outside the ECS service and task definition, or a missing target image |
| `run-bounded-pipeline.sh` | dry run printed, or execution proved | runtime failure | usage (also an unknown stage, a missing or malformed outputs file) | missing tool | refused precondition, invalid configuration, budget, dirty tree with `--execute`, a stage that is not implemented (`spark`, `graph`, `load`, `rag`, `all`) |
| `run-experiment.sh` | OK: run status `completed` or `partial` (with a `WARN`), or a clean dry run | failure, including run status `failed` (its `run-record.json` is still written) | usage | missing prerequisite | `CLAUDECODE`, not approved, record mismatch, budget, dirty tree, bounds, kind not implemented, unresolvable metric dimension, existing run directory, account or Region |
| `archive-evidence.sh` | OK | failure | usage (also a missing evidence directory) | missing prerequisite | `CLAUDECODE`, checksum mismatch, existing export directory, overwrite with different bytes, account or Region |
| `cleanup.sh` | success or clean dry run | failure (including a failed, timed-out, or INT- or TERM-interrupted destroy apply, also when an interrupted destroy ended with Terraform exit 0) | usage | missing prerequisite | `CLAUDECODE`, account or Region mismatch, static key |

Every human-only script exits 4 with `STEP guard FAIL CLAUDECODE is set: ...` when run under Claude
Code, before it parses any argument.

## 7. Timeouts and retries

Policy (P13-R10), implemented once in `scripts/lib/common.sh`; the full call-by-call audit is in
[`scripts/README.md`](../scripts/README.md), sections "Timeouts" and "Retries", and in the
[work order 04 report](agent-runs/phase-13/work-order-04-report.md), "Timeout and retry audit".

- Every `aws` and `terraform` call has a timeout through a portable bash timeout (`sc_timeout`;
  macOS has no `timeout(1)`): SIGTERM at the bound, SIGKILL 30 s later, exit 124. **Exception
  (P13-1-B08-7, P13-2-7):** `terraform apply` and `terraform destroy` get SIGTERM only, never
  SIGKILL, and there is **no upper bound** on the wait after the SIGTERM, so Terraform can finish
  its running operations and write the state. This is **the one exception** to the bounded-runtime
  and timeout rule, accepted by the human at the Phase 13 gate because protecting the local state
  outranks the timeout rule ([`human-rulings.md`](agent-runs/phase-13/human-rulings.md), gate
  ruling 2; section 4). The script prints a `WARN`, repeats it every 300 s
  (`SC_TF_STOP_NOTICE_SECONDS`) while Terraform is still stopping, waits for Terraform to exit,
  returns 124, and still backs up the state; the script then exits 1. INT and TERM sent to the
  script during an apply are trapped and not forwarded: the script waits for Terraform, backs up
  the state, retires a previous outputs file, and exits 1, also when Terraform exited 0
  (section 4). Watchdogs are stopped when their command ends and at exit,
  and check their registry file and target before every signal (no reused PID is signalled).
  Bounds:
  `aws` 120 s by default; `aws s3 cp` and `sync` 1800 s; `ecs wait services-stable` 1200 s;
  `emr wait cluster-terminated` 3600 s; other waits 1800 s; `terraform plan` 1800 s; `terraform
  apply` 3600 s; other `terraform` commands 600 s; `docker push` 1800 s; ECR login 120 s;
  `docker info`, tag, and image inspect 20 s; local builds 3600 s; HTTP 10 s for health checks
  and 90 s for the smoke query.
- Retries only for idempotent reads (`describe-*`, `get-*`, `list-*`, `head-*`, `batch-get-*`,
  `sts get-caller-identity`, `s3 ls`, `s3 cp` or `sync` from S3 to a local path), only on a timeout
  or transient error, at most 4 attempts with backoff 2, 4, 8 s, each printed **on stderr** as
  `RETRY <n>/<max> <step> <reason>` (including the conditional `put-object` retry of
  `archive-evidence.sh`, P13-2-8). Idempotent puts: the ECR push of an immutable tag (an existing
  tag counts as success only under the ECR digest rule of step 7) and the conditional `put-object`
  of `archive-evidence.sh`, each re-checked before a retry.
- Never retried: any `terraform` command, `create-*`, `delete-*`, `terminate-*`,
  `start-execution`, `stop-execution`, `emr create-cluster`, the pipeline's `put-object`, and every
  query.

## 8. Evidence and the evidence/ directory

**Decision (P13-R8):** `evidence/` is committed; it is not gitignored. Only small text evidence is
committed; binaries never are. `evidence/**` is owned by `generated` and has **two writers**, both
scripts; no tool call writes either path (P13-1-B08-10; [`docs/agents.md`](agents.md), non-agent
owners):

| Writer | Who runs it | Writes |
|---|---|---|
| `scripts/collect-evidence.sh` | any agent, the orchestrator, or the human | `evidence/<utc YYYYmmddTHHMMSSZ>-<git-sha12>/` |
| `scripts/archive-evidence.sh --export-metrics` | the human only | the sibling `evidence/<name>-cloudwatch/` |

The human commits it (Phase 13 ruling Q2 (4)).

`collect-evidence.sh` gathers files that already exist (it generates nothing):

- JUnit XML test reports, `**/target/test-reports/*.xml`;
- `docs/agent-runs/phase-*/plan-summary-*.txt` and `plan-normalized-*.txt`;
- `docs/agent-runs/phase-*/check-*evidence*.txt`;
- `target/package/*/package-manifest.json`;
- `experiments/manifests/*.json` and `experiments/*/raw/**/run-record.json`;
- `releases/pipeline-runs/*.json`;
- `releases/approvals/*.md` and `releases/deployments/*.json`.

`--phase <NN>` limits the `docs/agent-runs/` part to one phase. The outputs file
`target/deploy/<env>-terraform-outputs.json` is not gathered.

It excludes, by name and content, before anything is written:

- `.env*`, `*.pem`, `*.key`, `*.tfstate*`, `*.tfplan`, anything under `.terraform/`, `*.jar`, image
  tarballs (`*.tar`, `*.tar.gz`, `*.tgz`, `*.oci`), every extension other than `.txt`, `.md`,
  `.json`, `.xml`, `.csv`, symbolic links, and any file with a NUL byte;
- any file over 5 MB (a total over 50 MB is refused, exit 4);
- secret patterns (AWS access key IDs `AKIA` or `ASIA` plus 16 characters, the text
  `aws_secret_access_key`, a PEM header, an Anthropic key prefix): the script prints the path and
  pattern name only, never the match, writes nothing, and exits 4. No Voyage key prefix is checked,
  because none is documented for this project.

Each excluded file is listed as `EXCLUDED <path> <reason>`.

### Layout: the `_target` remapping (P13-1-B08-1)

`.gitignore` has `target/`, which matches at any depth. A copy stored as
`evidence/<dir>/modules/core/target/test-reports/x.xml` would be hidden from Git, missing from a
clean clone, and would make `archive-evidence.sh` refuse the directory there. So, in the
**destination only**, every path segment named exactly `target` becomes `_target`; nothing else
changes, and the source path is unchanged. Examples:

| Source | Destination below `evidence/<dir>/` |
|---|---|
| `modules/core/target/test-reports/x.xml` | `modules/core/_target/test-reports/x.xml` |
| `target/package/<sha12>/package-manifest.json` | `_target/package/<sha12>/package-manifest.json` |
| `experiments/manifests/<id>.json` | `experiments/manifests/<id>.json` (unchanged) |

The output directory holds the copied files under their mapped paths, `index.json` (schema
`scholarchain.evidence-index/1`: Git SHA, dirty flag, UTC, phase, the `path_mapping` rule, and per
file its `source`, `destination`, `remapped` flag, bytes, and sha256), and `SHA256SUMS`
(`shasum -a 256` format, one line per file of the directory, `index.json` included).
`archive-evidence.sh` verifies `SHA256SUMS` before it uploads.

### The ignore self-check

`collect-evidence.sh` checks every destination with `git check-ignore --no-index` (so the tracked
state does not matter) twice:

1. step `destinations`, before anything is written: every mapped destination, `index.json`, and
   `SHA256SUMS`. Two sources that map to one destination exit 4; any ignored destination exits 1.
   Both list the paths as `EVIDENCE` lines and write nothing;
2. step `ignore-check`, after writing: every file actually in the new directory. Any ignored path
   exits 1 with "do not commit"; the directory is left for inspection.

A `git check-ignore` failure itself (exit other than 0 or 1) fails the run with exit 1. Its exit 1
("nothing ignored") is the normal case: since work order 14 (P13-2-1) `ignored_paths` runs
`git check-ignore` as a plain command guarded by `|| rc=$?` that writes a temporary file, outside
any command substitution, so that exit no longer reaches the ERR trap. Before that fix, each of the
two checks printed a false `EVIDENCE unexpected failure ...` line and a false
`STEP <destinations|ignore-check> FAIL unexpected error (exit 1)` line, followed by
`STEP <step> OK` (run 2, below). A post-fix run prints neither line.

### Phase 13 runs

Source for every number below: [`collect-evidence-pointer.md`](agent-runs/phase-13/collect-evidence-pointer.md)
and the recorded output files it names. The documentation agent ran none of these commands.

**Which directory is committed (gate ruling 6).** The human ruled: "commit only the final
collect-evidence run made after these dry runs; delete all earlier evidence directories before the
commit" ([`human-rulings.md`](agent-runs/phase-13/human-rulings.md), "Dry-run and plan results,
and the gate rulings", ruling 6). So:

| Run | Directory | Fate |
|---|---|---|
| 4 (final) | `evidence/20261122T005935Z-7fcb210ff858/` | **committed**; the only Phase 13 evidence directory |
| 3 | `evidence/20261121T114130Z-7fcb210ff858/` | deleted by the human before the commit |
| 2 | `evidence/20261121T110137Z-7fcb210ff858/` | deleted by the human before the commit |
| 1 | `evidence/20261121T095648Z-7fcb210ff858/` | deleted by the human before the commit |

The directories are generated (`evidence/**`), so no tool call may remove them; the human deletes
them. All four existed when this page was updated (`ls evidence/`).

The Phase 13 dry-run outputs (`dryrun-*.txt`) are committed under
[`docs/agent-runs/phase-13/`](agent-runs/phase-13/) and are **not** part of the collected set:
`collect-evidence.sh` gathers none of them (the list at the top of this section).

#### Run 4 (final; the committed run)

The orchestrator ran
`scripts/collect-evidence.sh --phase 13 > docs/agent-runs/phase-13/collect-evidence-04-output.txt 2>&1`
on 2026-11-22 at 00:59:35Z, after the human's dry runs and plan-03 and plan-04; exit 0, with no
`FAIL`, `EVIDENCE`, or `WARN` line
([`collect-evidence-04-output.txt`](agent-runs/phase-13/collect-evidence-04-output.txt);
[`collect-evidence-pointer.md`](agent-runs/phase-13/collect-evidence-pointer.md), "Run 4"):

| Item | Value |
|---|---|
| Directory | [`evidence/20261122T005935Z-7fcb210ff858/`](../evidence/20261122T005935Z-7fcb210ff858/) |
| Collected files | 152 (`RESULT ... files=152`), of which 146 were remapped from `target` to `_target` (`destinations: 152 file(s), 146 remapped (target -> _target), none ignored by git`) |
| Files on disk | the 152 collected files plus `index.json` and `SHA256SUMS` |
| What was collected | 145 JUnit test reports; `plan-summary-03.txt`, `plan-summary-04.txt`, `plan-normalized-03.txt`, `plan-normalized-04.txt`; `check-evidence.txt`; the package manifest; the example experiment manifest (pointer, "Run 4") |
| Bytes collected | 1,079,233 (`RESULT ... bytes=1079233`) |
| `git_sha`, `dirty` | `7fcb210ff858564520c7d88bad7c9bb0a4a37c50`, `true` (collected before the Phase 13 commit) |
| `index.json` sha256 | `9ff3335aa64ef9476c1119293e796fc4ea9173dcfeecedb5227bb4a26fb94430` |
| `SHA256SUMS` sha256 | `d7d337d4748bbbd8c5dc098d2c9071ffffc27390e198c150914ea6e9655b141c` |
| Steps | all 9 `STEP` lines `OK` (`args`, `tools`, `discover`, `screen`, `name`, `destinations`, `write`, `checksums`, `ignore-check`); `git check-ignore --no-index: no written path under evidence/20261122T005935Z-7fcb210ff858 is ignored` |
| Orchestrator checks | `shasum -a 256 -c SHA256SUMS --quiet` exit 0; `git status --porcelain --ignored` lists ignored paths only under run 1 (pointer, "Run 4") |

#### Run 1 (superseded; deleted before the commit)

The orchestrator ran `scripts/collect-evidence.sh --phase 13` on 2026-11-21 at 09:56:48Z, exit 0
([`collect-evidence-output.txt`](agent-runs/phase-13/collect-evidence-output.txt);
[`collect-evidence-pointer.md`](agent-runs/phase-13/collect-evidence-pointer.md)). It wrote
`evidence/20261121T095648Z-7fcb210ff858/`: 148 files, 1,022,734 bytes, `git_sha`
`7fcb210ff858564520c7d88bad7c9bb0a4a37c50`, `dirty=true`; `index.json` sha256
`b46c3d8e32fab39fbdcf77c720cd304e42dbf638ede7d3ad41e1300a2df27f7e`, `SHA256SUMS` sha256
`9b31228d250ae139d8d2078484479f6a4e63fcad85444c11de917f0f619cadd9`. Its output shows the steps
`args`, `tools`, `discover`, `screen`, `write`, and `checksums`: the run **predates** the work
order 09 fix, so it has no `destinations` or `ignore-check` step and no `_target` mapping. The
review found that `git add evidence/` would commit only 4 of its 148 files
([review report](agent-runs/phase-13/review-report.md), P13-1-B08-1).

#### Run 2 (after the work order 09 path fix; shows false FAIL markers; deleted before the commit)

The orchestrator ran
`scripts/collect-evidence.sh --phase 13 > docs/agent-runs/phase-13/collect-evidence-02-output.txt 2>&1`
on 2026-11-21 at 11:01:37Z, after check-03; exit 0
([`collect-evidence-02-output.txt`](agent-runs/phase-13/collect-evidence-02-output.txt)). It wrote
`evidence/20261121T110137Z-7fcb210ff858/`:

| Item | Value |
|---|---|
| Collected files | 148 (`RESULT ... files=148`), of which 146 were remapped from `target` to `_target` (`destinations: 148 file(s), 146 remapped`) |
| Files on disk | 150: the 148 collected files plus `index.json` and `SHA256SUMS` |
| Bytes collected | 1,023,184 (`RESULT ... bytes=1023184`) |
| `git_sha`, `dirty` | `7fcb210ff858564520c7d88bad7c9bb0a4a37c50`, `true` (Phase 13 uncommitted) |
| `index.json` sha256 | `185db3725cd2c54664a0da37c94c21e8d7f77f1ae66d8491b4975c7d2db52bd6` |
| `SHA256SUMS` sha256 | `68b929c75f476fa9f6011de3a32ba0f11b83f0b9617ecbd7ff80bdbaa18ac460` |
| Orchestrator checks | `shasum -a 256 -c SHA256SUMS --quiet` exit 0; `git status --porcelain --ignored` shows the directory as untracked (`??`), not ignored |

The output of run 2 shows **false FAIL markers**. In step `destinations` and again in step
`ignore-check` it prints

```text
EVIDENCE unexpected failure at collect-evidence line 93 (exit 1): tr '\000' '\n'
STEP <step> FAIL unexpected error (exit 1)
```

and then the step's normal log line and `STEP <step> OK`; the run exits 0 and its directory
passes the checksum and ignore checks above. The markers came from defect P13-2-1 (the ERR trap,
inherited by a command substitution under `set -E`, fired on the expected exit 1 of
`git check-ignore`), fixed in work order 14
([review report](agent-runs/phase-13/review-report.md), round 2;
[work order 14 report](agent-runs/phase-13/work-order-14-report.md)). Run 2 predates that fix, so
its `STEP` markers are not reliable evidence; its numbers above are.

#### Run 3 (after work order 14; superseded by run 4; deleted before the commit)

The orchestrator ran
`scripts/collect-evidence.sh --phase 13 > docs/agent-runs/phase-13/collect-evidence-03-output.txt 2>&1`
on 2026-11-21 at 11:41:30Z, after check-04; exit 0
([`collect-evidence-03-output.txt`](agent-runs/phase-13/collect-evidence-03-output.txt)). All 9
`STEP` lines are `OK` and there is no `FAIL`, `EVIDENCE`, or `WARN` line, so the P13-2-1 false
markers of run 2 are gone (observed). It wrote `evidence/20261121T114130Z-7fcb210ff858/`: 148
collected files (146 remapped) plus `index.json` and `SHA256SUMS`, 1,023,796 bytes, `dirty=true`;
`index.json` sha256 `a5efae114b2f64ae47e546e57f82b4d464c0ddb5403460d1f634915a309edef3`,
`SHA256SUMS` sha256 `8731b26df2d4328a2cf48b8bcc94d9af505c9fc16325b6005d8f9fff822a6812`. It
predates plan-03 and plan-04, so it holds no plan summary. The human's `archive-evidence.sh`
dry run verified this directory (section 10), not run 4.

## 9. First real cloud run per script

P13-R1: no AWS and no paid API in Phase 13. Phase 13 runs only local steps and the human dry runs.
The first real run of each script (from the
[work order 04 report](agent-runs/phase-13/work-order-04-report.md), "Per-script inventory",
updated with the Phase 13 runs recorded since):

| Script | First real run | Notes |
|---|---|---|
| `check.sh` | Phase 13 (local) | orchestrator runs check-01 to check-04, all exit 0 ([phase-close report](agent-runs/phase-13/phase-close-report.md), section 2) ([`check-evidence.txt`](agent-runs/phase-13/check-evidence.txt)); `--skip-sbt` exit 0 after the work order 09 changes ([work order 09 report](agent-runs/phase-13/work-order-09-report.md)); clean-checkout run by the human at the gate |
| `package.sh` | Phase 13 (local) | done: work order 05, exit 0; dirty, non-releasable manifest, image without the work order 09 labels ([work order 05 report](agent-runs/phase-13/work-order-05-report.md)); a releasable package is built at the approved commit |
| `verify-release-tree.sh` | Phase 14 | needs a committed approval record |
| `collect-evidence.sh` | Phase 13 (local) | four runs, all exit 0 (section 8). Runs 1 to 3 are deleted before the commit. Run 4, 2026-11-22T00:59:35Z: 152 files, no `FAIL`, `EVIDENCE`, or `WARN` line; the only committed directory (gate ruling 6) |
| `plan.sh` | Phase 13 | done by the human: plan-03 and plan-04 (read-only AWS calls), both `add=173 change=0 destroy=0`, equal `plan_normalized_digest`, different `plan_file_sha256`; `source_git_clean=false`, review only (section 10) |
| `deploy.sh` | Phase 14 | Phase 13 dry run by the human: exit 4, refused at `git-tree` (dirty tree), as expected (section 10) |
| `rollback.sh` | Phase 14 | Phase 13 dry run by the human: exit 4, refused at `git-tree` (dirty tree), as expected (section 10) |
| `smoke-test.sh` | Phase 14 | Phase 13 dry run by the human: exit 0, `RESULT smoke=dry-run` (section 10); the release-gate run uses `--require-query` and a researcher from the gold pairs (gate ruling 8) |
| `run-bounded-pipeline.sh` | Phase 14/15 | Phase 13 dry run by the human: exit 0 (section 10); the Phase 15 DBLP-slice run needs its own inputs configuration (gate ruling 8) |
| `run-experiment.sh` | Phase 15 | Phase 13 dry run by the human: exit 4, the not-approved example refused at `manifest-approval`, as expected (section 10) |
| `archive-evidence.sh` (upload) | Phase 15 | Phase 13 dry run by the human: exit 0 on the run 3 directory (section 10) |
| `cleanup.sh` | Phase 15 | Phase 13 dry run by the human: exit 0 (section 10) |

The dry-run results are now observed: section 10 gives each recorded exit code and final line.
No real (non-dry) run of a human-only script has taken place; none of them has exercised AWS.

## 10. Observed Phase 13 results: dry runs and plan reproducibility

Every value below is copied from the recorded files linked in each row. The documentation agent
ran none of these commands; it read the files. The human reported the same exit codes and plan
values in [`human-rulings.md`](agent-runs/phase-13/human-rulings.md), "Dry-run and plan results,
and the gate rulings" ("All as expected"; "Reproducibility confirmed").

### 10.1 Dry runs (P13-R2)

The human ran the seven dry runs on 2026-11-22 at about 00:51Z (the smoke-test idempotency key
`smoke-20261122T005106Z-...` and the pipeline run label `smoke-dev-20261122T005103Z-...` carry
the time), in bash, outside Claude Code, from the repository root, with `set -o pipefail` and
`D=docs/agent-runs/phase-13`. No file under `scripts/` is newer than the dry-run files (a `find`
with `-newer docs/agent-runs/phase-13/dryrun-smoke-test.txt` over `scripts/` lists none), so the
dry runs exercised the scripts as they stand after work order 18. The recorded files hold the script output and a final
`exit=<code>` line, not the command line. The commands below are the ones the human was given in
the [phase-close report](agent-runs/phase-13/phase-close-report.md), section 3a; each ended with
`2>&1 | tee $D/dryrun-<script>.txt; echo "exit=${PIPESTATUS[0]}" | tee -a $D/dryrun-<script>.txt`,
omitted here. The account ID is replaced by `<12-digit account id>` on this page.

| Script | Command (from the phase-close report, section 3a) | Exit | Final STEP or RESULT line | Output |
|---|---|---|---|---|
| `deploy.sh` | `scripts/deploy.sh --env dev --dry-run --plan-file infra/terraform/plans/dev-02-2c88ced4ec89.tfplan --approved-plan-sha256 824e9ec7bcab22d26290718ad6501a0148bba477a6dad7813f75001195a7e307 --package-manifest target/package/7fcb210ff858-dirty/package-manifest.json --expect-account <12-digit account id>` | 4 (expected refusal: dirty tree) | `STEP git-tree FAIL the Git tree is dirty: modified or untracked files outside docs/agent-runs/; commit or remove them first` | [`dryrun-deploy.txt`](agent-runs/phase-13/dryrun-deploy.txt), lines 351 to 352 |
| `rollback.sh` | `scripts/rollback.sh --env dev --dry-run --to-sha 7fcb210ff858564520c7d88bad7c9bb0a4a37c50 --plan-file infra/terraform/plans/dev-02-2c88ced4ec89.tfplan --approved-plan-sha256 824e9ec7bcab22d26290718ad6501a0148bba477a6dad7813f75001195a7e307 --expect-account <12-digit account id>` | 4 (expected refusal: dirty tree) | `STEP git-tree FAIL the Git tree is dirty: modified or untracked files outside docs/agent-runs/; commit or remove them first` | [`dryrun-rollback.txt`](agent-runs/phase-13/dryrun-rollback.txt), lines 351 to 352 |
| `run-experiment.sh` | `scripts/run-experiment.sh --env dev --dry-run --manifest experiments/manifests/example-query-load.json --cost-ledger $D/cost-ledger.md --terraform-outputs scripts/config/terraform-outputs.dev.example.json` | 4 (expected refusal: not approved) | `STEP manifest-approval FAIL refused: approval.status is 'not-approved': only approved manifests are executed (P13-R9)` | [`dryrun-run-experiment.txt`](agent-runs/phase-13/dryrun-run-experiment.txt), lines 11 to 12 |
| `run-bounded-pipeline.sh` | `scripts/run-bounded-pipeline.sh --env dev --dry-run --cost-ledger $D/cost-ledger.md --config scripts/config/bounded-pipeline.dev.example.conf --terraform-outputs scripts/config/terraform-outputs.dev.example.json` | 0 | `[run-bounded-pipeline] RESULT dry-run complete; no AWS, network, or terraform call was made. Re-run with --execute --approval-ref <ref> after human approval.`, then `STEP 13-result OK` | [`dryrun-run-bounded-pipeline.txt`](agent-runs/phase-13/dryrun-run-bounded-pipeline.txt), lines 132 to 134 |
| `archive-evidence.sh` | `scripts/archive-evidence.sh --env dev --dry-run --evidence-dir evidence/20261121T114130Z-7fcb210ff858 --terraform-outputs scripts/config/terraform-outputs.dev.example.json` | 0 | `RESULT dry run complete: evidence/20261121T114130Z-7fcb210ff858 matches SHA256SUMS; nothing was exported or uploaded` | [`dryrun-archive-evidence.txt`](agent-runs/phase-13/dryrun-archive-evidence.txt), lines 332 to 333 |
| `cleanup.sh` | `scripts/cleanup.sh --env dev --confirm-account <12-digit account id> --dry-run` | 0 | `RESULT dry run complete: no AWS call was made; the local evidence/ directory is never touched` | [`dryrun-cleanup.txt`](agent-runs/phase-13/dryrun-cleanup.txt), lines 90 to 91 |
| `smoke-test.sh` | `SC_SMOKE_API_KEY=placeholder-not-a-key scripts/smoke-test.sh --env dev --dry-run --terraform-outputs scripts/config/terraform-outputs.dev.example.json --researcher "Ada Lovelace" --require-query` | 0 | `RESULT smoke=dry-run` | [`dryrun-smoke-test.txt`](agent-runs/phase-13/dryrun-smoke-test.txt), lines 62 to 63 |

What the files show beyond the exit codes:

- **`deploy.sh` and `rollback.sh`** stop at step `git-tree`, the first refusal, after `args`,
  `tools`, `region`, and `credentials` passed (the three `WARN ... is not set; the real run would
  refuse` credential lines are expected in a dry run). The `EVIDENCE` block lists every modified
  and untracked file outside `docs/agent-runs/` (lines 16 to 350). Because the run stops there,
  the later local checks (`plan-checksum`, the approval record and `release-tree`, and for
  `deploy.sh` the dirty package manifest and its image) were **not reached**: their refusals are
  still expectations, not observed results. The phase-close report expected the dirty package and
  the missing approval record "to be refused as well"; the dry run does not show that.
- **`run-experiment.sh`** passes `args`, `tools`, and `manifest-structure`
  (`experiment_id=example-query-load kind=query-load spec_experiment=D approval=not-approved`) and
  is refused at `manifest-approval`, before any tree, budget, or outputs check.
- **`run-bounded-pipeline.sh`** runs every step from `00-arguments` to `13-result` with
  `DRY-RUN` lines. It prints `WARN`s for the in-repository example config (`--execute would
  refuse`), the unset credentials, the `CHANGE_ME` placeholders (`SC_AWS_ACCOUNT_ID`,
  `SC_COST_USD_PER_INSTANCE_HOUR`, `SC_COST_CAP_USD`), and the dirty tree (`--execute would
  refuse`). The budget step passed against the Phase 13 ledger (`RESULT budget ok: 8 USD <= 24.00
  USD remaining`, line 85). The inputs were the 8 sample files of
  `scripts/config/bounded-pipeline.inputs.conf`, 199,067 bytes (lines 28 to 36).
- **`archive-evidence.sh`** verified `149 file(s) match SHA256SUMS` for the **run 3** directory
  (line 7), which is deleted before the commit (section 8); the committed run 4 directory was not
  dry-run archived in Phase 13.
- **`cleanup.sh`** prints the full ordered inventory, preserve, delete, destroy, and verify steps as
  `DRY-RUN` lines, including the state backup before deletion (line 62) and the destroy apply with
  "SIGTERM only (no SIGKILL)" (lines 80 to 81).
- **`smoke-test.sh`** prints every request with the key shown as `<redacted>`
  (`api_key=present (value not printed)`, line 2), the query, evidence, idempotency, and
  unauthenticated 401 steps, and the AWS checks, all as `DRY-RUN`. It used the placeholder
  researcher `Ada Lovelace`; the real smoke test uses a researcher from the gold pairs (step 8,
  gate ruling 8).

### 10.2 Plan reproducibility (P13-R4)

The human ran `scripts/plan.sh --env dev --phase 13 --plan-number 03 --expect-account <12-digit
account id>` and the same command with `--plan-number 04`, at the same HEAD, with temporary
credentials (phase-close report, section 3b). Values from the two summaries:

| Field | plan-03 | plan-04 |
|---|---|---|
| Summary | [`plan-summary-03.txt`](agent-runs/phase-13/plan-summary-03.txt) | [`plan-summary-04.txt`](agent-runs/phase-13/plan-summary-04.txt) |
| `status` | `OK (terraform plan exit 0; errored=false)` | `OK (terraform plan exit 0; errored=false)` |
| `utc` | `2026-11-22T00:58:11Z` | `2026-11-22T00:58:23Z` |
| `git sha` | `7fcb210ff858564520c7d88bad7c9bb0a4a37c50` | `7fcb210ff858564520c7d88bad7c9bb0a4a37c50` |
| `git dirty`; `source_git_clean` | `true`; `false` | `true`; `false` |
| counts | `add=173 change=0 destroy=0` | `add=173 change=0 destroy=0` |
| stateful deletes or replacements | 0 | 0 |
| `plan_file_sha256` | `c8c9b64ba7599e24e92fa42c343b9b9a6f315b21aa3325eec6c5ab51f3f10a05` | `c71ac072269d6b88779fcad87565558e8ff4d3b4315cfbe5555f41b76d55201d` |
| `plan_normalized_digest` | `6d28bd9a93377393cdc6352438afb18c4d3300a1d0cdb3842bc24d4be6bd3fc1` | `6d28bd9a93377393cdc6352438afb18c4d3300a1d0cdb3842bc24d4be6bd3fc1` |
| Normalized list | [`plan-normalized-03.txt`](agent-runs/phase-13/plan-normalized-03.txt), 189 resource changes | [`plan-normalized-04.txt`](agent-runs/phase-13/plan-normalized-04.txt), 189 resource changes |
| Terraform, provider | 1.17.2, hashicorp/aws 6.70.0 | 1.17.2, hashicorp/aws 6.70.0 |

Result:

- The two `plan_file_sha256` values **differ**, as designed (the binary plan embeds a timestamp).
- The two `plan_normalized_digest` values are **equal**: the same commit, environment, account, and
  state give the same normalized plan, which is what P13-R4 asks for.
- The two 189-line normalized lists are identical: the orchestrator compared them with `cmp`
  (reported in [work order 19](agent-runs/phase-13/work-order-19-documentation-engineer.md); no
  `cmp` output is archived). Both files are 23,842 bytes (`ls -l`). The 189 entries include
  data-source reads (`actions=read`, as in the summaries' IAM lists), which is why the count is
  higher than `add=173`.
- `add=173` matches the human's requirement under ruling Q3 that no Terraform change be made in
  Phase 13, so the plan must still show 173 creates.
- Both plans record `source_git_clean=false`: they were made on the uncommitted Phase 13 tree, so
  they are **for review only**. `deploy.sh` and `rollback.sh` refuse such a plan (step 4); the
  Phase 14 deploy needs a new plan from the committed, clean tree.
