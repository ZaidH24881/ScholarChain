# Reproducing ScholarChain: build, deploy, experiment, and clean up

Owner: `documentation-engineer`. Written in Phase 13 (P13-R13), 2026-11-21. Updated in repair
round 1 (work order 12, findings P13-1-B08-1, -10, -11, and the work order 09 script changes),
2026-11-21. Updated in repair round 2 (work order 16, findings P13-2-1, -5, -6, -7, the human
ruling on the outputs file, and the work order 14 script changes), 2026-11-21. Updated with the
observed Phase 13 dry-run and plan results, the work order 18 script changes (P13-3-1, P13-3-5),
and the gate rulings 2, 5, 6, and 8 (work order 19), 2026-11-22 (UTC). Updated for Phase 14
(Stage A prep, work order 14: the baked serving data of the E1 ruling, Option C, and the Phase 14
script changes of work order 12), 2026-11-21: sections 11 to 14 are new, and steps 3, 7, 8, 9,
11a, and 12 and sections 5, 6, and 8 are updated. Updated for human ruling C1 (Phase 14, work
order 21; the script changes of work order 20), 2026-11-23: section 3.1 (AWS credential modes) is
new; sections 3, 5 (shared variables, steps 4, 7, 9, 12, 13), 6, 12.2, 12.3, 12.6, and 13 are
updated, and the deployment record is now schema `/3` and the pipeline run record `/2`. Updated for
Phase 15 (work order 12; three services, store loading, Spark stage, load experiments), 2026-11-24
(UTC): section 15 is new and **governs where it differs** from the earlier sections; steps 2 and 8
to 11, sections 3.1, 6, 8, 9, and 12.6, and the pipeline run record (`/3`) are updated.

**Commands verified by: the human dry runs (Phase 13, observed; section 10) and the clean-checkout check.sh run; cloud steps first run in Phase 14/15. The Phase 14 commands of sections 11 and 13 have not been run yet (section 11.6).**

This page was written from the scripts themselves (`scripts/*.sh`, `scripts/lib/common.sh`) as
they stand after the work order 09, 14, and 18 repairs and the Phase 14 work order 12 changes.
The documentation agent executed none of the commands on this page except
`scripts/check.sh --help` and `scripts/collect-evidence.sh --help` (Phase 14, both exit 0; their
usage text agrees with sections 5 and 12): the human-only scripts may not run under an agent, and
the `--help` of `package.sh`, `smoke-test.sh`, and `verify-release-tree.sh` was refused for this
agent by the script-authority table (section 11.6). Where a result is quoted, its evidence file is
linked. Where the scripts and an earlier report disagree, this page follows the scripts.

Contents:

1. [Purpose](#1-purpose)
2. [Prerequisites with versions](#2-prerequisites-with-versions)
3. [One-time AWS setup facts](#3-one-time-aws-setup-facts)
   - 3.1 [AWS credential modes (human ruling C1)](#31-aws-credential-modes-human-ruling-c1)
4. [Terraform state](#4-terraform-state)
5. [Lifecycle, as an ordered command sequence](#5-lifecycle-as-an-ordered-command-sequence)
6. [Exit codes](#6-exit-codes)
7. [Timeouts and retries](#7-timeouts-and-retries)
8. [Evidence and the evidence/ directory](#8-evidence-and-the-evidence-directory)
9. [First real cloud run per script](#9-first-real-cloud-run-per-script)
10. [Observed Phase 13 results: dry runs and plan reproducibility](#10-observed-phase-13-results-dry-runs-and-plan-reproducibility)
11. [Serving data (Phase 14, Option C)](#11-serving-data-phase-14-option-c)
12. [Phase 14 script changes: flags, steps, RESULT lines, exit codes](#12-phase-14-script-changes-flags-steps-result-lines-exit-codes)
13. [Phase 14 lifecycle order](#13-phase-14-lifecycle-order)
14. [Phase 14 limitations](#14-phase-14-limitations)
15. [Phase 15: services, store loading, pipeline, and experiments](#15-phase-15-services-store-loading-pipeline-and-experiments)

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
  `load-stores.sh`, `run-experiment.sh`, `archive-evidence.sh`, `cleanup.sh`. Each refuses to run when the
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
- Tools that do not read login credentials directly (Terraform, the scripts) get them in one of
  two **credential modes**, env mode or profile mode. Section 3.1 covers both. Profile mode is
  required for every run that applies the full plan (human ruling C1).
- The account has a $24 per month spend limit. The pipeline and experiment runners enforce an 8 USD
  per-run cap and a remaining-budget check against the cost ledger (section 5, steps 9 and 10).
- No agent holds or obtains AWS credentials (P13-R1). Every cloud step on this page is run by the
  human.

### 3.1 AWS credential modes (human ruling C1)

Sources:
- [`human-rulings.md`](agent-runs/phase-14/human-rulings.md), "Ruling C1";
- the [work order 20 report](agent-runs/phase-14/work-order-20-report.md);
- the "Credentials" section of the header of `scripts/lib/common.sh` and its functions
  `sc_guard_credentials`, `_sc_guard_credentials_profile`, `_sc_check_profile_credentials`, and
  `_sc_guard_credentials_env` (read 2026-11-23);
- [`scripts/README.md`](../scripts/README.md), "Rules every script follows".

Every AWS script calls one shared guard, `sc_guard_credentials`. It selects the mode as follows:
**profile mode** when `SC_AWS_PROFILE` is set and not empty, otherwise **env mode**. Both modes
accept temporary credentials only.

**Env mode** (`SC_AWS_PROFILE` unset or empty; the behaviour before ruling C1, unchanged). The
human exports temporary credentials into the shell:

```text
eval "$(aws configure export-credentials --profile scholarchain --format env)"
```

This sets `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`, and, when available,
`AWS_CREDENTIAL_EXPIRATION`. The scripts unset `AWS_PROFILE` and `AWS_DEFAULT_PROFILE` for the
run and use only the exported values.

- **Lifetime: about 15 minutes.** Observed in Stage C: an export at 01:47:02Z on 2026-11-23
  expired at 02:01:56Z ([`human-rulings.md`](agent-runs/phase-14/human-rulings.md), "Ruling C1").
  The exported values are a snapshot. Nothing renews them during a run.

**Why profile mode is required for long runs.** The full apply creates the Neptune cluster, which
takes 15 to 25 minutes (ruling C1). That outlives the exported credentials, so in env mode the
apply would fail midway and could leave Neptune tainted. Role chaining was tried as a way to get a
1-hour session (`sts:AssumeRole` on AccountFullAccessRole); it was denied with `AccessDenied`
(ruling C1). **Use profile mode for every full apply** (`deploy.sh` without `--bootstrap-ecr`), for
a `rollback.sh` apply, and for any other run that may last longer than the exported credentials.
Since ruling C1 the human runs every Stage C step in profile mode (session preamble below).

**Profile mode** (`SC_AWS_PROFILE=<name>`). The human creates a `credential_process` profile in
their own AWS config file, outside the repository. No agent reads or writes that file. Shape only:

```text
[profile <process-profile>]
credential_process = aws configure export-credentials --profile <login-profile> --format process
region = us-east-2
```

In this project, `<login-profile>` is `scholarchain` (the `aws login` profile of section 3).
The human named the process profile `scholarchain-process` (ruling C1). The profile reads the
login session, so `aws login --profile <login-profile>` still comes first.

- **Renewal.** The AWS CLI User Guide says that when the process output has an `Expiration`, the
  credentials "are refreshed automatically by rerunning the `credential_process` command before
  they expire". The same page also says the CLI does not cache process credentials
  (https://docs.aws.amazon.com/cli/latest/userguide/cli-configure-sourcing-external.html, checked
  2026-11-23). The ruling states that the Terraform AWS provider also re-runs the process on
  expiry. This page has not checked that against provider documentation. No live run has used
  this path yet; plan 03 is the first (work order 20 report, risk 1).
- **Name rule.** `SC_AWS_PROFILE` must match `^[A-Za-z0-9_.-]{1,64}$`. Otherwise the script
  exits 2, and the message gives only the length, never the value.
- **What the script does with the environment.** It unsets `AWS_ACCESS_KEY_ID`,
  `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`, `AWS_CREDENTIAL_EXPIRATION`, and
  `AWS_DEFAULT_PROFILE` for the run, then exports `AWS_PROFILE=<name>` for every `aws` and
  `terraform` call. Exported keys are cleared because environment credentials take precedence
  over `AWS_PROFILE` in the AWS CLI and the Terraform AWS provider (`scripts/lib/common.sh`,
  "Credentials"), so a stale export would defeat the mode. An `AWS_PROFILE` that names another
  profile is replaced, with a `WARN`.
- **Temporary-credential check** (real runs only, before any other AWS call). The script runs
  `aws configure export-credentials --profile <name> --format env` into a mode-600 file in its
  temporary directory, with xtrace off. It parses the file without `eval`, then deletes the file
  and unsets the variables. That output is never echoed, logged, or tee'd. A dry run makes no
  `aws` call and skips this check, with a note.
- **Pipeline configuration files.** An `SC_AWS_PROFILE` line in a `run-bounded-pipeline.sh` config
  file is ignored with a `WARN` (work order 20 report). Set the variable in the shell.

**Safety checks kept in both modes** (ruling C1; work order 20 report, "Behaviour"):

- the account check: `sts get-caller-identity` must equal `--expect-account` (exit 4);
- Region `us-east-2` only (exit 4 for any other `AWS_REGION` or `AWS_DEFAULT_REGION`);
- temporary credentials only: an access key ID that starts with `AKIA` is refused, and a session
  token is required (exit 4). A key ID without the `ASIA` prefix gets a `WARN`;
- no credential or secret value is printed or logged. No script reads `~/.aws` itself; the
  `aws` CLI and Terraform read the profile. When `aws configure export-credentials` fails, its
  stderr is shown with every token of 16 or more characters replaced by `<redacted>`;
- **profile mode is refused under `CLAUDECODE`** (exit 4), because the `aws` CLI would read the
  human's AWS configuration. This matters for the agent-runnable `plan.sh` and `smoke-test.sh`,
  so agent runs stay in env mode (work order 20 report, risk 2). The only exception is the
  in-process self-test (`scripts/check.sh --credentials-selftest`), whose AWS config paths are
  inside its own temporary directory.

**Log lines.** Every AWS script prints exactly one of these mode lines (`scripts/README.md`;
`scripts/lib/common.sh`):

```text
[<script>] credential mode: profile (<name>)
[<script>] credential mode: env
```

Other lines in profile mode, in order when they occur:
- `cleared from this run's environment (values not printed): <variable names>`;
- in a dry run: `dry run: the temporary-credential check (aws configure export-credentials --profile <name> --format env) is not run; the real run runs it before any other AWS call`;
- `the current temporary credentials of profile <name> expire at <ISO-8601> (the profile's credential_process renews them)`, when the export gave an expiry;
- `credentials: temporary, from profile <name> (re-read by the aws CLI and Terraform on expiry; values not printed)`.

In env mode the last line is `credentials: temporary, from the environment (values not printed)`.
**Stop if a Stage C log shows `credential mode: env`** ([`stage-b-commands.md`](agent-runs/phase-14/stage-b-commands.md),
"Stage C from ruling C1 onward").

**Exit codes of the credential step** (step `credentials`; work order 20 report;
`scripts/lib/common.sh`):

| Exit | Mode | Cause |
|---|---|---|
| 2 | profile | `SC_AWS_PROFILE` does not match `^[A-Za-z0-9_.-]{1,64}$` |
| 4 | profile | run under `CLAUDECODE` (except the self-test) |
| 4 | profile | `aws configure export-credentials` failed (its stderr shown with long tokens redacted) |
| 4 | profile | no access key ID, an `AKIA` key, no secret access key, or no session token |
| 4 | env | an `AKIA` key; or, in a real run, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, or `AWS_SESSION_TOKEN` not set (a dry run only warns) |
| 4 | both | caller account differs from `--expect-account` (step `account`) |

**Record field `credential_mode`.** The guard sets `SC_CREDENTIAL_MODE` to `"profile:<name>"` or
`"env"`. Records store the profile name only, never a credential:
- the deployment and rollback records (`deploy.sh`, `rollback.sh`; schema
  `scholarchain.deployment-record/3`) carry it as `credential_mode`;
- so does the pipeline run record (`run-bounded-pipeline.sh`; schema
  `scholarchain.pipeline-run-record/3` since Phase 15, `/2` before);
- so do the load records (`load-stores.sh`; schema `scholarchain.load-run/1`, section 15.4).

The experiment run record has no `credential_mode` field; its log prints the mode (work order 20
report, risk 3).

**Self-test.** `scripts/check.sh` has gate `credential-modes`, and the option
`--credentials-selftest` runs that gate alone. It uses a stub `aws` and AWS config paths that
point to files that do not exist. Work order 20 recorded `passed=37 failed=0` on bash 3.2.57,
with none of the 7 fake secret values in any output (work order 20 report, "Tests and checks").
The documentation agent did not run it.

**Session preamble for profile mode.** This replaces the `eval "$(aws configure export-credentials ...)"`
line for every Stage C step. It is copied from [`stage-b-commands.md`](agent-runs/phase-14/stage-b-commands.md),
section "Stage C from ruling C1 onward", with the repository path and the account ID replaced by
placeholders. Keep `aws login`, because the `credential_process` profile reads that login session:

```text
cd <repository root>
[ -z "${CLAUDECODE+x}" ] && echo OK-not-claude-code
set -o pipefail
L=~/scholarchain-runs/phase-14
RUN=run-038f46c4fec96549c8eff2ff2e90d2d7
R=target/spark-graph-p14/run_id=$RUN
aws login --profile scholarchain
unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_CREDENTIAL_EXPIRATION
export SC_AWS_PROFILE=scholarchain-process AWS_PROFILE=scholarchain-process AWS_REGION=us-east-2 AWS_DEFAULT_REGION=us-east-2
aws sts get-caller-identity --query Account --output text      # must print <12-digit account id>
```

Ad hoc `aws` calls in the same shell, such as the secret puts of section 13, then use the same
profile through `AWS_PROFILE`.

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

Shared environment variables of every cloud step (the "AWS session variables" below; the two
credential modes are in section 3.1):

- **Profile mode** (required for a full apply): `SC_AWS_PROFILE=<credential_process profile>`.
  The script exports `AWS_PROFILE` itself and unsets any exported `AWS_ACCESS_KEY_ID`,
  `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`, `AWS_CREDENTIAL_EXPIRATION`, and
  `AWS_DEFAULT_PROFILE` for the run.
- **Env mode** (`SC_AWS_PROFILE` unset): `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, and
  `AWS_SESSION_TOKEN` (required for real runs, not for dry runs); `AWS_CREDENTIAL_EXPIRATION`
  (optional, logged only). `AWS_PROFILE` and `AWS_DEFAULT_PROFILE` are unset by the scripts. The
  exported credentials last about 15 minutes.
- Both modes: `AWS_REGION` and `AWS_DEFAULT_REGION` (optional; if set, they must be `us-east-2`).

Scripts that write outside the repository also use `HOME`.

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
results, and the gate rulings", ruling 5). **Since Phase 14 (work order 12) `collect-evidence.sh`
gathers these logs** (`--runs-dir <dir>`, or by default `~/scholarchain-runs/phase-<NN>/` when
`--phase <NN>` is given and that directory exists; section 12.5). **No script writes the logs
itself:** the human still tees each real run to that path by hand, creating the directory first
(`tee` does not create directories), for example:

```text
mkdir -p ~/scholarchain-runs/phase-<NN>
<command> 2>&1 | tee ~/scholarchain-runs/phase-<NN>/<utc>-<script>.txt
```

The ruling does not fix the format of `<phase>` and `<utc>`; the `collect-evidence.sh` default
reads `phase-<NN>`, so this page writes `<phase>` as `phase-<NN>`. Run logs must be `.txt` to be
collected (other extensions are listed as `EXCLUDED`). Agents read recorded output under
`docs/agent-runs/phase-<NN>/` or in the work order (`docs/agents.md`, script-authority notes), so
the human also copies each log there after the run, or points the agent to the collected copy
under `evidence/<dir>/runs/`. The real-run commands in section 5 use this form; the dry-run
commands keep the Phase 13 form.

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
  tests), `shell-syntax` (`bash -n`, and the executable bit of every top-level script),
  `shell-lint`, `record-parsing`, `credential-modes`, `evidence-screen`, `load-stores`,
  `experiment-http-load`, `pipeline-record`, `terraform-fmt`, `terraform-init`
  (`-backend=false`), `terraform-validate`, `dashboard-shape`, `query-task-env`,
  `schema-validation`, `sbt-check` (`sbt -batch check`), `test-report`, `result`. `--skip-sbt`
  skips `sbt-check` and `test-report` and marks the result as partial.
- **Self-tests** (one gate alone, then exit; stubs and fixtures in the temporary directory, no AWS
  call; `check.sh` header). The option runs the gate on its own:

  | Gate | Option | Checks |
  |---|---|---|
  | `record-parsing` | `--records-selftest` | approval-record parsing, under `/bin/bash` (Phase 14) |
  | `credential-modes` | `--credentials-selftest` | both credential modes against a stub `aws` (Phase 14) |
  | `evidence-screen` | `--evidence-selftest` | the token screen of `collect-evidence.sh` (Phase 15) |
  | `load-stores` | `--load-selftest` | the local parts of `load-stores.sh` (Phase 15) |
  | `experiment-http-load` | `--experiment-selftest` | the local parts of the `http-load` kind (Phase 15) |
  | `pipeline-record` | `--pipeline-selftest` | the pipeline run record on every exit (Phase 15) |

  Recorded by work order 18, all six: 299 passed, 0 failed (11, 37, 52, 47, 120, 32, in table
  order; [report](agent-runs/phase-15/work-order-18-report.md)). Not replayed here.
- **Offline Terraform tests** (mock AWS provider, plan only, in-memory state; no AWS call, no read
  of the working state): `dashboard-shape` (human ruling F1, `tests/dashboard.tftest.hcl`) and
  `query-task-env` (human ruling F3, `tests/query-task-env.tftest.hcl` with
  `environments/dev.tfvars`).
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
- **Command (Phase 14, with the baked data; section 11):**

  ```text
  scripts/package.sh --env dev --data-run <run-id> --data-run-root target/spark-graph-p14/run_id=<run-id> --data-store target/rag-store-p14 --data-er target/er-decisions/slice-er-v3-adjv2
  ```

  Without the four data flags (`scripts/package.sh --env dev`) the image has an empty data root and
  the package is never releasable. `--data-index-only` stages the data and prints the values to
  pin, then stops (section 12.1).
- **Environment variables:** `JAVA_HOME`. The Docker daemon must answer `docker info` within 20 s,
  else `STEP tools FAIL docker daemon not running` and exit 3 (not checked with `--data-index-only`).
- **What it does:** with the data flags, selects, stages, and indexes the data (section 11.2), then
  `sbt -batch packageJobs` (Hadoop and Spark assembly jars), then `sbt -batch services/assembly`
  and `docker build --platform linux/arm64` with the prompts and the staged data, one after another.
- **Clean or dirty:** "dirty" means a modified or untracked file outside `docs/agent-runs/` (the
  same rule as `plan.sh`). Clean: image tag `<git-sha>`. Dirty: tag `<git-sha>-dirty`, never
  releasable. `"releasable": true` only when the tree is clean **and** the four data flags were
  given **and** the load approval record `releases/approvals/dev-load-<run-id>.md` is committed,
  unmodified, and matches (section 11.4). `deploy.sh` refuses anything else.
- **Image labels** (P13-1-B08-3; Phase 14): `org.scholarchain.git-sha=<sha>`,
  `org.scholarchain.dirty=<true|false>`, `org.scholarchain.releasable=<true|false>`,
  `org.opencontainers.image.revision=<sha>`, and the data labels `org.scholarchain.data-run-id`,
  `org.scholarchain.data-load-manifest-sha256`, and `org.scholarchain.data-index-sha256` (`none`
  without data). `deploy.sh` checks the labels on the image itself, so a hand-edited manifest
  cannot make a dirty image releasable or change its data identity.
- **Approval points:** the load approval record (section 11.4). Run it at the exact commit that
  `plan.sh` planned.
- **Evidence written:** `target/package/<sha12>[-dirty]/package-manifest.json` (schema
  `scholarchain.package-manifest/2`: Git SHA, dirty, releasable, jars with sha256, image name, tag
  and image ID, platform, labels, the `data` object (section 12.1), tool versions), printed as
  `RESULT manifest=<path> sha256=<hex>`, then
  `RESULT releasable=<bool> image=<name:tag> dirty=<bool> data=<bool> approval_match=<bool>`.
  The local image `scholarchain-dev-services:<tag>`, and the staged data
  `target/package-data/<run-id>/` with `data-index.json` (build scratch, not committed).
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
  again at the approved commit (work order 09 report, risks). Its manifest is schema
  `scholarchain.package-manifest/1`, which the Phase 14 `deploy.sh` refuses in any case (it
  expects `/2`; [work order 12 report](agent-runs/phase-14/work-order-12-report.md), risks).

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
- **Environment variables:** the AWS session variables. **Since ruling C1 the human runs plan.sh in
  profile mode** (`SC_AWS_PROFILE`, session preamble in section 3.1). The plan itself applies
  nothing, but the full apply that follows needs profile mode, and the Stage C steps use one
  profile-mode shell throughout. Profile mode is refused under `CLAUDECODE`, so an agent run of
  `plan.sh` stays in env mode.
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
  backup). **Profile mode is required for a full apply** (section 3.1): the full plan creates
  Neptune (15 to 25 minutes), which outlives env-mode credentials (about 15 minutes). Run the
  session preamble of section 3.1 first and check that the log shows
  `[deploy] credential mode: profile (<name>)`. A dry run in profile mode makes no `aws` call.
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
  be schema `scholarchain.package-manifest/2` (Phase 14; a `/1` manifest is refused), releasable, not dirty, of the plan's
  `source_git_sha` and of the environment, with image `scholarchain-dev-services:<sha>` and a
  sha256 image ID. Then the image itself is checked in the local Docker daemon
  (`sc_verify_packaged_image`): the labels `org.scholarchain.releasable=true`,
  `org.scholarchain.dirty=false`, and `org.scholarchain.git-sha=<plan source_git_sha>`, and the
  local tag `scholarchain-dev-services:<sha>` (never a `-dirty` tag) must resolve to the
  manifest's image ID. These checks run in `--dry-run` too.
- **Data-approval step** (Phase 14, E1 ruling 1b; step `data-approval`, after
  `package-manifest`, in the normal deploy, in `--bootstrap-ecr`, and in `--dry-run`): the
  manifest must have a non-null `data` object with a well-formed `run_id` (`run-<32 hex>`),
  `load_manifest_sha256`, and `data_index_sha256` (64 hex); the load approval record
  `releases/approvals/dev-load-<run_id>.md` must be committed at HEAD, unmodified, and match
  (section 11.4); `data.approval_match` must be `true`; and the image's own three data labels must
  equal the manifest's values. Any failure exits 4.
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
  what the clean local tag resolves to; a manifest of schema other than
  `scholarchain.package-manifest/2`; a manifest without data, with malformed data values, or with
  `data.approval_match` not `true`; a load approval record that is missing, untracked, not
  committed at HEAD, modified, or differs; image data labels that differ from the manifest; an
  existing ECR tag that holds a different image; a stateful delete or replacement without
  `--allow-stateful-destroy`.
- **Digest check after the apply** (Phase 14, step `verify`): every container of every RUNNING
  task of the query service must run the image tag `<sha>` **and** report, in
  `containers[].imageDigest`, exactly the digest that step `image-push` pushed or found in ECR for
  the packaged image. A mismatch fails the step (exit 1, with an `EVIDENCE` line listing each
  task's containers and digests). The record stores the verified digest as
  `image.running_digest_verified`.

#### 7a. First deploy (bootstrap variant, human ruling Q3 (d), B16-3)

Order, exactly (from the `deploy.sh` header, [`scripts/README.md`](../scripts/README.md), and
[`/deploy`](../.claude/commands/deploy.md)):

1. The human, from a clean tree, runs
   `scripts/plan.sh --env dev --phase <NN> --target ecr-bootstrap --expect-account <12-digit account id>`.
   The plan creates only the ECR repository, its lifecycle policy, and the 3 Secrets Manager secret
   containers (no secret versions or values).
2. At that commit, `scripts/package.sh --env dev` with the four data flags (step 3; agent
   executor or human) writes a releasable manifest with the clean image labels. Phase 14: the
   bootstrap also runs step `data-approval`, so the load approval record must be committed
   **before** this plan and package (section 13; [work order 12
   report](agent-runs/phase-14/work-order-12-report.md), risks).
3. The human writes and commits `releases/approvals/dev-<plan-sha12>.md` for the bootstrap plan
   (step 5 template).
4. `deploy-engineer` runs `scripts/verify-release-tree.sh` (step 6) and prepares; the human runs:

   ```text
   scripts/deploy.sh --env dev --bootstrap-ecr --plan-file <plan file> --approved-plan-sha256 <plan_file_sha256> --package-manifest target/package/<sha12>/package-manifest.json --expect-account <12-digit account id> 2>&1 | tee ~/scholarchain-runs/<phase>/<utc>-deploy-bootstrap.txt
   ```

   Steps: `guard`, `args`, `tools`, `region`, `credentials`, `git-tree`, `plan-checksum`,
   `plan-verify`, `release-tree`, `package-manifest`, `data-approval`, `account`,
   `emr-service-linked-role`, `apply`, `outputs`, `image-push`, `record`. It creates the EMR
   service-linked role (idempotent:
   the "has been taken in this account" error counts as success after a read-only `iam get-role`),
   applies, backs up the state, writes the outputs file if the targeted apply left outputs, and
   pushes the packaged image as `<ecr repository uri>:<sha>` under the ECR digest rule. A bootstrap
   plan with any other change is refused (exit 4).
5. The human puts the 3 secret values, outside Claude Code. No agent sees, prepares, or logs a value.
6. The human commits the bootstrap evidence and the deployment record, runs the full
   `scripts/plan.sh` from the clean tree and `scripts/package.sh` with the four data flags
   (`--data-run`, `--data-run-root`, `--data-store`, `--data-er`) at that commit (the committed
   load approval record `releases/approvals/dev-load-<run-id>.md` must match), and writes and
   commits the approval record for the full plan. The bootstrap run's final `RESULT next (Q3 (d)): ...`
   line names the same four flags and the load record (review finding P14-1-4).
7. The normal deploy (7b).

There is no remote-state step (section 4).

#### 7b. Normal deploy

```text
scripts/deploy.sh --env dev --plan-file <plan file> --approved-plan-sha256 <plan_file_sha256> --package-manifest target/package/<sha12>/package-manifest.json --expect-account <12-digit account id> 2>&1 | tee ~/scholarchain-runs/<phase>/<utc>-deploy.txt
```

Steps: `guard`, `args`, `tools`, `region`, `credentials`, `git-tree`, `plan-checksum`,
`plan-verify`, `release-tree`, `package-manifest`, `data-approval`, `account`, `image-push`,
`emr-service-linked-role`, `apply`, `outputs`, `verify`, `record`. It pushes the packaged image
(no rebuild; an existing immutable tag is not pushed again when the digest rule matches), applies
exactly the saved plan, backs up the state, writes
`target/deploy/dev-terraform-outputs.json`, checks that the output `image_tag` is `<sha>`, waits
for the ECS service to stabilize, checks that every running task uses the image tag `<sha>` and
reports the pushed image digest, checks that `GET <api_endpoint>/healthz` answers 200, and writes
the record. The last line is
`RESULT deploy complete: env=dev sha=<sha> plan_sha256=<hex> image_digest=sha256:<hex> api=<url>`.
`verify` checks `/healthz` only, not `/readyz`; readiness is checked by `smoke-test.sh` (step 8).
Since review finding P14-1-1 the service binds its listener before the data verification and
`LocalRuntime.open`, so `/healthz` answers 200 as soon as the listener is bound after
configuration load, however long the open takes (section 11.1; the bind time is not measured).

- **Approval points:** the committed approval record and `--approved-plan-sha256`.
  `--allow-stateful-destroy` only with the human's explicit approval of each stateful replacement.
- **Evidence written:** `releases/deployments/dev-<utc>-<sha12>.json` (schema
  `scholarchain.deployment-record/3` since ruling C1 (work order 20; `/2` from review finding
  P14-1-6, `/1` before), kind `deploy` or `bootstrap-ecr`: `credential_mode` (`"profile:<name>"`
  or `"env"`; section 3.1), plan file and sha256 and
  normalized digest, approval record, package manifest path, sha256, and image ID, the baked data
  (`data`: `run_id`, `load_manifest_sha256`, `data_index_sha256`, `approval_record`,
  `approved_by`, `approved_utc`; Phase 14), ECR repository, repository URI, tag, pushed digest
  and digest match rule, `image.running_digest_verified` (Phase 14), the outputs file path, task definition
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
  scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json --researcher "Mengying Zhao" --graph-node sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c --expect-sha <40-hex sha> --expect-digest sha256:<64-hex pushed_digest> --require-query 2>&1 | tee ~/scholarchain-runs/phase-<NN>/<utc>-smoke-test.txt
  ```

  Since Phase 15 `--require-query` with a researcher name also needs `--graph-node <id>` (exit 2
  without it; section 15.3). Run it
  with `SC_SMOKE_API_KEY` set in the human's shell (for example
  `read -r SC_SMOKE_API_KEY < ~/scholarchain-runs/phase-14/smoke-api-key; export SC_SMOKE_API_KEY`,
  section 13, "Secret puts", which never displays the value). `--expect-digest` takes `image.pushed_digest` from
  the deployment record. Step `http-readyz` polls `/readyz` for up to `--readyz-wait` seconds
  (default 300). **Startup rule (P14-2-3, P14-3-1):** if the local container check measured
  `startupMs` above 240000, add `--readyz-wait <n>` with `n` at least ceil(`startupMs`/1000) + 60
  and at most 900. The check itself passes only below 840000 (section 13, "Local container check
  (step 6)"; section 12.4).
- **Researcher for the real smoke test (gate ruling 8; Phase 14 ruling).** The real smoke test
  uses a researcher who is present in the loaded data, taken from the gold pairs, **not** the
  dry-run placeholder `Ada Lovelace` that the Phase 13 dry run used
  ([`dryrun-smoke-test.txt`](agent-runs/phase-13/dryrun-smoke-test.txt), line 2;
  [`human-rulings.md`](agent-runs/phase-13/human-rulings.md), "Dry-run and plan results, and the
  gate rulings", ruling 8). The human chose **Mengying Zhao** (gold `q04`; expected top coauthor
  Zhenge Jia, 2 joint publications), and the smoke answer must cite evidence IDs that the evidence
  endpoint returns ([Phase 14 `human-rulings.md`](agent-runs/phase-14/human-rulings.md), "Smoke
  researcher"). `smoke-test.sh` checks only the first evidence ID and does not compare the answer
  with the expected coauthor; that comparison is read from the recorded output. The same Phase 13 ruling records that the Phase 15 pipeline run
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
  `ecs`, `neptune`, `dynamodb`, `s3-vectors`, `alarms` (Phase 14; the AWS checks run only with an
  outputs file), then with the key `query`
  (one bounded `POST /v1/query`, sync mode, 90 s, 1 MiB response limit), `evidence`
  (`GET /v1/evidence/<id>` of the first evidence ID), `idempotency` (the same request replayed with
  the same `Idempotency-Key`), then `error-path` (unauthenticated `POST /v1/query`, expected typed
  401 with a trace ID), `emr-network-leftovers`, `result`.
- **Phase 14 options** (section 12.4): `--expect-unready` (a `/readyz` 503 passes, the result is
  partial), `--expect-digest sha256:<64-hex>` (every running container must report that digest),
  and the read-only `alarms` step.
- **Result line** (P13-1-B08-13). The last line is one of:
  - `RESULT smoke=full`: the query, evidence, and idempotency steps all ran and passed, the
    AWS checks (alarms included) ran, and `/readyz` answered 200;
  - `RESULT smoke=partial (<what was not run>)`, for example `(query not run)`,
    `(aws checks not run)`, `(readyz unready (expected); query not run)`, or several separated by
    `; `: every check that ran passed, but not all ran. Exit 0, or exit 1 with `--require-query`;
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
  scripts/run-bounded-pipeline.sh --env dev --cost-ledger <cost ledger> --terraform-outputs target/deploy/dev-terraform-outputs.json --execute --label <label> --approval-ref releases/approvals/dev-pipeline-<label>.md 2>&1 | tee ~/scholarchain-runs/phase-<NN>/<utc>-run-bounded-pipeline.txt
  ```

  Phase 14 (work order 12): `--execute` needs `--label <label>` or `--run-id run-<32 hex>` (exit 2
  otherwise), and `--approval-ref` must be exactly `releases/approvals/dev-pipeline-<label>.md`,
  a committed record (section 12.6). The dry run prints the values to pin.

  For the Phase 15 run on the DBLP slice, pass
  `--inputs scripts/config/bounded-pipeline.slice.conf` (section 15.5).

  `--terraform-outputs` takes an optional file. With a file, the values come from it. Without a
  file, an execute run reads `terraform output -json` from the local state (timed), and a dry run
  leaves the values as placeholders. Use the outputs file of section 5 so that no run reads the
  state.

  Other options: `--stage hadoop` (the default) or `--stage spark` (Phase 15, section 15.5), `--config <file>`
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
- **Approval points:** `--approval-ref` (required with `--execute`, exit 4 without it; since
  Phase 14 bound to the committed record `releases/approvals/dev-pipeline-<label>.md` and checked
  at step `approval-record`, before any AWS call; section 12.6); a **fully clean Git tree** for `--execute`
  (`git status --porcelain` must print nothing; unlike `deploy.sh` there is no `docs/agent-runs/`
  exception); the budget check; the account check before any upload. Because the tree must be
  fully clean, the `tee` target of an execute run must lie outside the repository: `tee` creates
  its file when the pipeline starts, before the script checks the tree, so an untracked file under
  `docs/agent-runs/` would make the run refuse (exit 4). Copy the file into
  `docs/agent-runs/phase-<NN>/` after the run. The dry run has no clean-tree check, so its output
  may go to `docs/agent-runs/` directly.
- **Evidence written** (execute mode): `releases/pipeline-runs/dev-<run label>.json` (schema
  `scholarchain.pipeline-run-record/3` since Phase 15; section 15.5: `credential_mode`
  (`"profile:<name>"` or `"env"`; section 3.1), dataset snapshot, run label and run ID, cluster and step IDs, non-secret configuration, inputs with
  sha256, jar sha256, Git SHA, output locations, start and end UTC), written once on every exit after
  create-cluster was sent; the human commits it before the next run. In S3: the label-based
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
  is marked not-approved and is refused by design. Runner v2 (Phase 15) implements the kinds
  `pipeline`, `query-load`, and `http-load` (section 15.6); other kinds exit 4.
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
- **Command:** `scripts/collect-evidence.sh [--env dev] [--phase <NN>] [--runs-dir <dir>]`
  (usage text replayed with `--help`, Phase 14, exit 0; `--runs-dir`, section 12.5)
- **Steps:** `args`, `tools`, `discover`, `screen`, `name`, `destinations`, `write`, `checksums`,
  `ignore-check`.
- **Environment variables:** none.
- **Evidence written:** `evidence/<utc YYYYmmddTHHMMSSZ>-<git-sha12>/` with the copied files (every
  path segment `target` stored as `_target`; run logs under `runs/<runs-dir name>/`),
  `index.json`, and `SHA256SUMS` (section 8).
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
- **Phase 14:** `rollback.sh` has no package-manifest or load-approval check of its own: it
  returns the service to an image already in ECR, which `deploy.sh` pushed after checking that
  image's package manifest against its load approval record. Step `verify` now also requires
  every container of every RUNNING task to report the ECR digest of the `--to-sha` tag read at
  step `image-check` (a mismatch exits 1). The record is schema
  `scholarchain.deployment-record/3` (ruling C1, work order 20; `/2` from P14-1-6), with
  `credential_mode`, `data: null` (no baked data is checked), and `image.running_digest_verified`.
- **Environment variables:** the AWS session variables (not for `--dry-run`); `HOME`. **Use profile
  mode** (section 3.1). A rollback apply waits for the ECS service to stabilize (up to 1200 s)
  and runs the post-apply checks, which can outlive env-mode credentials of about 15 minutes.
  Check for `[rollback] credential mode: profile (<name>)` in the log.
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
  is needed); `--keep-log-groups` acts only in the remove-leftovers step, so it does not keep the
  log groups in the Terraform state: in the Phase 17 teardown the four project log groups were
  deleted by the destroy apply and their data were lost
  ([`log-group-decision.md`](agent-runs/phase-17/log-group-decision.md), "Outcome"; CF-15), and
  keeping log data needs an export before the cleanup; (4) the local `evidence/` directory is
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
- **Environment variables:** the AWS session variables (not for `--dry-run`); `HOME`. Use profile
  mode (section 3.1). The destroy apply removes Neptune and every other resource, and it can
  outlive env-mode credentials. The destroy time has not been measured.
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
The credential step (section 3.1) exits 2 for a malformed `SC_AWS_PROFILE` and 4 for every
credential refusal (`AKIA` key, no session token, a failed export, profile mode under
`CLAUDECODE`), in every AWS script. `sc_fail` without an explicit code exits 1. An unexpected error is reported by the ERR trap
(`EVIDENCE unexpected failure at <script> line <n> (exit <rc>): <command>`, then
`STEP <name> FAIL unexpected error (exit <rc>; the script exits 1)`). **Since Phase 14 (work
order 12, review finding P13-3-2) the trap always exits 1**, so every script stays inside the
documented 0 to 4 set; before that, the script ended with the failed command's own status (for
example 128 from a failed `git` command). `run-bounded-pipeline.sh`'s own `on_err` also exits 1.
This is a reading of `sc_on_err` in `scripts/lib/common.sh` and of the work order 12 report, not
an observed run ([work order 12 report](agent-runs/phase-14/work-order-12-report.md),
"common.sh"; [`carry-forward.md`](agent-runs/phase-13/carry-forward.md)).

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
order 14 in the `verify-release-tree.sh`, `deploy.sh`, `rollback.sh`, and `cleanup.sh` rows).
This summary table predates Phase 14; the Phase 14 exit codes of `package.sh`, `deploy.sh`,
`rollback.sh`, `smoke-test.sh`, `collect-evidence.sh`, and `run-bounded-pipeline.sh` are in one
table per script in section 12, which governs where the two differ:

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
| `run-bounded-pipeline.sh` | dry run printed, or execution proved | runtime failure | usage (also an unknown stage, a missing or malformed outputs file) | missing tool | refused precondition, invalid configuration, budget, dirty tree with `--execute`, a stage that is not implemented (since Phase 15, any stage but `hadoop` and `spark`; section 15.5) |
| `load-stores.sh` | OK or clean dry run | failure: upload, task, log parse, a failed store or verification, an expired wait | usage | missing tool or data index | refused (section 15.4) |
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
- `experiments/manifests/*.json` and, since Phase 15, every file of `experiments/*/raw/<run>/`
  (before: only `run-record.json`; section 15.8);
- `releases/pipeline-runs/*.json`;
- `releases/approvals/*.md` and `releases/deployments/*.json`;
- since Phase 14: `releases/deployments/*.md` (the deployment reports of `deploy-engineer`, D9),
  `releases/load-runs/*.json` (D10), and the human's run logs below the runs directory
  (`--runs-dir <dir>`, or `~/scholarchain-runs/phase-<NN>/` with `--phase <NN>`), copied to
  `runs/<runs-dir name>/<relative path>` with `$HOME` shown as `~` in `index.json` (section 12.5).

`--phase <NN>` limits the `docs/agent-runs/` part to one phase. The outputs file
`target/deploy/<env>-terraform-outputs.json` is not gathered.

It excludes, by name and content, before anything is written:

- `.env*`, `*.pem`, `*.key`, `*.tfstate*`, `*.tfplan`, anything under `.terraform/`, `*.jar`, image
  tarballs (`*.tar`, `*.tar.gz`, `*.tgz`, `*.oci`), every extension other than `.txt`, `.md`,
  `.json`, `.xml`, `.csv`, symbolic links, and any file with a NUL byte;
- any file over 5 MB (a total over 50 MB is refused, exit 4; since Phase 15 a raw experiment file
  over 5 MB is gzipped instead, section 15.8);
- since Phase 15, token-like files (section 15.8);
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
| `run-bounded-pipeline.sh` | Phase 14/15 | Phase 13 dry run by the human: exit 0 (section 10); slice inputs and Spark stage: first real run Phase 15 (section 15.5) |
| `load-stores.sh` | Phase 15 | not run yet (section 15.4) |
| `run-experiment.sh` | Phase 15 | Phase 13 dry run by the human: exit 4, the not-approved example refused at `manifest-approval`, as expected (section 10) |
| `archive-evidence.sh` (upload) | Phase 15 | Phase 13 dry run by the human: exit 0 on the run 3 directory (section 10) |
| `cleanup.sh` | Phase 15 | Phase 13 dry run by the human: exit 0 (section 10) |

The dry-run results are now observed: section 10 gives each recorded exit code and final line.
At the Phase 13 gate no real (non-dry) run of a human-only script had taken place. The Phase 14
deployments are recorded under [`releases/deployments/`](../releases/deployments/).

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

## 11. Serving data (Phase 14, Option C)

Authority: the human's E1 ruling, Option C ("the approved run is baked into the image"), points 1a
to 1e, 2, and 4, and the orchestrator notes I1 to I3, in
[`human-rulings.md`](agent-runs/phase-14/human-rulings.md); the fixed names and formats in
[`prep-interfaces.md`](agent-runs/phase-14/prep-interfaces.md), sections 1 to 7; the commands in
the [work order 06 report](agent-runs/phase-14/work-order-06-report.md) (D2) and the
[work order 07 report](agent-runs/phase-14/work-order-07-report.md) (the stand-in rebuild). Where
these and the scripts disagree, this section follows `scripts/package.sh` and `scripts/deploy.sh`.

### 11.1 What the serving data is

The data that the deployed query service serves in Phase 14 is **a pipeline output, identified by
its run ID and hashes, not a Git artifact.** It is never committed. It is regenerated locally from
committed code and recorded inputs (section 11.5), staged by `package.sh` into the ignored build
scratch `target/package-data/<run-id>/`, and baked read-only into the services image. What is
committed is its identity: the run ID, the load manifest sha256, and the data index sha256 in the
human's load approval record (section 11.4), and the same three values in the package manifest,
the image labels, and the deployment record.

The three local inputs (all under the repository-root build scratch `target/`, produced by the
human; `prep-interfaces.md`, section 1):

| Input | Path | Made by |
|---|---|---|
| The D2 v3.1 regeneration of the DBLP-slice run | `target/spark-graph-p14/run_id=<run-id>/` (new; `target/spark-graph-p8` is never modified) | section 11.5.1 |
| The rebuilt vector stand-in | `target/rag-store-p14/` (seeded from a copy of the p8 embedding cache; `target/rag-store-p8` is never modified) | section 11.5.2 |
| The entity-resolution decisions, unchanged | `target/er-decisions/slice-er-v3-adjv2/` (read only) | earlier phases |

The expected run ID is `run-038f46c4fec96549c8eff2ff2e90d2d7`, the same as the Phase 8 run, by
analysis of `RunId.derive` (work order 06 report, section 3; not yet observed). If D2 prints a
different run ID, the command stops before writing anything, and the human rules before any data
exists (work order 06 report, section 6).

At task startup the service (serving backend `image-standin`, the dev default) verifies the baked
files against the baked index, then runs the stand-in's own count, hash, and COMPLETE checks;
`/readyz` is 200 only if all pass, else 503 (E1 point 1c; `prep-interfaces.md`, section 5; the
verifier `scholarchain.storage.local.DataIndexVerifier`, [work order 08
report](agent-runs/phase-14/work-order-08-report.md); the startup wiring, [work order 09
report](agent-runs/phase-14/work-order-09-report.md)). A failure leaves `/healthz` 200 and makes
`/readyz` 503, with one log line naming the failing path and reason, never file content. Serving
backend `aws` (Track 2) is **not implemented** in Phase 14: it returns "serving backend 'aws' is
not implemented until Track 2 (Phase 15)" and the service stays unready.

**Startup order since review finding P14-1-1** (`Main.startWith` and `Prepared.openRuntime` in
`modules/services/src/main/scala/scholarchain/services/Main.scala`, read 2026-11-22; [repair
log](agent-runs/phase-14/repair-log.md), P14-1-1):

1. The service loads its configuration, then **binds the HTTP listener** and logs one
   `"event":"services.listening"` line (`role`, `port`, `keySource`). From then on `/healthz`
   answers 200, and `/readyz` answers 503 (the v1 routes 503 `NOT_READY`).
2. On one background thread (`runtime-open`) it verifies the data index and runs
   `LocalRuntime.open`. When that finishes it logs one `"event":"services.started"` line with
   `ready`, `runtimeSource`, `startupMs` (the time from the start of configuration loading to the
   runtime decision), `port`, and, for `image-standin`, `runId` and `dataIndexSha256` (P14-1-2).
   Compare these two values with `run_id` and `data_index_sha256` in the load approval record.
3. With `"ready":true`, `/readyz` turns 200. A failed verification or open logs
   `"event":"runtime.unavailable"` (backend, path, reason), then `services.started` with
   `"ready":false`, and `/readyz` **stays 503 for the life of the task**.
   - **Any throwable in the background open (review finding P14-2-1).** This covers the
     verification, the open, and the composition, including a `LinkageError` or a
     `VirtualMachineError`, and is handled in `Prepared.openRuntime`, `Main.scala` lines 135-160,
     read 2026-11-22. Such a throwable is a failed decision, handled in this order:
     1. the runtime state leaves `Pending` first (`runtime.fail`);
     2. one `runtime.unavailable` line is logged, with backend `unknown`, an empty path, and the
        reason `the runtime open failed: <fully qualified class name>` (no message, no stack, no
        file content);
     3. `services.started` is logged with `"ready":false`.

     A `VirtualMachineError` (for example `OutOfMemoryError`) is then rethrown.

     If the state had already left `Pending`, `runtime.fail` changes nothing and nothing is logged
     (`LateRuntime`, `ServingRuntime.scala` lines 96-148: the state leaves `Pending` at most once,
     by compare-and-set). What `/readyz` then does depends on the state:
     - **503 for the life of the task** when the state ends `Failed` (this throwable, or an earlier
       failed decision) or `Closed` (for example, a shutdown won). A state still `Pending` at the
       throwable becomes `Failed`.
     - **Stays 200** when the throwable comes after the ready composition was already installed,
       because the state stays `Ready`.

Both the unready and the ready composition share one set of request-state stores. The `/metrics`
counters are those of the composition that serves, so counters taken while the task was unready
are not carried into the ready composition (`LateRuntime` scaladoc, `ServingRuntime.scala`).

### 11.2 What is baked

Image layout (`prep-interfaces.md`, section 2; `docker/services/Dockerfile`, [work order 10
report](agent-runs/phase-14/work-order-10-report.md)), read-only in the container:

| Image path | Content |
|---|---|
| `/opt/scholarchain/app.jar` | the services assembly jar |
| `/opt/scholarchain/prompts/` | a copy of the repository `prompts/` directory |
| `/opt/scholarchain/data/data-index.json` | the data index (section 11.3) |
| `/opt/scholarchain/data/run/` | `_run-manifest.json`, `_run-summary.json`, `export/manifests/*.json`, `export/neptune/**`, `export/load/dynamodb/**`, `export/load/s3-vectors/**` |
| `/opt/scholarchain/data/store/` | `STANDIN.txt`, `kv/**`, `vectors/**`, and `objects/**` without any `embedding-cache/` or `embedding-work/` directory |
| `/opt/scholarchain/data/er/` | `_decision-manifest.json`, `researcher-decisions/**` (E1 point 2: the ER decisions are included) |

The selection rule as `package.sh` implements it (header, step `data-select`):

- `run/export/manifests/`: **only non-dot `*.json` files** are baked (Option A). The Spark `.crc`
  sidecars in that directory (for example `.neptune.json.crc`) are **not** baked (orchestrator
  ruling of 2026-11-21 on the golden cross-check, `prep-interfaces.md`, section 2). The
  manifests `neptune.json`, `dynamodb.json`, and `s3-vectors.json` are required; any other
  non-dot `*.json` there is baked too (four in the real run, with `s3.json`).
- `run/export/neptune/**`, `run/export/load/dynamodb/**`, `run/export/load/s3-vectors/**`:
  **every regular file**, Spark `.crc` and `_SUCCESS` files included.
- **Not baked:** `export/parquet/**` and everything else of the run root, the embedding cache,
  `embedding-work`, `store/rag-reports/`, and `er/work-decisions/`.
- Every path is made of `[A-Za-z0-9._=+@%,-]` segments separated by `/`, with no `.` or `..`
  segment and no segment that starts with `-`; no symbolic link or special file; at most 200,000
  files and 4 GiB (4,294,967,296 bytes). Otherwise exit 4.
- The run ID must equal the run root's name `run_id=<run-id>`, every export manifest's
  `provenance.runId` (and `runId`, when present), and the top-level `runId` of
  `_run-manifest.json` when it has one (exit 4).

The only writable runtime path is `/tmp/scholarchain/audit` (task-local; section 14). Serving
configuration (`prep-interfaces.md`, section 4): `SCHOLARCHAIN_SERVING_BACKEND` (`image-standin`
or `aws`, default `image-standin`), `SCHOLARCHAIN_DATA_ROOT` (default `/opt/scholarchain/data`),
`SCHOLARCHAIN_AUDIT_ROOT` (default `/tmp/scholarchain/audit`), `SCHOLARCHAIN_PROMPTS_DIR`
(Terraform variable `query_prompts_dir`, default `/opt/scholarchain/prompts`), and
`SCHOLARCHAIN_SYNTHESIS_MODEL_ID` (default `claude-haiku-5-5`; D11).

- **The verifier bounds are configuration since P14-1-7**
  (`modules/core/src/main/resources/scholarchain-reference.conf`, `ConfigLoader.scala`). The
  defaults equal the `package.sh` bounds:
  - `services.runtime.image-standin.max-files` (env `SCHOLARCHAIN_DATA_MAX_FILES`, default
    200000, at least 1);
  - `services.runtime.image-standin.max-total-bytes` (env `SCHOLARCHAIN_DATA_MAX_TOTAL_BYTES`,
    default 4294967296, at least 1).
- **`query_prompts_dir` validation since P14-1-3** (`infra/terraform/variables.tf`). Terraform
  accepts only an absolute path whose segments are `[A-Za-z0-9._-]` and do not start with `.`,
  with no trailing `/` and no empty, `.`, or `..` segment, mirroring the core check in
  `ServingConfig.scala`.

### 11.3 The data index and the two sha256 values

`package.sh` writes `target/package-data/<run-id>/data-index.json` (`prep-interfaces.md`,
section 3; `package.sh`, step `data-stage`): UTF-8 JSON in one line with one final newline, keys
in this order, files sorted by path in byte order (`LC_ALL=C`), `data-index.json` itself not
listed, paths relative to `/opt/scholarchain/data/`:

```text
{"schemaVersion":"scholarchain-data-index-v1","runId":"<run-id>","loadManifestSha256":"<64 hex>","files":[{"path":"er/_decision-manifest.json","size":<n>,"sha256":"<64 hex>"}, ...]}
```

The two values that identify the data:

| Value | Recipe |
|---|---|
| `load_manifest_sha256` (`loadManifestSha256`) | sha256 of the text made of one line per baked `run/export/manifests/*.json`, sorted by path, each `<sha256 hex lower-case><two spaces><path>\n` (the `shasum -a 256` line format, with the data-root-relative path) (I1) |
| `data_index_sha256` | sha256 of the exact bytes of `data-index.json` |

`package.sh` and the startup verifier agree on this recipe byte for byte: the work order 12
follow-up ran `package.sh --data-index-only` on a fixture tree (exit 0) and matched the storage
golden fixture's `loadManifestSha256`
`397dd5395544df901f44456c729a6324c893d0c3fb8ededeffa33149f6de6d02` and the size and sha256 of the
nine shared files ([work order 12 report](agent-runs/phase-14/work-order-12-report.md), "Follow-up:
golden cross-check"; [work order 08 report](agent-runs/phase-14/work-order-08-report.md), "Golden
values"). These are fixture values, not the real run's values, which are not known until the
human runs section 13, steps 1 to 3.

### 11.4 The load approval record `releases/approvals/dev-load-<run-id>.md`

- **Who writes it:** the human only (D10; ownership `human`; no agent writes
  `releases/approvals/**`).
- **When:** after `package.sh --data-index-only` printed the values to pin, and **before** the
  releasable `package.sh` and before `plan.sh` (I3). The release-tree rule lets later commits
  touch only `docs/agent-runs/` and the plan approval record, so the load record must already be
  committed at the planned commit.
- **Keys** (`sc_check_load_approval`, `scripts/lib/common.sh`; `prep-interfaces.md`, section 7):
  exactly one `<key>: <value>` line each; other lines are ignored:

  ```text
  run_id: <run-id, run-<32 lower-case hex>>
  load_manifest_sha256: <64 hex, from the RESULT line>
  data_index_sha256: <64 hex, from the RESULT line>
  env: dev
  approved_by: <name>
  approved_utc: <ISO-8601, for example 2026-11-22T10:00:00Z>
  ```

  The first four must equal the package's values; `approved_by` must not be empty; `approved_utc`
  must be ISO-8601. The record must be a regular file, tracked, committed at HEAD, and unmodified
  (index and working tree equal HEAD). The D10 proposal in the readiness plan also listed
  `account`, `region`, and `max_cost_usd`; the scripts do not check those keys (they are allowed
  and ignored).
- **Who checks it:** `package.sh` (step `data-approval`: a mismatch makes the package not
  releasable, with a `WARN`) and `deploy.sh` (step `data-approval`: a mismatch exits 4).

### 11.5 Regeneration commands, in order

Both are run by the human, from the repository root, outside Claude Code, with JDK 17 and **no
other JVM** (no other sbt, Metals, IntelliJ sbt server, or `docker build`; 8 GB RAM). The
commands are copied from the reports named; none has been run yet (section 11.6). Their output
goes under `docs/agent-runs/phase-14/` (untracked files there do not make the tree dirty for
`package.sh`, `plan.sh`, or `deploy.sh`).

#### 11.5.1 D2: regenerate the DBLP-slice run as v3.1 (work order 06, prepared by `spark-engineer`)

Step A (optional; records the p8 hashes, to compare in check 7):

```text
shasum -a 256 target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7/_run-manifest.json target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7/export/manifests/*.json
```

Step B (the regeneration; about 4 to 7 minutes; sbt `-J-Xmx2g` plus a forked test JVM with
`-Xmx2g`):

```text
sbt -J-Xmx2g -batch "sparkAnalytics/Test/runMain scholarchain.spark.LocalSliceRun target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7/_run-manifest.json --output-root target/spark-graph-p14 --compare-to target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7" 2>&1 | tee docs/agent-runs/phase-14/human-d2-regeneration.txt
```

- Passing the p8 run manifest reuses its spec and recorded run ID; the job recomputes the run ID
  and **stops before writing anything** if it differs ("recomputed run ID <x> differs from the
  manifest's run-038f...: inputs, config, or build changed"). **Stop condition:** on that message,
  stop and report; do not run the spec form (`... LocalSliceRun
  modules/spark/src/test/resources/local-slice-spec-p8.json ...`), which would make a new run ID
  without an equality check, without a ruling.
- Success lines: `SPARK_GRAPH_RUN runId=run-038f46c4fec96549c8eff2ff2e90d2d7`,
  `SPARK_GRAPH_OUTPUT .../target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7`,
  `SPARK_GRAPH_COMPARE tables=... logicalMatches=...`. Failure: `SPARK_GRAPH_FAILED ...`
  (including `RunNotLoadable`, with no load manifest written).
- Paid APIs: none (local file system only; Voyage $0).

Verification, with `R=target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7`
(expected values from the work order 06 report, section 4, not yet observed):

```text
rg -F -n "SPARK_GRAPH_RUN" docs/agent-runs/phase-14/human-d2-regeneration.txt
jq -c '{target, schemaVersion, runId, manifestId, expectedCounts}' $R/export/manifests/neptune.json
jq -c '{target, schemaVersion, runId, manifestId, expectedCounts}' $R/export/manifests/dynamodb.json
jq -c '{target, schemaVersion, runId, manifestId, expectedCounts}' $R/export/manifests/s3-vectors.json
jq -c '{target, schemaVersion, runId, manifestId, expectedCounts}' $R/export/manifests/s3.json
jq '[.entries[].rowCount] | add' $R/export/manifests/neptune.json
jq '[.entries[].rowCount] | add' $R/export/manifests/dynamodb.json
jq '[.entries[].rowCount] | add' $R/export/manifests/s3-vectors.json
jq -c '[.entries[] | [.neptune.role, .tableName, .rowCount]]' $R/export/manifests/neptune.json
jq -c '{invariantFailureCount, load}' $R/_run-summary.json
jq -c '.export.expectedCounts' $R/_run-summary.json
jq -c '{runIdA, runIdB, tables, logicalMatches, logicalMismatches}' $R/_reproducibility.json
```

Expected: 4 manifests of schema `load-manifest-v3.1` with that `runId` and `expectedCounts`
`{"neptune": 129068, "dynamoDb": 184161, "s3Vectors": 6039}`; row-count sums 129068, 184161, and
6039; Neptune NODE 20,977 and EDGE 108,091; `invariantFailureCount` 0 and `load.loadable` true;
`logicalMismatches` 0. Then repeat Step A: the p8 hashes are unchanged.

#### 11.5.2 Stand-in rebuild (work order 07, prepared by `rag-engineer`; E1 point 4)

Right after D2, with the same `R`. If D2 printed a different run ID, stop.

0. Preconditions:

   ```text
   test ! -e target/rag-store-p14 && echo OK-no-p14-store
   find target/rag-store-p8 -type f -exec shasum -a 256 {} + | sort | shasum -a 256
   ```

1. Seed the cache (p8 read only); the two counts must be equal (p8 embedded 6038 unique texts):

   ```text
   mkdir -p target/rag-store-p14/objects/local-rag/semantic-context
   cp -Rp target/rag-store-p8/objects/local-rag/semantic-context/embedding-cache target/rag-store-p14/objects/local-rag/semantic-context/
   find target/rag-store-p8/objects/local-rag/semantic-context/embedding-cache -type f | wc -l
   find target/rag-store-p14/objects/local-rag/semantic-context/embedding-cache -type f | wc -l
   ```

2. Dry run (no provider call, no key):

   ```text
   sbt -batch "rag/runMain scholarchain.rag.ingest.IngestionMain --run-root target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --store target/rag-store-p14 --dry-run" 2>&1 | tee docs/agent-runs/phase-14/human-standin-dry-run.txt
   ```

   Expected `EMBEDDING mode=dry-run provider=voyage model=voyage-4-lite version=ems1-8904872500bf63ee units=6039 skipped=6038 duplicates=1 to_embed=0 cache_hits=6038 cache_misses=0 ... planned_calls=0 calls=0 est_tokens=0 ...`.
   **Stop condition:** if `cache_misses` is not 0 or `version=` differs, stop, report the miss
   count, and do not run step 3.

3. Execute with an **invalid placeholder key**, never the real key:

   ```text
   VOYAGE_API_KEY=invalid-cache-only sbt -batch "rag/runMain scholarchain.rag.ingest.IngestionMain --run-root target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --store target/rag-store-p14 --execute --nonce p14-standin-1 --max-calls 1 --token-budget 1" 2>&1 | tee docs/agent-runs/phase-14/human-standin-execute.txt
   ```

   Expected `EMBEDDING mode=execute ... cache_hits=6038 cache_misses=0 embedded=0 rejects=0 ... calls=0 ... actual_tokens=0 actual_usd=0 limit_reached=none failures=0 ...`, exit 0.
   With `--token-budget 1`, any cache miss stops before any HTTP request
   (`cache_misses=N limit_reached=TOKEN_BUDGET calls=0`, nothing loaded, exit 1), and the
   placeholder key would fail authentication in any case, so the run spends **$0 on Voyage**.
   **Stop condition:** on any miss, stop and report N. Do not set wire-logging options
   (`JAVA_TOOL_OPTIONS` and similar); the run refuses them.

4. Readiness items (expected: 6 `load-state/...` lines `COMPLETE` for run-038f... with expected =
   loaded: `load-state/s3-vectors` 6039, `researcher-profile-v1` 500,
   `collaboration-community-v1` 100, `collaboration-path-v1` 8, `paper-abstract-v1` 5419,
   `topic-institution-summary-v1` 12; and 5 `ACTIVE` pointers on that run):

   ```text
   jq -c 'select(.item.artifactId.S | startswith("load-state/")) | [.item.artifactId.S, .item.status.S, .item.runId.S, .item.expectedCount.N, .item.loadedCount.N]' target/rag-store-p14/kv/sc-local-artifact-registry/*.json
   jq -c 'select(.item.artifactId.S | startswith("active-run/")) | select(.item.entryKey.S == "ACTIVE") | [.item.artifactId.S, .item.runId.S]' target/rag-store-p14/kv/sc-local-artifact-registry/*.json
   ```

5. Optional read check (no provider call, no key):

   ```text
   sbt -batch "rag/runMain scholarchain.rag.smoke.SmokeTestMain --run-root target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --store target/rag-store-p14 --documents-only" 2>&1 | tee docs/agent-runs/phase-14/human-standin-smoke-docs.txt
   ```

6. p8 unchanged; must equal the value of step 0:

   ```text
   find target/rag-store-p8 -type f -exec shasum -a 256 {} + | sort | shasum -a 256
   ```

The run also writes `rag-reports/` into the store; it is not baked and not read at startup.

### 11.6 Status of this section (Phase 14, Stage A)

- **Not yet run:** D2, the rebuild, and the real `package.sh` with data. On 2026-11-21
  `target/spark-graph-p14/` and `target/rag-store-p14/` did not exist (`ls`), and no
  `human-d2-regeneration.txt` is under `docs/agent-runs/phase-14/`. The real run ID, the two
  sha256 values, the file count, and the byte count are therefore **not recorded on this page**;
  the expected values above are analysis from the reports, not results.
- **Observed so far:** only the work order 12 fixture run of `package.sh --data-index-only`
  (section 11.3) and the module tests of work orders 07 to 09 (their reports).
- **Not implemented in Phase 14:** serving backend `aws` (Track 2, Phase 15); `scripts/load-stores.sh`
  and the D3 loader subcommand (wave 2 or Phase 15, I4). See section 13 for the consequence.
- **Replay by this page's author:** `scripts/check.sh --help` (exit 0) and
  `scripts/collect-evidence.sh --help` (exit 0). `scripts/package.sh --env dev --help`,
  `scripts/smoke-test.sh --env dev --help`, and `scripts/verify-release-tree.sh --env dev --help`
  were refused by the guard for `documentation-engineer` ("is not authorized to execute ...";
  the script-authority table lists other executors), so their flags in section 12 are taken from
  reading each script's usage text and argument parser, not from a replay.

## 12. Phase 14 script changes: flags, steps, RESULT lines, exit codes

Source: the scripts as changed by work order 12 ([report](agent-runs/phase-14/work-order-12-report.md)),
read on 2026-11-21. Shared exit-code meaning (section 6): 0 OK, 1 failure during execution (an
unexpected error always exits 1 since P13-3-2), 2 usage, 3 missing prerequisite, 4 refused by
policy. Validation recorded by work order 12: `bash -n` on all 13 scripts and `shellcheck -x` on
`scripts/**/*.sh` exit 0; no script was run against real data or AWS.

### 12.1 `scripts/package.sh`

- **New flags:** `--data-run <run-id>` (`run-<32 lower-case hex>`), `--data-run-root <dir>`
  (the run root, named `run_id=<run-id>`), `--data-store <dir>`, `--data-er <dir>`: all four
  together or none (exit 2). `--data-index-only` (needs the four data flags; exit 2 otherwise).
- **Steps:** `args`, `tools`, `git`, `manifest-dir`, and with data `data-select`, `data-stage`,
  `data-approval`, then `jobs`, `image`, `manifest`. With `--data-index-only`: `args`, `tools`
  (no sbt, Docker, or JDK check), `git`, `data-select`, `data-stage`, `data-approval`, then stop
  with exit 0 (no `manifest-dir`, sbt, Docker, or manifest).
- **`RESULT` lines:**
  - `data-stage`: `RESULT data run_id=<id> load_manifest_sha256=<hex> data_index_sha256=<hex> file_count=<n> total_bytes=<n> staging=target/package-data/<id>`;
  - `data-approval`, when the record is absent or differs: a `WARN` naming the reason and
    `RESULT data_run_id=<id> load_manifest_sha256=<hex> data_index_sha256=<hex>`: **the values to
    pin** in the load approval record (section 11.4);
  - `--data-index-only`: `RESULT data-index-only: releasable_if_packaged_now=<bool> dirty=<bool> approval_match=<bool> (no sbt, Docker, or manifest)`;
  - full run: `RESULT job jar ...`, `RESULT image <name:tag> id <id> (local only; not pushed)`,
    `RESULT manifest=<path> sha256=<hex>`, and last
    `RESULT releasable=<bool> image=<name:tag> dirty=<bool> data=<bool> approval_match=<bool>`.
- **Manifest** schema `scholarchain.package-manifest/2`. New object `data` (`null` without the
  data flags): `run_id`, `load_manifest_sha256`, `data_index_sha256`, `file_count`, `total_bytes`,
  `approval_record` (`releases/approvals/dev-load-<run-id>.md`), `approval_match`. The image labels
  in `images[0].labels` include the three data labels.
- **Post-build checks in step `image`** (P14-1-2; with data only). After `docker build`, before
  any manifest is written, the script checks that the staged tree the build read is still the one
  indexed at `data-stage`. Each of the following fails with `STEP image FAIL after docker build: ...`
  and exit 1:
  - `target/package-data/<run-id>/data-index.json` is missing or a symbolic link;
  - its re-computed sha256 differs from the `data_index_sha256` of `data-stage`;
  - the staged file list differs from the indexed selection;
  - a data label of the built image differs (`sc_verify_image_data_labels` called with exit code 1).

  On success it logs
  `after docker build: data-index.json sha256 <x> equals data_index_sha256, the file list is unchanged, and the image's data labels match`.

| Exit | `package.sh` (Phase 14) |
|---|---|
| 0 | OK, including `--data-index-only` (whatever the approval match) |
| 1 | build failure; a staged data tree that differs from the selection; sizes or hashes that could not be computed; fewer than 3 export manifests in the staged index; a failed post-build check in step `image` (missing or changed `data-index.json`, changed file list, image data-label mismatch) |
| 2 | usage, including an incomplete set of data flags, `--data-index-only` without them, or a malformed run ID |
| 3 | missing prerequisite: a tool (git, jq, awk, find, sort, xargs, cmp, a sha256 tool; without `--data-index-only` also sbt, docker, JDK 17), the Docker daemon, the `prompts/` directory, a data directory, or a required data file |
| 4 | refused: environment not approved; manifest directory exists; the run ID differs from the run root name or a run manifest; a data input inside `target/package-data/`; an unsafe path, duplicate path, symbolic link, or special file in the data; more than 200,000 files or 4 GiB |

A non-matching load approval record is **not** an error for `package.sh`: it exits 0 with
`releasable=false`.

### 12.2 `scripts/deploy.sh`

- **Flags:** unchanged (`--env`, `--plan-file`, `--approved-plan-sha256`, `--package-manifest`,
  `--expect-account`, `--bootstrap-ecr`, `--allow-stateful-destroy`, `--dry-run`).
- **New step `data-approval`** after `package-manifest`, in both modes and in `--dry-run`
  (step 7). **Digest check** in `verify` (step 7).
- **`RESULT` lines:** unchanged in form; the last line of a normal deploy is
  `RESULT deploy complete: env=<env> sha=<sha> plan_sha256=<hex> image_digest=<digest> api=<url>`;
  `verify` prints `RESULT deployed revision verified: image tag <sha>, image digest <digest>, <n> running task(s), /healthz 200`.
- **Record** schema `scholarchain.deployment-record/3` (bumped from `/2` by ruling C1, work
  order 20; `/2` was bumped from `/1` by P14-1-6). New fields:
  - the `data` block: `run_id`, `load_manifest_sha256`, `data_index_sha256`, `approval_record`,
    `approved_by`, `approved_utc` (`/2`);
  - `image.running_digest_verified` (`/2`);
  - `credential_mode`: `"profile:<name>"` or `"env"` (`/3`; section 3.1).
- **Credentials:** profile mode (section 3.1) is required for the full deploy. The log line is
  `[deploy] credential mode: profile (<name>)`.

  The `rollback.sh` record uses the same schema with `data: null`.
- **Bootstrap "next" line** (P14-1-4). After `--bootstrap-ecr` the script prints
  `RESULT next (Q3 (d)): ...`. That line names `scripts/package.sh --env dev --data-run <run-id> --data-run-root <run root> --data-store <store dir> --data-er <er dir>`
  and the committed load approval record `releases/approvals/dev-load-<run-id>.md`, which must
  match.
- **`/healthz` window.** `verify` polls `/healthz` only (10 attempts). Since P14-1-1 the listener
  binds before the data is verified and opened (section 11.1), so the open time does not affect
  this check.

| Exit | `deploy.sh` (Phase 14) |
|---|---|
| 0 | success, or a clean dry run |
| 1 | failure during execution, including a failed, timed-out, or interrupted apply (also with Terraform exit 0 after an interrupt), a failed `terraform output`, a running container whose digest differs from the pushed digest, or a running task on another tag |
| 2 | usage; plan file or package manifest missing or a symbolic link |
| 3 | missing prerequisite |
| 4 | refused by policy (step 7), including, since Phase 14: a package manifest that is not schema `/2`; no `data` object; malformed data values; a missing, uncommitted, modified, or differing load approval record; `data.approval_match` not `true`; image data labels that differ |

### 12.3 `scripts/rollback.sh`

- **Flags and steps:** unchanged (`guard`, `args`, `tools`, `region`, `credentials`, `git-tree`,
  `plan-checksum`, `plan-verify`, `release-tree`, `account`, `image-check`, `apply`, `outputs`,
  `verify`, `record`). No package or load check (it builds nothing).
- **Digest check** in `verify`: every running container must report the ECR digest of the
  `--to-sha` tag (step 12). The record is schema `scholarchain.deployment-record/3` (ruling C1)
  with `credential_mode`, `data: null`, and `image.running_digest_verified`. Use profile mode
  (section 3.1).

| Exit | `rollback.sh` (Phase 14) |
|---|---|
| 0 | success, or a clean dry run |
| 1 | failure during execution, including a failed, timed-out, or interrupted apply, a failed `terraform output`, or a running container whose digest differs from the ECR digest of `--to-sha` |
| 2 | usage, including a malformed `--to-sha` or `--approved-plan-sha256`; plan file missing or a symbolic link |
| 3 | missing prerequisite |
| 4 | refused by policy, including a plan with changes outside the ECS service and task definition, or a `--to-sha` image that is not in ECR |

### 12.4 `scripts/smoke-test.sh`

- **New flags:**
  - `--expect-unready`: `/readyz` 503 is the expected answer (service deployed before it is
    ready). A 503 passes with `RESULT readyz=503 expected` and makes the result partial
    (`readyz unready (expected)`); a 200 passes with `RESULT readyz=200 (ready; --expect-unready was not needed)`;
    any other status fails `http-readyz`. Up to 3 attempts, 10 s each. **Cannot be combined with
    `--require-query`** (exit 2).
  - `--expect-digest sha256:<64 hex>`: step `ecs` also requires every running container to report
    exactly that `imageDigest` (use the deployment record's `image.pushed_digest`). Optional; a
    malformed value exits 2.
  - `--readyz-wait <seconds>` (follow-on to P14-1-1): how long step `http-readyz` polls `/readyz`
    for 200 (smoke-test.sh header and `readyz_poll`).
    - Default 300; allowed 0 to 900, where 0 means one attempt. Any other value exits 2.
    - It polls every 10 s, each request bounded by `--max-time 10`, so the step ends at most
      `<seconds>` + 10 s after it started.
    - Each attempt after the first prints a line on stderr:
      `RETRY <n> http-readyz GET <url> status <code> elapsed <s>s of <wait>s`.
    - Success prints `RESULT readyz=200 after <n> attempt(s)`.
    - At the deadline it prints `STEP http-readyz FAIL GET /readyz did not answer 200 within <wait>s (...)`
      and the run exits 1. A failed verification or open keeps `/readyz` 503 for the task's life,
      so the step cannot pass later.
    - Not used with `--expect-unready`, which keeps its own unready check (at most 3 attempts,
      stopping at the first 503 or 200).
    - Startup rule (P14-2-3, P14-3-1): if the local container check measured `startupMs` above
      240000, the release-gate command must pass `--readyz-wait` of at least
      ceil(`startupMs`/1000) + 60, and at most 900. The check passes only below 840000 (section
      13, "Local container check (step 6)").
- **New step `alarms`** (after `s3-vectors`; read-only; needs an outputs file): one
  `aws cloudwatch describe-alarms --region us-east-2 --alarm-names <alarm_names> --alarm-types MetricAlarm CompositeAlarm --output json`
  call (a retried read, 120 s bound), over the `alarm_names` output **without** the AWS-created
  `TargetTracking-*` alarms (the CPU target tracking at min = max keeps its low alarm in
  `ALARM`). Prints one `ALARM-STATE <name> <state>` line per alarm, then
  `RESULT alarms=PASS no critical alarm active (<n> alarms; <k> INSUFFICIENT_DATA; target-tracking alarms excluded)`
  or `RESULT alarms=FAIL critical alarm(s) active: <names>; missing: <names>` and
  `STEP alarms FAIL ...`. An empty alarm list or more than 100 names also fails.
- **Other `RESULT` lines:** a plain `/readyz` 200 prints `RESULT readyz=200 after <n> attempt(s)`; the summary line
  adds `digest=<digest>` (with `--expect-digest`) and `readyz_ready=<bool>`.

| Exit | `smoke-test.sh` (Phase 14) |
|---|---|
| 0 | every check that ran passed: `RESULT smoke=full`, or `RESULT smoke=partial (...)` (including `readyz unready (expected)` with `--expect-unready`), or a clean dry run (`RESULT smoke=dry-run`) |
| 1 | a check failed (including `alarms`, a digest mismatch in `ecs`, `/readyz` not 200 within `--readyz-wait`, a `/readyz` other than 503 or 200 with `--expect-unready`, and the `CLAUDECODE` refusal of the paid query); with `--require-query`, a partial result |
| 2 | usage: bad input, including a malformed `--expect-digest`, a `--readyz-wait` outside 0 to 900, `--expect-unready` with `--require-query`, `--require-query` without `SC_SMOKE_API_KEY`, `--dry-run` without `--terraform-outputs` or `--api-endpoint`, a missing or malformed outputs file |
| 3 | missing prerequisite |
| 4 | refused: environment, Region, static key, outputs of another environment, or the `terraform output` path under `CLAUDECODE` |

### 12.5 `scripts/collect-evidence.sh`

- **New flag `--runs-dir <dir>`:** the human's run-log directory, outside the repository. It must
  exist and not be a symbolic link (exit 2 otherwise) and lie outside the repository (exit 4
  otherwise). Default: `~/scholarchain-runs/phase-<NN>/` when `--phase <NN>` is given and that
  directory exists, else skipped with a log line. Run logs are copied to
  `runs/<runs-dir name>/<relative path>`, at most 6 levels deep, symbolic links not followed,
  through the same screen (extension allowlist, 5 MB, NUL, and secret checks); their source is
  recorded with `$HOME` shown as `~`, and they count as `remapped: true`.
- **Also gathered:** `releases/deployments/*.md` and `releases/load-runs/*.json` (section 8).
- Usage text replayed (`scripts/collect-evidence.sh --help`, exit 0):
  `Usage: scripts/collect-evidence.sh [--env <name>] [--phase <NN>] [--runs-dir <dir>]`.

| Exit | `collect-evidence.sh` (Phase 14) |
|---|---|
| 0 | OK |
| 1 | failure, including a destination path that `.gitignore` would hide (before or after writing) or a failed `git check-ignore` |
| 2 | usage, including a `--runs-dir` that does not exist or is a symbolic link |
| 3 | missing prerequisite |
| 4 | refused: secret pattern found, total over 50 MB, output directory exists, two sources map to one destination, nothing to collect, a runs directory inside the repository, a runs-directory path with a tab or newline |

### 12.6 `scripts/run-bounded-pipeline.sh`

- **`--execute`** now needs `--label <label>` or `--run-id run-<32 hex>` (exit 2), and
  `--approval-ref` (exit 4 without it), which must be exactly
  `releases/approvals/dev-pipeline-<label>.md` (characters outside `[A-Za-z0-9._/:=+@,-]`
  exit 4).
- **New step `approval-record`** (after the budget step, before any AWS call, dry run too):
  prints the values to pin in every run, as
  `RESULT pipeline approval record to write and commit: releases/approvals/dev-pipeline-<label>.md with label: <label>, inputs_sha256: <hex>, env: dev, account: <SC_AWS_ACCOUNT_ID>, max_cost_usd: <at least the estimate, at most 8>, approved_by, approved_utc`.
  The record, written and committed by the human, must be committed at HEAD and unmodified, with
  exactly one line each of:

  ```text
  label: <label>
  inputs_sha256: <64 hex>
  env: dev
  account: <12-digit account id, equal to SC_AWS_ACCOUNT_ID>
  max_cost_usd: <decimal USD, at least the run estimate, at most 8>
  approved_by: <name>
  approved_utc: <ISO-8601>
  ```

  `inputs_sha256` is the sha256 of the text of one `<sha256>  <path>\n` line per configured
  bounded input, sorted by path (`LC_ALL=C`). With `--execute` a missing or mismatched record
  exits 4; a dry run only warns ("--execute would refuse").
- The `WARN` line wrap is fixed (`join_words`), and the script's `on_err` exits 1.
- **Credentials (ruling C1, work order 20):** the script's own credential code is replaced by the
  shared guard (section 3.1), so both modes work. An `SC_AWS_PROFILE` line in the config file is
  ignored with a `WARN`. The run record has `credential_mode`; its schema was
  `scholarchain.pipeline-run-record/2` then and is `/3` since Phase 15 (section 15.5).

| Exit | `run-bounded-pipeline.sh` (Phase 14) |
|---|---|
| 0 | dry run printed, or execution proved |
| 1 | runtime failure (an unexpected error also exits 1) |
| 2 | usage, including an unknown stage, a missing or malformed outputs file, a missing `--cost-ledger`, and `--execute` without `--label` or `--run-id` |
| 3 | missing tool |
| 4 | refused: precondition, invalid configuration, budget, dirty tree with `--execute`, a stage that is not implemented, `--execute` without `--approval-ref`, an `--approval-ref` with bad characters, or (with `--execute`) an approval record that is not the record of this run, is missing, uncommitted, or modified, or does not match |

### 12.7 Header-only changes

P13-3-3 (`deploy.sh`, `rollback.sh`, `cleanup.sh`: the state backup also after INT or TERM) and
P13-3-4 (`verify-release-tree.sh`: the exit-2 and exit-4 cases listed in its header) changed only
header text; `run-experiment.sh` quoted two literals for shellcheck with no behaviour change.

## 13. Phase 14 lifecycle order

"Agent" means an executor listed for that script in [`docs/agents.md`](agents.md); every
AWS-mutating step is run by the human, outside Claude Code. No step of this section has been run
yet (section 11.6). Record every human run with `2>&1 | tee` as in section 5. Approval records
under `releases/approvals/` are written and committed by the human only.

**Credentials (ruling C1).** From ruling C1 onward, every human-run AWS step of this table runs in
profile mode with `SC_AWS_PROFILE=scholarchain-process`, after the session preamble of section
3.1. That covers the full plan (step 10), the deploy (step 11), and the smoke tests and Neptune
commands that follow. Each script log must show `credential mode: profile (scholarchain-process)`;
stop if it shows `env`. Env mode (about 15 minutes) cannot carry the full apply, which creates
Neptune (15 to 25 minutes). Plan 02 is void: it was never approved or committed
([`human-rulings.md`](agent-runs/phase-14/human-rulings.md), "Ruling C1", orchestrator notes).
The ruling's own order after the C1 commit is in
[`stage-b-commands.md`](agent-runs/phase-14/stage-b-commands.md), "Stage C from ruling C1
onward": package at the new commit, full plan 03, approval record, release-tree check, a
normal-mode deploy dry run, then the deploy.

| # | Step | Who | Command or action |
|---|---|---|---|
| 1 | D2 regeneration | human (`spark-engineer` prepared) | section 11.5.1 |
| 2 | Stand-in rebuild | human (`rag-engineer` prepared) | section 11.5.2 |
| 3 | Data index values | `infra-engineer`, `deploy-engineer`, or the human | `scripts/package.sh --env dev --data-run run-038f46c4fec96549c8eff2ff2e90d2d7 --data-run-root target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --data-store target/rag-store-p14 --data-er target/er-decisions/slice-er-v3-adjv2 --data-index-only`; take `run_id`, `load_manifest_sha256`, `data_index_sha256` from the `RESULT data_run_id=...` line (the values to pin) |
| 4 | Load approval record | human | write `releases/approvals/dev-load-<run-id>.md` (section 11.4) and commit it; this commit is the planned commit X of steps 5 to 9 |
| 5 | Releasable package | `infra-engineer`, `deploy-engineer`, or the human | at X, from a clean tree: step 3 command without `--data-index-only`; expect `RESULT releasable=true ... data=true approval_match=true` and `target/package/<X sha12>/package-manifest.json` |
| 6 | Local container check of the image | human (outside Claude Code; no AWS, no paid call) | "Local container check (step 6)" below; must pass before step 7 |
| 7 | ECR bootstrap plan and approval | human | at X: `scripts/plan.sh --env dev --phase 14 --target ecr-bootstrap --expect-account <12-digit account id>` (step 4); review; write and commit `releases/approvals/dev-<plan-sha12>.md` (step 5); `deploy-engineer` runs `scripts/verify-release-tree.sh --env dev --source-sha <X> --plan-sha256 <plan_file_sha256>` (step 6) |
| 8 | Bootstrap deploy | human (`deploy-engineer` prepares) | `scripts/deploy.sh --env dev --bootstrap-ecr ...` (step 7a), with the step 5 package manifest |
| 9 | Secret puts | human | "Secret puts" below |
| 10 | Full plan and approval | human, profile mode (section 3.1) | commit the bootstrap evidence and the deployment record (HEAD Y); at Y: `scripts/plan.sh --env dev --phase 14 --expect-account <12-digit account id>`; `scripts/package.sh` at Y (step 5 command; the load record is already committed, so it is releasable); write and commit the approval record; `verify-release-tree.sh` against Y |
| 11 | Deploy | human (`deploy-engineer` prepares), profile mode required (section 3.1) | normal-mode `--dry-run` first, then `scripts/deploy.sh --env dev ...` (step 7b) |
| 12 | Readiness smoke | `deploy-engineer` (read-only, under a work order that authorizes read-only AWS access) or the human; no `SC_SMOKE_API_KEY` | `scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json --expect-sha <Y> --expect-digest <pushed_digest> --expect-unready` |
| 13 | Full smoke test with alarms | human | step 8 release-gate command (`--researcher "Mengying Zhao" --require-query`); if step 6 measured `startupMs` above 240000, add `--readyz-wait` of at least ceil(`startupMs`/1000) + 60, at most 900 (P14-2-3, P14-3-1); the `alarms` step runs in it; only `RESULT smoke=full` with exit 0 passes |
| 14 | Neptune stop and start | human | "Neptune stop and start" below |
| 15 | Evidence | any agent or the human | `scripts/collect-evidence.sh --phase 14` (collects `~/scholarchain-runs/phase-14/` when it exists) |

Ordering constraints, from the scripts:

- Steps 5 and 7 must be at the **same commit** X: `deploy.sh` requires the package manifest at
  `target/package/<source_git_sha12>/` with `git_sha` equal to the plan's `source_git_sha`. Between
  them the human commits nothing outside `docs/agent-runs/` (the plan evidence is allowed). The
  same holds for the full plan and the step 10 package at Y.
- The load approval record (step 4) comes before steps 5 and 7, because the bootstrap deploy also
  runs `data-approval` and the release-tree rule allows only the plan approval record in later
  commits (I3; [work order 12 report](agent-runs/phase-14/work-order-12-report.md), risks).
- Step 12 accepts 503 or 200 on `/readyz`. After the listener binds, the task runs the data
  verification and the stand-in checks in the background before `/readyz` can be 200 (estimated
  30 to 120 s, unmeasured; [work order 09
  report](agent-runs/phase-14/work-order-09-report.md)). Step 13 waits for 200 with
  `--readyz-wait` (default 300 s). Run no smoke test during a deployment (section 14).
- **`scripts/load-stores.sh` (Track 2) is not on the Phase 14 path.** It was authored in Phase 15
  (section 15.4). In Phase 14 the cloud stores (Neptune, DynamoDB, S3 Vectors) are
  created by Terraform but not loaded by any script on this page, and the service reads only the
  baked data.

### Local container check (step 6)

Source: [`local-container-check.md`](agent-runs/phase-14/local-container-check.md) (specified by
`service-engineer`, saved by the orchestrator, 2026-11-22). **Human-run, outside Claude Code; not
yet run.** No AWS call and no paid call. The documentation agent may not run Docker, so nothing
below is replayed. Run it from the repository root after `package.sh` has built the releasable
image (step 5) and before any AWS plan or apply. Record the outputs, never the key files, in
`docs/agent-runs/phase-14/human-local-container-check.txt`.

Purpose: the first run of `LocalRuntime.open` on the real baked run, at the Fargate size (0.5
vCPU, 3 GiB, read-only root, `/tmp` tmpfs), on the local machine instead of in AWS.

1. **Image.** `package.sh` tags it `scholarchain-dev-services:<sha>` (a dirty tree gives
   `<sha>-dirty`, which is never releasable):

   ```text
   SHA=<packaged git sha>
   docker image inspect --format '{{.Architecture}} {{.Os}}' scholarchain-dev-services:$SHA
   ```

   Expected: `arm64 linux`.

2. **Local key files** (mode 600; no value appears in a command):

   ```text
   umask 077
   printf 'SCHOLARCHAIN_API_KEY=%s\nANTHROPIC_API_KEY=local-check-not-a-key\n' "$(openssl rand -hex 24)" > "$HOME/.sc-local-check.env"
   sed -n 's/^SCHOLARCHAIN_API_KEY=/X-Api-Key: /p' "$HOME/.sc-local-check.env" > "$HOME/.sc-local-check.hdr"
   chmod 600 "$HOME/.sc-local-check.env" "$HOME/.sc-local-check.hdr"
   ```

   The API key is a throwaway random value, not the real service token. `ANTHROPIC_API_KEY` is a
   dummy, because readiness never calls the model. `VOYAGE_API_KEY` is not needed. Do not set
   `SCHOLARCHAIN_API_KEY_SECRET_ARN`.

3. **Run:**

   ```text
   docker run --rm -d --name sc-local-check \
     --platform linux/arm64 \
     --read-only \
     --tmpfs /tmp:rw,nosuid,nodev,size=512m,mode=1777 \
     --memory 3g --memory-swap 3g --cpus 0.5 \
     -p 127.0.0.1:8080:8080 \
     --env-file "$HOME/.sc-local-check.env" \
     -e AWS_EC2_METADATA_DISABLED=true \
     -e SCHOLARCHAIN_ENVIRONMENT=dev \
     -e SCHOLARCHAIN_AWS_REGION=us-east-2 \
     -e SCHOLARCHAIN_AWS_ACCOUNT_ID=000000000000 \
     -e SCHOLARCHAIN_RAW_BUCKET=example-raw \
     -e SCHOLARCHAIN_CURATED_BUCKET=example-curated \
     -e SCHOLARCHAIN_GRAPH_BUCKET=example-graph \
     -e SCHOLARCHAIN_RAG_BUCKET=example-rag \
     -e SCHOLARCHAIN_REPORTS_BUCKET=example-reports \
     -e SCHOLARCHAIN_LOGS_BUCKET=example-logs \
     -e SCHOLARCHAIN_NEPTUNE_ENDPOINT=neptune.example.invalid \
     -e SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX=example- \
     -e SCHOLARCHAIN_VECTOR_BUCKET=example-vectors \
     -e SCHOLARCHAIN_EMBEDDING_MODEL_ID=example-embedding-model \
     -e SCHOLARCHAIN_EMBEDDING_MODEL_VERSION=example-embedding-v1 \
     -e SCHOLARCHAIN_EMBEDDING_PROVIDER=example-provider \
     -e SCHOLARCHAIN_SYNTHESIS_MODEL_ID=claude-haiku-5-5 \
     -e SCHOLARCHAIN_VERIFICATION_MODEL_ID=example-verification-model \
     -e SCHOLARCHAIN_SERVICE_ROLE=all \
     -e SCHOLARCHAIN_HTTP_PORT=8080 \
     -e SCHOLARCHAIN_METRICS_ENABLED=true \
     -e SCHOLARCHAIN_SERVING_BACKEND=image-standin \
     -e SCHOLARCHAIN_PROMPTS_DIR=/opt/scholarchain/prompts \
     scholarchain-dev-services:$SHA
   ```

   The dummy values are the set the services test suite uses (`TestSupport.required`), and none
   is secret. No AWS credentials are passed and no Secrets Manager ARN is set, so the source says
   no outbound call happens at startup or on `/readyz`.

   **Never send `POST /v1/query` in this check.** With the dummy key it would make an HTTPS call
   to Anthropic that fails: no cost, but a network call.

4. **Checks:**
   1. `docker logs -f sc-local-check`. Since P14-1-1 the listener binds before the verification
      and the open, so the log shows two events, in order:
      - first `"event":"services.listening"` (role, port 8080, keySource `environment`). From here
        `/healthz` is 200 and `/readyz` is 503;
      - then, when the verification and the open finish, one `"event":"services.started"` line with
        `"ready":true,"runtimeSource":"image-standin","startupMs":<n>`, `"runId"`, and
        `"dataIndexSha256"`. Compare `runId` and `dataIndexSha256` with `run_id` and
        `data_index_sha256` in `releases/approvals/dev-load-<run-id>.md`.

      On a refusal you see a `"event":"runtime.unavailable"` line (backend, path, reason), then
      `services.started` with `"ready":false` and no `runId`; `/readyz` then stays 503 for the
      container's life. "Picked up JAVA_TOOL_OPTIONS ..." is expected.
   2. Right after `services.listening`: `curl -sS -i http://127.0.0.1:8080/healthz` gives HTTP
      200, `{"status":"ok"}`. A `/readyz` request before `services.started` gives 503 `not_ready`,
      which is expected.
   3. After `services.started` with `"ready":true`: `curl -sS -i http://127.0.0.1:8080/readyz`
      gives HTTP 200,
      `{"status":"ready","checks":{"auth":"ok","runtime":"ok","run":"ok","circuits":"ok"}}`, with
      an `X-Request-Id` header.
   4. Optional, no LLM call:
      `curl -sS -H @"$HOME/.sc-local-check.hdr" http://127.0.0.1:8080/metrics` gives 200 and a
      `counters` object (401 without the header; needs curl 7.55 or later).
   5. Memory: `docker stats --no-stream sc-local-check` for the current figure, and the peak with
      `docker exec sc-local-check cat /sys/fs/cgroup/memory.peak` (bytes; must be well below
      3221225472).
   6. Clean up: `docker stop sc-local-check` and
      `rm "$HOME/.sc-local-check.env" "$HOME/.sc-local-check.hdr"`.

**Pass criteria** (all must hold):
- `/healthz` answers 200 right after `services.listening`.
- `services.started` shows `"ready":true`, with `startupMs` (the time from configuration load to
  runtime ready) below 840000.
- Its `runId` and `dataIndexSha256` equal the load approval record.
- `/readyz` answers 200 with all four checks `ok`.
- Peak memory is below 3 GiB.

Any failure stops the path before AWS: report the `runtime.unavailable` line and route it to the
owner.

**The startup rule (review findings P14-2-3 and P14-3-1; one rule).**
- **Rule.** The check passes when `startupMs` is below 840000. If `startupMs` is above 240000, the
  release-gate smoke test (section 13, step 13; step 8) must pass `--readyz-wait` of at least
  ceil(`startupMs`/1000) + 60, and at most 900.
- **Why these bounds** (they leave no unreachable band):
  - Up to 240000, the default `--readyz-wait` of 300 s already covers the startup plus 60 s.
  - Below 840000, the required wait is at most 840 + 60 = 900, the script's maximum.
- **Examples.**
  - `startupMs` 412345 needs `--readyz-wait` of at least 473 (ceil(412.345) = 413, plus 60).
  - `startupMs` 200000 needs no flag: the default 300 is enough.
- **Scope.** This bound is a check criterion, not an ECS setting (section 14, ruling G1). Source: [`local-container-check.md`](agent-runs/phase-14/local-container-check.md),
"Pass criteria".

**Risks named by the source:**
- This is the first run of `LocalRuntime.open` on the real run, so a failure is a real finding.
- Startup time and memory have not been measured.
- The 512m tmpfs is assumed to be enough.
- `memory.peak` needs a recent kernel; otherwise poll `docker stats` during startup.
- Log fields are cut to 256 characters.

### Secret puts (step 9)

The human runs each line on its own, in their own terminal (not Claude Code), with
`AWS_REGION=us-east-2`. The credentials are either the scholarchain temporary credentials
exported (env mode) or, since ruling C1, the profile-mode shell of the section 3.1 preamble,
through `AWS_PROFILE`. `read -s` reads a value without
echoing it; no value is echoed, written to a log, or given to an agent. Record only the ARN and
version ID that each put prints.

Sources:
- the block below is copied exactly from
  [`stage-b-commands.md`](agent-runs/phase-14/stage-b-commands.md), section "First Stage C
  command";
- the form follows human ruling S1 ([`human-rulings.md`](agent-runs/phase-14/human-rulings.md),
  "Ruling S1"): the stdin form `--secret-string file:///dev/stdin` only;
- the three secret names were checked against Terraform there.

Each value is piped from `printf`, which is a shell builtin, so the value never appears in any
process's argv. `'%s'` adds no trailing newline. The directory `~/scholarchain-runs/phase-14`
must already exist with mode 700 (`mkdir -p -m 700 ~/scholarchain-runs/phase-14`, created
earlier in `stage-b-commands.md`).

```text
read -s SC_SECRET_VALUE
printf '%s' "$SC_SECRET_VALUE" | aws secretsmanager put-secret-value --region us-east-2 --secret-id scholarchain-dev/anthropic-api-key --secret-string file:///dev/stdin --query '{arn:ARN,version:VersionId}' --output text
unset SC_SECRET_VALUE
read -s SC_SECRET_VALUE
printf '%s' "$SC_SECRET_VALUE" | aws secretsmanager put-secret-value --region us-east-2 --secret-id scholarchain-dev/voyage-api-key --secret-string file:///dev/stdin --query '{arn:ARN,version:VersionId}' --output text
unset SC_SECRET_VALUE
SC_SECRET_VALUE="$(openssl rand -hex 32)"
printf '%s' "$SC_SECRET_VALUE" | aws secretsmanager put-secret-value --region us-east-2 --secret-id scholarchain-dev/api-auth-token --secret-string file:///dev/stdin --query '{arn:ARN,version:VersionId}' --output text
install -m 600 /dev/null ~/scholarchain-runs/phase-14/smoke-api-key && printf '%s' "$SC_SECRET_VALUE" > ~/scholarchain-runs/phase-14/smoke-api-key
unset SC_SECRET_VALUE
```

The `install` and `printf` line keeps the API token in a mode-600 file outside the repository, so
that `SC_SMOKE_API_KEY` can later be read with
`read -r SC_SMOKE_API_KEY < ~/scholarchain-runs/phase-14/smoke-api-key` without displaying it;
skip it to keep the token in a password manager instead. Caution: that file lies inside
`~/scholarchain-runs/phase-14/`, which `collect-evidence.sh --phase 14` reads by default. It has
no `.txt` extension, so the extension allowlist excludes it (`EXCLUDED`, never copied), but keep
any copy of the token out of `.txt` files there.

### Neptune stop and start (step 14)

Cluster `scholarchain-dev-graph` (Terraform output `neptune_cluster_identifier`); the human runs
these ([`readiness-plan.md`](agent-runs/phase-14/readiness-plan.md), section 4 g):

```text
aws neptune describe-db-clusters --region us-east-2 --db-cluster-identifier scholarchain-dev-graph --query 'DBClusters[0].Status' --output text
aws neptune stop-db-cluster --region us-east-2 --db-cluster-identifier scholarchain-dev-graph
aws neptune start-db-cluster --region us-east-2 --db-cluster-identifier scholarchain-dev-graph
```

After a start, poll the status until it is `available`. Caveats:

- **Service limit (AWS documentation, checked 2026-11-21):** "After seven days, Neptune
  automatically starts your DB cluster again to make sure that it doesn't fall behind any required
  maintenance updates." While stopped, only cluster storage, manual snapshots, and automated
  backup storage are charged
  (https://docs.aws.amazon.com/neptune/latest/userguide/manage-console-stop-start.html, "Overview
  of stopping and starting a Neptune DB cluster").
- A stopped cluster cannot be modified, so start it before any plan or apply (readiness plan).
- `smoke-test.sh`'s `neptune` step fails on a stopped cluster. The readiness plan says `/readyz`
  is 503 while the cluster is stopped; that was written for the AWS-backed runtime. The
  `image-standin` backend reads only the baked data, so its `/readyz` is not expected to depend on
  Neptune (not verified).

## 14. Phase 14 limitations

Disclosed as ruled; none of them is fixed in Phase 14. Phase 15 changes some of them (section 15.2):
evidence and explain records go to DynamoDB, graph and evidence have container health checks, and
backend `aws` exists behind configuration.

- **In-memory request state, one task, brief deploy overlap (D5/D7).** The job, idempotency,
  query-record, and evidence stores live in one JVM. The query service runs one task
  (`query_max_count = 1`, T3), so within one task's lifetime jobs, replays, and evidence lookups
  behave as specified. During a rolling deployment the old and new task overlap briefly: a request
  routed to the other task sees none of the first task's jobs, `Idempotency-Key` reservations, or
  evidence (404, or a second paid workflow run for a replayed key), and every record is lost when
  the old task stops. Run no smoke test during a deployment. Capacity is bounded by
  `services.query.max-records` per store (503 when full). Source: the Phase 14 disclosure in
  `modules/services/src/main/scala/scholarchain/services/Ports.scala`; [Phase 14
  `human-rulings.md`](agent-runs/phase-14/human-rulings.md), D5/D7.
- **Audit records under `/tmp` are lost on task stop (E1 point 5).** The `image-standin` backend
  writes query sessions, evidence bundles, and query audits under
  `/tmp/scholarchain/audit` (`SCHOLARCHAIN_AUDIT_ROOT`), task-local storage that is lost when the
  task stops or is replaced. Accepted by the human and to be disclosed in the deployment report
  and the Phase 17 README limitations (I7).
- **No health-check grace period and no container health check (ruling G1, 2026-11-22).** The
  human chose "Grace 0 / omitted (Recommended)", which revises the 300 s part of E1 ruling 3. The
  512 CPU / 3072 MiB task size stands ([Phase 14
  `human-rulings.md`](agent-runs/phase-14/human-rulings.md), "Ruling G1").
  - **What Terraform does now.** It defaults `query_health_check_grace_period_seconds` to `0`,
    and at 0 the attribute is not sent (`infra/terraform/variables.tf`,
    `infra/terraform/environments/dev.tfvars`, read 2026-11-22). The query service has no load
    balancer, no VPC Lattice, and no container health check: the image has no `HEALTHCHECK`
    ([work order 10 report](agent-runs/phase-14/work-order-10-report.md)). So ECS waits only for
    the task to reach RUNNING.
  - **What the AWS reference says.** The ECS CreateService reference (checked 2026-11-21) states
    that the grace period applies only to "Elastic Load Balancing, VPC Lattice, and container
    health checks" and that "If you do not use any of the health checks, then
    `healthCheckGracePeriodSeconds` is unused"
    (https://docs.aws.amazon.com/AmazonECS/latest/APIReference/API_CreateService.html,
    "healthCheckGracePeriodSeconds").
  - **Consequence 1: the open time does not affect deploy verification.** `deploy.sh` and
    `rollback.sh` verify `/healthz` only. Since P14-1-1 the listener binds before the data
    verification and `LocalRuntime.open` (section 11.1), so the open time affects only when
    `/readyz` turns 200. `smoke-test.sh` waits for that (`--readyz-wait`, default 300 s, at most
    900 s; section 12.4).
  - **Consequence 2: a task whose `/readyz` stays 503 is not replaced by ECS.** A failed
    verification or open keeps `/readyz` 503 for the life of the task. Readiness is observed only
    through `smoke-test.sh` (steps 12 and 13).
- **The service reads the baked export, not the cloud stores (D1 Track 1, Option C).** Track 2
  (the AWS-backed read path, serving backend `aws`) is a Phase 15 work item; until it passes, the
  disclosure of the D1 ruling applies.
- **Unmeasured:** real startup time and memory at 0.5 vCPU and 3 GB on the real data ([work order 09
  report](agent-runs/phase-14/work-order-09-report.md), risks).

## 15. Phase 15: services, store loading, pipeline, and experiments

Written by work order 12 on 2026-11-24 (UTC) from the script headers, usage texts, Terraform, and
the [Phase 15 work-order reports](agent-runs/phase-15/). **First real run: Phase 15. Nothing in
this section has been run against AWS when it was written, and the documentation agent executed
none of it.** No experiment result exists yet. Results will be in `experiments/results/`. Estimates
below are labelled as such.

### 15.1 Order

Each AWS step is human-run outside Claude Code, in profile mode (section 3.1), with the log in
`~/scholarchain-runs/phase-15/`. The human writes and commits every approval record first.

| # | Step | Where |
|---|---|---|
| 1 | Full `scripts/check.sh` and the two Python self-tests (15.7), then the prep commit | step 2, 15.7 |
| 2 | Start Neptune and wait until it is `available` (needed by step 4's full smoke test, see 15.3, and by steps 5 and 6) | section 13, "Neptune stop and start" |
| 3 | Package, plan, approval record, `verify-release-tree.sh`, dry run, deploy | steps 3 to 7; predicted plan, before any plan was run: add 25, change 3, destroy 1 (the destroy is the old query task definition revision) ([work order 03 report](agent-runs/phase-15/work-order-03-report.md)) |
| 4 | Full smoke test over the three services | 15.3 |
| 5 | `load-stores.sh`: upload, load, verify | 15.4 |
| 6 | Read-only live test of DynamoDB and S3 Vectors from the Mac; Neptune is checked by `verify-stores` inside the VPC | 15.4 |
| 7 | Experiment A: EMR Hadoop, local entity resolution, EMR Spark | 15.5 |
| 8 | Experiments D, then F (after D's scale-in), and E | 15.6 |
| 9 | Switch to backend `aws`, only if the live checks pass: a second plan and deploy, then smoke | 15.2 |
| 10 | Derive, collect evidence, stop Neptune if it is not needed | 15.7, 15.8 |

The clean-tree rule applies to `run-bounded-pipeline.sh --execute` and to every
`run-experiment.sh` run: commit the load records, the pipeline run record, and the raw run directory
before the next run. `load-stores.sh` needs no clean tree; it records the Git SHA and the dirty flag.

### 15.2 Three services, routes, and configuration

One image, three ECS services, 512 CPU / 3072 MiB each
([`readers.tf`](../infra/terraform/modules/runtime/readers.tf),
[`dev.tfvars`](../infra/terraform/environments/dev.tfvars), `Routes.scala`):

| Service (`SCHOLARCHAIN_SERVICE_ROLE`) | Serves | Tasks | API Gateway routes | Throttle (rate/burst) |
|---|---|---|---|---|
| `query` | `POST /v1/query`, `GET /v1/jobs/{jobId}`, `.../result` | 1 | `ANY /v1/{proxy+}`, `/healthz`, `/readyz` | 10/20 |
| `graph` | `GET /v1/graph/nodes/{nodeId}`, `.../neighbors` | 1 to 3 | `GET /v1/graph/{proxy+}`; `GET /svc/graph/readyz` | 300/300; readyz 10/20 |
| `evidence` | `GET /v1/evidence/{evidenceId}`, `GET /v1/explain/{queryId}` | 1 to 3 | `GET /v1/evidence/{proxy+}`, `GET /v1/explain/{proxy+}`; `GET /svc/evidence/readyz` | 300/300; readyz 10/20 |

Every role also has `/healthz`, `/readyz`, and `/metrics`; a route of another role answers the typed
404. `graph` and `evidence` scale on average CPU (target 50%, cooldowns 60 s) and have a container
health check on `/readyz` (start period 300 s). They get no model keys.

| Setting (dev value) | Meaning |
|---|---|
| `SCHOLARCHAIN_REQUEST_RECORDS` (`dynamodb`; code default `memory`) | Finished evidence and explain records are also written to the table `query-records`, so any evidence task can serve them. They expire by TTL. An unknown ID is 404; a DynamoDB failure is 503 `NOT_READY`, or 503 `CIRCUIT_OPEN`. A failed write does not fail the answer and is not retried: that query's evidence then answers 404 from the evidence service. Jobs and idempotency stay in the query task's memory |
| `SCHOLARCHAIN_SERVING_BACKEND` (`image-standin`, per service) | `aws` is a **hybrid**: graph from Neptune, vectors from S3 Vectors, semantic context from S3; analytics, identity, and audit stay baked. It needs a COMPLETE load of the same run ID. A refused open keeps `/readyz` 503 for the task's life, so load first, then switch. Terraform: `query_serving_backend`, `graph_serving_backend`, `evidence_serving_backend` |
| `SCHOLARCHAIN_SEMANTIC_QUERY_VECTORS` (`disabled`) | `stored-document` uses the subject's stored vector as the query vector (15.9) |
| `SCHOLARCHAIN_DYNAMODB_INDEX_PREFIX` (not set) | Optional DynamoDB index-name prefix |

Sources: [WO 06](agent-runs/phase-15/work-order-06-report.md),
[WO 08](agent-runs/phase-15/work-order-08-report.md), and
[WO 09](agent-runs/phase-15/work-order-09-report.md) reports.

### 15.3 `deploy.sh`, `rollback.sh`, `smoke-test.sh`

**`deploy.sh` and `rollback.sh`** verify query, graph, and evidence: newest task definition
revision, one deployment, rollout COMPLETED, running at least desired and at least 1, pending 0,
within 300 s after `services-stable`; otherwise exit 1. The record stays schema
`scholarchain.deployment-record/3` and gains `ecs.services[]`. Exit 4 when a deploy or rollback plan
does not keep both readers. `rollback.sh` also exits 4 (step `target-services`) for a `--to-sha`
from before the reader services. Going back that far needs a deploy of a commit that also restores
the configuration ([WO 16 report](agent-runs/phase-15/work-order-16-report.md)).

**`smoke-test.sh`** (the release-gate command is in step 8):

- New steps: `http-graph-readyz`, `http-evidence-readyz` (polled like `/readyz`), `ecs` over the
  three services, and `graph-route` (one authenticated graph read; human only; no LLM call).
  `RESULT smoke=full` needs all of them.
- `--graph-node <id>`: the node of `graph-route`. With `--require-query`, an ID is required (here or
  as `--researcher`), else exit 2.
- `--http-only`: health, the three readiness checks, and the error path; no AWS credentials and no
  aws or terraform command, so agents may run it. Needs `--terraform-outputs` or `--api-endpoint`;
  not with `--require-query`, `--expect-sha`, or `--expect-digest` (exit 2). Ends
  `RESULT smoke=http-only (...)`.

  ```text
  scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json --http-only
  ```

- `--alarm-wait <seconds>` (0 to 900, default 300): repeats the `alarms` check every 30 s only while
  the sole problem is a `-running-tasks` alarm. Still in ALARM at the bound fails. Any other active or
  missing alarm fails at once.
- The `neptune` step fails while Neptune is stopped (the script requires `available`), so a stopped
  cluster cannot give `smoke=full`, also with `image-standin`. `plan.md` (H3) says Neptune is not
  needed for the stand-in smoke; the script governs.

### 15.4 `load-stores.sh`

Loads the approved run into Neptune, DynamoDB, and S3 Vectors. It sends S3 conditional puts (one per
object, at most 8 at a time) and starts one ECS task per part, as the loader task role, on the
revision the query service runs. No delete, overwrite, automatic stop, or task rerun. A vector that
is not in the embedding cache is refused, never embedded again.

```text
SC_AWS_PROFILE=scholarchain-process scripts/load-stores.sh --env dev --run-id run-038f46c4fec96549c8eff2ff2e90d2d7 --run-root target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --data-store target/rag-store-p14 --terraform-outputs target/deploy/dev-terraform-outputs.json --expect-account <12-digit account id> --cost-ledger docs/agent-runs/phase-15/cost-ledger.md --dry-run 2>&1 | tee ~/scholarchain-runs/phase-15/<utc>-load-stores-dry-run.txt
```

| Mode | Does |
|---|---|
| default | upload, load, verify |
| `--upload-only` | upload only |
| `--load-only` | load only; first checks, read-only, that the upload is complete |
| `--verify-only` | verify only; `--run-root` and `--data-store` not needed |
| `--dry-run` | every local check; combines with each mode; no AWS call |

- **Neptune:** load and verify need status `available`. The script never starts it: it prints the
  start command and exits 4. Starting takes about 10 minutes. `--upload-only` does not need Neptune.
- **Approval:** the existing `releases/approvals/dev-load-<run-id>.md` (section 11.4), committed and
  unmodified, against `target/package-data/<run-id>/data-index.json`. Budget check with
  `--cost-estimate-usd` (default 1.00).
- **Bounds:** load wait 12000 s (the loader's own store bounds add up to 10500 s), verify wait 900 s.
  Estimated DynamoDB load time 45 to 60 minutes ([WO 07
  report](agent-runs/phase-15/work-order-07-report.md)); estimated upload time 13 to 25 minutes
  ([WO 17 report](agent-runs/phase-15/work-order-17-report.md)); neither is measured. The comment in
  `scholarchain-store-load.conf` that names 7200 s is stale.
- **Success:** a load is COMPLETE only with one `LOAD_RESULT status=COMPLETE` line. A verification
  passes only with one `VERIFY_RESULT status=OK` line for the run, every check `ok=true`, and a
  check of every store.

| Record in `releases/load-runs/` (`scholarchain.load-run/1`, write-once) | Written for |
|---|---|
| `dev-<run-id>.json` | the COMPLETE load, expected and loaded counts per store; while it exists, another load is refused |
| `dev-<run-id>.upload-<utc>.json` | a verified upload |
| `dev-<run-id>.verify-<utc>.json` | a verification, passed or failed |
| `dev-<run-id>.attempt-<utc>.json` | a failure after AWS state could have changed: step, reason, exit code, task ARN, `task_may_still_be_running` (`true`, `false`, or `"unknown"`) |

| Exit | `load-stores.sh` |
|---|---|
| 0 | OK, or a dry run that passed every check |
| 1 | upload, task, or log-parse failure; a failed store or verification; the wait expired |
| 2 | usage |
| 3 | a tool or the data index is missing |
| 4 | refused: `CLAUDECODE`, environment, approval, inputs that differ from the index, budget, account, Region, credentials, Neptune not available, an object with other bytes, incomplete upload with `--load-only`, an existing COMPLETE record, a running loader task |

**Live test (human, read-only)**, DynamoDB and S3 Vectors only. Run only this suite: older live
suites write and delete probe items. Set the nine `SCHOLARCHAIN_*` variables listed in the [WO 07
report](agent-runs/phase-15/work-order-07-report.md) first.

```text
sbt "storage/AwsLiveTests/testOnly scholarchain.storage.LoadedRunAwsLiveSuite"
```

### 15.5 Experiment A: EMR Hadoop, local entity resolution, EMR Spark

Two transient clusters, 1 primary and 1 core node each. Rebuild the job jars first, at the clean
prep commit (`sbt packageJobs`): the jars that existed at [WO 04](agent-runs/phase-15/work-order-04-report.md)
predate it. The EMR runs are approved by `releases/approvals/dev-pipeline-<label>.md` (section 12.6;
the dry run prints the values to pin). `experiments/manifests/a-emr-baseline.json` is a record only;
`run-experiment.sh` does not run it. Use these four steps in order. Use the `--dry-run` form (the
default) before each `--execute`.

1. **Hadoop on EMR.** Inputs: the committed samples plus one pinned external file, the DBLP slice
   (44,564,216 bytes, sha256 `dd7bdeba...`, under `${SC_DATA_ROOT:-$HOME/scholarchain-data}`),
   from [`bounded-pipeline.slice.conf`](../scripts/config/bounded-pipeline.slice.conf).

   ```text
   scripts/run-bounded-pipeline.sh --env dev --cost-ledger docs/agent-runs/phase-15/cost-ledger.md --terraform-outputs target/deploy/dev-terraform-outputs.json --stage hadoop --inputs scripts/config/bounded-pipeline.slice.conf --label exp-a-hadoop-001 --execute --approval-ref releases/approvals/dev-pipeline-exp-a-hadoop-001.md 2>&1 | tee ~/scholarchain-runs/phase-15/<utc>-exp-a-hadoop.txt
   ```

2. **Download** (read-only on S3) `_run-manifest.json`, `j07-export/match-candidates/*`, and
   `j07-export/works/*` from `run_id=<RUN>/dataset_snapshot=<tag>/` under the pipeline work prefix to
   `~/scholarchain-runs/phase-15/exp-a/dataset_snapshot=<tag>/`, where `<tag>` is
   `crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13`.

3. **Entity resolution, local.** It runs on no cluster and makes no LLM call: it reuses the recorded
   adjudications (`REUSE_COUNTS` in the output). Spark refuses decisions made for another Hadoop run.
   `<root>` is the absolute repository path.

   ```text
   sbt -batch "entityResolution/runMain scholarchain.entityresolution.review.decisions.DecisionExportMain --run-root $HOME/scholarchain-runs/phase-15/exp-a/dataset_snapshot=crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13 --out-dir <root>/target/er-decisions/exp-a-er-v4-adjv2 --decided-at 2026-11-17T00:00:00Z --adjudication <root>/target/er-adjudication-v4-run2/adjudication-decisions.jsonl --adjudication-summary <root>/target/er-adjudication-v4-run2/adjudication-summary.json --adjudication-model claude-haiku-5-5 --adjudication-scope queue:review-queue-v4.tsv --adjudication-prompt-version er-adj-prompt-v2 --adjudication-reuse-policy er-v2"
   ```

4. **Spark on EMR** (`emr-spark-8.x` only), with the Hadoop run and these decisions:

   ```text
   scripts/run-bounded-pipeline.sh --env dev --cost-ledger docs/agent-runs/phase-15/cost-ledger.md --terraform-outputs target/deploy/dev-terraform-outputs.json --stage spark --hadoop-run-id <RUN> --hadoop-snapshot crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13 --decisions-dir target/er-decisions/exp-a-er-v4-adjv2 --label exp-a-spark-001 --execute --approval-ref releases/approvals/dev-pipeline-exp-a-spark-001.md 2>&1 | tee ~/scholarchain-runs/phase-15/<utc>-exp-a-spark.txt
   ```

**Run record `scholarchain.pipeline-run-record/3`**
(`releases/pipeline-runs/dev-<label>.json`; `scripts/lib/pipeline-record.sh`): written once on every
exit of an execute run after create-cluster was sent, also after a signal, and never overwritten.
`/3` adds `stage`, `status` (`proven` or `failed`), `failure` (null or
`{step, reason, exit_code}`), `inputs_sha256`, and `evidence` (counters and durations; null when not
available, never estimated). `run.cluster_may_be_running` is `true`, `false`, or `"unknown"`;
`record_incomplete: true` marks a minimal record. `ERROR RUN RECORD NOT WRITTEN` means that the
printed record must be saved by hand. `LEFTOVER emr-cluster` names a cluster to check. Exit codes are
those of section 12.6; `--stage` accepts `hadoop` and `spark`, others exit 4.

MapReduce on `emr-spark-8.0.0` is unproven. The one documented fallback, for the Hadoop stage only,
is `emr-7.x` with Hadoop, as a third run with its own approval record; both attempts are reported.
Cost: estimate 0.90 USD for both runs, script bound about 1.92 USD per run (3.84 for two). The bound
does not fit the remaining allowance with the other ledger rows, so check the actual cost before
step 4 ([cost ledger](agent-runs/phase-15/cost-ledger.md)).

### 15.6 Experiments D, E, F

**`run-experiment.sh` kind `http-load`** (D, D-100, F; runner v2). It runs
[`loadgen.py`](../load-tests/loadgen.py), polls ECS task counts every 15 s, waits 300 s, then
collects scaling activities, service events, and the manifest's metrics at 60 s. Commands are those
of step 10, for example:

```text
SC_AWS_PROFILE=scholarchain-process scripts/run-experiment.sh --env dev --manifest experiments/manifests/d-query-load.json --cost-ledger docs/agent-runs/phase-15/cost-ledger.md --terraform-outputs target/deploy/dev-terraform-outputs.json --execute 2>&1 | tee ~/scholarchain-runs/phase-15/<utc>-run-experiment-d-query-load.txt
```

- **Before approval** the human replaces `FILL-EVIDENCE-IDS` and `FILL-QUERY-ID` in the manifest with
  IDs from the post-deploy smoke answer, sets the approval, commits the manifest, then commits the
  record with that file's sha256 (step 10).
- **Key:** `SC_EXPERIMENT_API_KEY` in the shell; it is passed to the load generator in the
  environment only. The load generator gets no AWS credentials.
- **Credentials:** a run over 600 s needs profile mode (exit 4 otherwise).
- **Bounds:** at most 300,000 requests, 20 LLM calls, 8 ECS tasks, and 100 clients, and the
  manifest's lower limits; no request is retried. Planned LLM calls: D 6, D-100 0, E 0, F 2.
- **D-100** is run only if 50 clients finish without errors under the 3-task maximum.
- **F:** the runner only prints the exact `aws ecs stop-task` command; the human runs it in another
  terminal and presses Enter within 300 s (a terminal on standard input is required).
- **Status:** `completed` needs every expectation met; any non-200 answer or failed poll gives
  `partial` (exit 0 with a `WARN`); `failed` exits 1. An aborted run still writes
  `run-record.json` but has no AWS collection.
- **Raw files** in `experiments/<id>/raw/<run-id>/`: `manifest.json`, `requests.jsonl`, `phases.json`,
  `loadgen.log`, `ecs-services.jsonl`, `actions.jsonl` (with actions), `scaling-activities.json`,
  `ecs-service-events.json`, `metrics/*.json`, and `run-record.json` (with the sha256 of each).

**E** is refused by `run-experiment.sh` (kind `retrieval-modes`). The human runs the retrieval tool
on `image-standin`, from the repository root (no LLM or Voyage call):

```text
sbt -J-Xmx3g -batch "rag/runMain scholarchain.rag.runtime.benchmark.RetrievalModesMain --run-root target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --store target/rag-store-p14 --er-decisions target/er-decisions/slice-er-v3-adjv2 --audit target/e-retrieval-audit --manifest experiments/manifests/e-retrieval-modes.json --prompts-dir prompts --out experiments/e-retrieval-modes/raw/<run-id>/image-standin.txt"
```

### 15.7 Python self-tests and derivation (human only)

No agent may execute these files (script authority). Python 3.9 or newer, standard library only.

```text
python3 load-tests/loadgen.py --self-test
python3 experiments/scripts/derive.py --self-test
python3 -B experiments/scripts/derive.py --emr-hadoop "$HOME/scholarchain-exp-a/run_id=run-0a8c9d7d27edc29d44b2ac28e6a78691" --emr-spark target/pipeline-runs/dev-exp-a-spark-001
```

With the p16 directories present, the result of this derive command
([`summary.md`](../experiments/results/summary.md), line 450) is not IDENTICAL to the committed results: `runs.csv`, `missing.csv` and `tables.md` differ
by the p16 rows (Phase 17 replay A5b,
[`replay-a5b-derive.txt`](agent-runs/phase-17/replay-a5b-derive.txt)), and the Experiment A inputs
exist only on the project owner's machine, outside Git
([work order 12 report](agent-runs/phase-17/work-order-12-report.md), section 1).

The self-tests use synthetic data and no network, and **had not been executed** when this was
written ([WO 19 report](agent-runs/phase-15/work-order-19-report.md)). `derive.py` reads raw run
directories and every record in `releases/pipeline-runs/`, failed ones included, and writes only to
`experiments/results/`. It prints `MISSING` and lists `missing.csv` for absent data, and fills
nothing in. Results are in UTC.

### 15.8 Evidence collection changes

`scripts/collect-evidence.sh --phase 15` now:

- collects every file of an experiment run directory through the screen (`.jsonl`, `.log`, and
  `.tsv` are allowed there). A raw file over 5 MB (at most 256 MB) is stored as `<file>.gz`, with
  both sha256 values in `index.json`. An excluded raw file is listed in `excluded`. Whether `.gz`
  fits the "never binaries" rule of section 8 is an **open human decision**
  ([WO 18 report](agent-runs/phase-15/work-order-18-report.md));
- excludes token-like files: anything in `~/scholarchain-secrets/` (a runs directory there exits 4),
  any path with a segment holding `key`, `token`, `secret`, or `credential`, and any file of one
  line of 64 hex characters.

### 15.9 Deviations and limitations

- **B (EMR burst): conditional (P2).** Run only if everything else is done by Tuesday 2026-11-24
  08:00; otherwise not run, because the bounded corpus is too small to trigger managed scaling
  meaningfully within the budget. Elasticity evidence is then D only.
- **C (embedding backlog): cut** (P15-R1). No SQS consumer exists, embeddings are produced offline
  with a cache, and there is no runtime backlog. Queue depth, drain time, and dead-letter counts are
  not measured.
- **Neptune live test: in the VPC.** The Mac cannot reach Neptune, so `verify-stores` replaces the
  Neptune half of the live tests (N1).
- **Documents as query (N3).** Query vectors are stored document vectors, at no Voyage cost. The
  profile search is filtered to the subject, so it mostly returns that self-hit (score 1.0): it is
  not evidence of retrieval quality. `unitsBeyondSelf` is the meaningful number. Vectors-only matches
  0 graph values by construction, two of the ten questions (q01, q16) have no query vector, and a
  topic question abstains.
- **E on `image-standin`,** whichever backend is deployed. It does not measure Neptune or S3 Vectors.
- **er-v4 against er-v3 (N7).** Experiment A uses `er-v4`. The loaded and served run
  `run-038f46c4fec96549c8eff2ff2e90d2d7` used `er-v3`, which current code cannot reproduce. Hadoop is
  compared on record counts and counters; Spark differences are reported as a policy difference, not
  as evidence for or against determinism.
- **Scale:** a bounded slice (44,564,216 bytes of DBLP XML plus samples), not full DBLP; one
  environment; one client host.
- **Task counts:** Container Insights is off (N4). Counts come from the 15 s poll, scaling
  activities, and service events. The CPU SampleCount is not cited as a task count unless it matches
  the poll. Scale-in uses an AWS-managed alarm of about 15 minutes ([`plan.md`](agent-runs/phase-15/plan.md),
  F-e; not checked against AWS documentation by this page).
- **Ceilings:** 200 read request units per second per DynamoDB table, and 300 rps per reader route; a
  throttle is reported as a property of the configuration. With `aws`, each graph read costs at least
  4 registry reads (about 40 to 50 graph reads/s at that ceiling, an estimate), so D runs on
  `image-standin`.
- **Known gaps:** the loader role lacks one log permission (P15-1-8, carried; the first load is said
  to be unaffected); loader memory is unmeasured; a synchronous `/v1/query` answered 504 at 15 s in
  Phase 14, so D and F may end `partial`
  ([WO 10 report](agent-runs/phase-15/work-order-10-report.md)).
