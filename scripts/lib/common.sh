# shellcheck shell=bash
# shellcheck disable=SC2034 # the SC_* result globals are read by the scripts that source this file
# scripts/lib/common.sh: shared helpers of the ScholarChain operational scripts.
#
# Owner: infra-engineer. Sourced by every script under scripts/ (check.sh, package.sh, plan.sh,
# verify-release-tree.sh, collect-evidence.sh, smoke-test.sh, deploy.sh, rollback.sh,
# run-bounded-pipeline.sh, run-experiment.sh, archive-evidence.sh, cleanup.sh). It is never
# executed on its own, so it is not in the script-authority table of docs/agents.md. The
# CLAUDECODE refusal of the human-only scripts runs in each of them before this file is sourced.
#
# Portability: bash 3.2 (the macOS /bin/bash) or later. No associative arrays, no mapfile, no
# wait -n, no ${x,,}.
#
# Exit codes (the same in every script; P13-R10, work order 04):
#   0  OK, including a dry run that passed every check
#   1  failure during execution, including an unexpected error caught by the ERR trap
#      (sc_on_err always exits 1; P13-3-2)
#   2  usage error
#   3  missing prerequisite (tool absent, wrong JDK, Docker daemon not running)
#   4  refused by policy (CLAUDECODE, dirty tree, approval missing or mismatched, wrong account or
#      Region, budget, non-releasable package manifest, not-approved experiment manifest)
#
# Markers (greppable, always at the start of a line):
#   STEP <name> START            a step begins
#   STEP <name> OK               the step passed
#   STEP <name> FAIL <reason>    the step failed; the script exits non-zero
#   STEP <name> DRY-RUN <action> dry run: the exact command or action the real run would take
#   CMD <command>                a command that is about to run (shell-quoted; never a secret)
#   RETRY <n>/<max> <step> <reason>  an idempotent read or put is retried (always on stderr)
#   EVIDENCE <text>              failure evidence: the failing command, its exit code, its output
#   RESULT <text>                an outcome
#   WARN <text>                  a problem that does not stop the script
#   LEFTOVER <kind> <id> ...     a resource outside Terraform that is still there
#
# Timeouts (P13-R10). Every aws and terraform call goes through _sc_attempts (sc_capture, sc_try,
# sc_aws_stdout) or sc_timed (sc_run, sc_tf_apply), which apply sc_timeout with the bound from
# sc_timeout_for. Choice: a portable bash timeout (sc_timeout), because macOS has no timeout(1)
# by default; no coreutils prerequisite. On expiry the command gets SIGTERM, then SIGKILL after
# SC_TIMEOUT_GRACE seconds, and the call returns 124. Limit: only the direct child is signalled
# (aws and terraform are single processes; terraform stops its provider plugins itself).
# Exception (P13-1-B08-7): terraform apply and terraform destroy (the commands that write state)
# get SIGTERM only, never SIGKILL. Choice: SIGTERM-only rather than a long grace, because a SIGKILL
# at any grace can still cut Terraform off while it persists state, whereas on SIGTERM Terraform
# stops starting new operations, waits for the running ones, and writes the state before it exits.
# So after the apply timeout the script waits for Terraform to exit by itself (a WARN says so),
# then returns 124, and sc_tf_apply still backs up the state.
# Design after SIGTERM (P13-2-7): no automatic upper bound and no SIGKILL, ever, for apply and
# destroy. Decision: any automatic kill can cut Terraform off while it persists state, and the
# state is local (human ruling Q3), so a lost write cannot be recovered from a backend; the human
# stays in control instead. The WARN tells the human to wait and, only if they must stop, to copy
# infra/terraform/terraform.tfstate to a safe place first; it is repeated every
# SC_TF_STOP_NOTICE_SECONDS (300 s) while Terraform is still stopping, with the elapsed time.
# Signals: INT and TERM sent to the script during an apply are trapped, never forwarded; the
# script waits for Terraform, backs up the state, and exits 1 with a FAIL marker (sc_tf_apply).
# Watchdogs: each is registered in $SC_TMP/watchdog.* and stopped as soon as its command ends;
# the EXIT trap stops any left (sc_stop_watchdogs), and a watchdog checks its registry file and
# its target before every signal, so it can neither outlive the script nor signal a reused PID.
#
# Standard output (P13-1-B08-2): a helper whose standard output is data (sc_capture, sc_try,
# sc_aws_stdout, sc_tf_outputs, sc_plan_json, sc_plan_normalized, sc_out, sc_http_expect's body)
# writes every CMD, RETRY, WARN, and log line to stderr, so a caller that captures its stdout
# with $(...) or a pipe gets only the data. RETRY lines are on stderr everywhere.
#
# Retries (P13-R10). Only idempotent reads (aws describe-*, get-*, list-*, head-*, batch-get-*,
# sts get-caller-identity, s3 ls, and s3 cp or sync from S3 to a local path) are retried, and only
# on a timeout or a transient error (throttling, 5xx, connection errors): at most SC_RETRY_MAX
# attempts, backoff 2, 4, 8 s, each retry printed as RETRY. Idempotent puts retry only through
# their own helpers (sc_ecr_push_local; archive-evidence.sh's conditional put), which re-check the
# target before each retry. Nothing else is retried: no terraform command, no create-*, delete-*,
# terminate-*, start-execution, RunJobFlow (emr create-cluster), wait, or put.
#
# Dry runs (P13-R2). A script sets SC_DRY_RUN=true for --dry-run. sc_dry_run_guard stands in front
# of every network-capable helper (aws, terraform, curl, docker push and login): reached in a dry
# run, it prints STEP <step> FAIL and exits 1. Dry-run paths print STEP <name> DRY-RUN lines
# instead (sc_dry_cmd, sc_dry_note).
#
# Credentials (sc_guard_credentials, the one shared helper of every AWS script; human ruling C1):
# two modes, temporary credentials only in both, static long-term keys (AKIA...) refused in both.
#   env mode (SC_AWS_PROFILE unset or empty): temporary credentials exported into the environment
#     by the human (aws configure export-credentials --profile scholarchain --format env).
#     AWS_PROFILE and AWS_DEFAULT_PROFILE are unset for the run. These credentials last about
#     15 minutes, too short for an apply that creates Neptune (15-25 minutes).
#   profile mode (SC_AWS_PROFILE=<name>, name matching ^[A-Za-z0-9_.-]{1,64}$): AWS_PROFILE=<name>
#     is exported for every aws and terraform call, and AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY,
#     AWS_SESSION_TOKEN, AWS_CREDENTIAL_EXPIRATION, and AWS_DEFAULT_PROFILE are unset for the run
#     (environment credentials take precedence over AWS_PROFILE in the AWS CLI and the Terraform
#     AWS provider, so a stale export would defeat the mode). The profile is meant to use
#     credential_process, which the CLI and the provider re-invoke on expiry. Before any other AWS
#     call (real runs only) the helper runs aws configure export-credentials --profile <name>
#     --format env into a 0600 file under SC_TMP, checks that a session token is present and that
#     the access key ID does not start with AKIA, then deletes the file and unsets the variables.
#     That output is never echoed, logged, tee'd, or put in a STEP line, and xtrace is off while
#     it is handled. Under CLAUDECODE (an agent running plan.sh or smoke-test.sh) profile mode is
#     refused (exit 4), because the aws CLI would read the human's ~/.aws configuration; the only
#     exception is AWS_CONFIG_FILE and AWS_SHARED_CREDENTIALS_FILE both inside the run's own
#     SC_TMP (the in-process self-test, scripts/lib/test-credentials.sh).
# Each script prints one line "[<script>] credential mode: profile (<name>)" or
# "[<script>] credential mode: env" and sets SC_CREDENTIAL_MODE ("profile:<name>" or "env") for
# its records. The account check (sts get-caller-identity = --expect-account) and the Region rule
# (us-east-2 only) are the same in both modes. No credential or secret value is ever printed or
# logged, and no script reads ~/.aws itself (the aws CLI and Terraform read the profile).
# scripts/load-stores.sh uses the same helpers and writes credential_mode into its load record.

if [[ -n "${SC_COMMON_LOADED:-}" ]]; then
  return 0
fi
SC_COMMON_LOADED=1

# Mirrors the approved-environment block of docs/agents.md (owned by factory-engineer).
readonly -a SC_APPROVED_ENVS=(dev)
# The account's home Region (P12-R2); every other Region is refused.
readonly SC_REGION=us-east-2
readonly SC_TF_DIR=infra/terraform
# The dev environment uses LOCAL Terraform state for the course window (human ruling Q3). It is
# gitignored (*.tfstate*), no agent reads it, and the scripts only copy and hash it.
readonly SC_STATE_FILE=infra/terraform/terraform.tfstate
readonly SC_STATE_BACKUP_DIR_NAME=scholarchain-tfstate-backups
# Terraform resource types that hold data (flagged in plan summaries, refused in rollback plans).
# shellcheck disable=SC2034 # used by the scripts that source this file
readonly SC_STATEFUL_TYPES_RE='^aws_(s3_bucket|dynamodb_table|neptune_cluster|neptune_cluster_instance|neptune_cluster_snapshot|s3vectors_vector_bucket|s3vectors_index|secretsmanager_secret|secretsmanager_secret_version|ecr_repository)$'
readonly SC_SHA_RE='^[0-9a-f]{40}$'
readonly SC_HEX256_RE='^[0-9a-f]{64}$'
readonly SC_ACCOUNT_RE='^[0-9]{12}$'
readonly SC_DECIMAL_RE='^[0-9]+(\.[0-9]+)?$'
readonly SC_ISO8601_RE='^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}(:[0-9]{2}(\.[0-9]+)?)?(Z|[+-][0-9]{2}:[0-9]{2})$'
# The deployment-role trust entries (B08-1): an IAM role ARN; :root and * are refused separately.
readonly SC_ROLE_ARN_RE='^arn:aws:iam::[0-9]{12}:role/.+$'
# Phase evidence (B08-3, Q1): the only paths that may be modified or untracked in the tree, and
# (with exactly the plan's approval record) the only paths later commits may touch.
readonly SC_EVIDENCE_PREFIX=docs/agent-runs/
# Human-written approval records (P13-R3; ownership: human).
readonly SC_APPROVAL_DIR=releases/approvals
# Upper bound on the commits between the planned commit and HEAD that are inspected.
readonly SC_MAX_EVIDENCE_COMMITS=200
# Budget (Phase 11 gate, P12-R4, P13-R9): per-run hard cap and project cap in USD.
readonly SC_MAX_RUN_COST_USD=8
readonly SC_MAX_PROJECT_CAP_USD=24
readonly SC_LEDGER_LINE_RE='^CUMULATIVE_AWS_SPEND_USD=([0-9]+(\.[0-9]+)?)$'

# Timeouts in seconds (documented upper bounds; P13-R10).
readonly SC_AWS_TIMEOUT=120            # every aws call not listed below
readonly SC_AWS_S3_COPY_TIMEOUT=1800   # aws s3 cp and aws s3 sync
readonly SC_AWS_ECS_WAIT_TIMEOUT=1200  # aws ecs wait services-stable
readonly SC_AWS_EMR_WAIT_TIMEOUT=3600  # aws emr wait cluster-terminated
readonly SC_AWS_WAIT_TIMEOUT=1800      # any other aws ... wait
readonly SC_TF_TIMEOUT=600             # terraform init, show, output, version, fmt, validate
readonly SC_TF_PLAN_TIMEOUT=1800       # terraform plan (including plan -destroy)
readonly SC_TF_APPLY_TIMEOUT=3600      # terraform apply of a saved plan (deploy, rollback, cleanup)
readonly SC_DOCKER_PUSH_TIMEOUT=1800   # docker push
readonly SC_DOCKER_LOGIN_TIMEOUT=120   # aws ecr get-login-password | docker login
readonly SC_DOCKER_INFO_TIMEOUT=20     # docker info, tag, image inspect (local daemon)
readonly SC_LOCAL_TIMEOUT=3600         # local builds and tools run through sc_run (sbt, docker build, git)
readonly SC_TIMEOUT_GRACE=30           # seconds between SIGTERM and SIGKILL (not for terraform apply or destroy: SIGTERM only)
readonly SC_TF_STOP_NOTICE_SECONDS=300 # after the apply timeout's SIGTERM: a WARN this often while Terraform is still stopping
readonly SC_RETRY_MAX=4                # attempts of an idempotent read or put
# Errors that are worth retrying for an idempotent read (matched case-insensitively on stderr).
readonly SC_TRANSIENT_RE='throttl|rate exceeded|toomanyrequests|requestlimitexceeded|slowdown|serviceunavailable|service unavailable|internalerror|internal error|internalfailure|internal server error|requesttimeout|timed out|connection reset|connection was closed|could not connect|endpointconnectionerror|temporarily unavailable|bad gateway|gateway timeout|\(50[0234]\)'

# No Terraform update check (checkpoint.hashicorp.com): no network call beyond the provider
# registry and the AWS APIs.
export CHECKPOINT_DISABLE=1

SC_SCRIPT="${SC_SCRIPT:-scholarchain}"
SC_STEP=""
SC_TMP=""
SC_ROOT=""
SC_DRY_RUN="${SC_DRY_RUN:-false}"
SC_EVIDENCE_FILES=()

sc_log()  { printf '[%s] %s\n' "$SC_SCRIPT" "$*"; }
sc_warn() { printf 'WARN %s\n' "$*" >&2; }
sc_result() { printf 'RESULT %s\n' "$*"; }
sc_utc() { date -u +%Y-%m-%dT%H:%M:%SZ; }
sc_utc_compact() { date -u +%Y%m%dT%H%M%SZ; }

# The name of the open step, for RETRY and guard lines (run-bounded-pipeline.sh keeps its own
# CURRENT_STEP).
sc_current_step() { printf '%s' "${SC_STEP:-${CURRENT_STEP:-main}}"; }

# Start a step; an open step is closed with OK first.
sc_step() {
  if [[ -n "$SC_STEP" ]]; then
    printf 'STEP %s OK\n' "$SC_STEP"
  fi
  SC_STEP="$1"
  printf 'STEP %s START\n' "$SC_STEP"
}

# Close the open step with OK.
sc_step_done() {
  if [[ -n "$SC_STEP" ]]; then
    printf 'STEP %s OK\n' "$SC_STEP"
    SC_STEP=""
  fi
}

# The step and reason of the last sc_fail (or unexpected error) of this shell, for an sc_exit_hook
# that records a failed attempt (load-stores.sh).
SC_FAIL_REASON=""
SC_FAIL_STEP=""

# sc_fail <reason> [exit code]: print the FAIL marker of the open step and exit.
sc_fail() {
  local reason="$1" code="${2:-1}"
  SC_FAIL_REASON="$reason"
  SC_FAIL_STEP="$(sc_current_step)"
  printf 'STEP %s FAIL %s\n' "$(sc_current_step)" "$reason" >&2
  SC_STEP=""
  exit "$code"
}

# Dry-run output: the exact command (shell-quoted) or action the real run would take, under the
# open step.
sc_dry_cmd() {
  local s
  s="$(printf '%q ' "$@")"
  printf 'STEP %s DRY-RUN %s\n' "$(sc_current_step)" "${s% }"
}
sc_dry_note() { printf 'STEP %s DRY-RUN %s\n' "$(sc_current_step)" "$*"; }

# sc_dry_run_guard <what>: placed in front of every network-capable helper. A dry run that
# reaches one is a defect: it aborts with exit 1 before anything is sent.
sc_dry_run_guard() {
  if [[ "$SC_DRY_RUN" == true ]]; then
    printf 'STEP %s FAIL dry-run purity: the network-capable helper for "%s" was reached in a dry run; nothing was sent\n' \
      "$(sc_current_step)" "$*" >&2
    exit 1
  fi
}

# shellcheck disable=SC2329 # invoked by the ERR trap set in sc_init
# P13-3-2 (Phase 14): an unexpected error always ends the script with exit 1 (failure during
# execution), never with the failed command's own status (for example 128 from git), so every
# script stays inside the documented 0-4 set. The ERR trap runs only where set -e would stop the
# script anyway (not in if, while, &&, ||, or ! contexts), so exiting here changes only the code.
# In a command substitution or subshell it ends that subshell with 1; the caller's ERR trap then
# ends the script with 1 too.
sc_on_err() {
  local rc="$1" line="$2" cmd="$3"
  SC_FAIL_REASON="unexpected error at line $line (exit $rc)"
  SC_FAIL_STEP="$(sc_current_step)"
  printf 'EVIDENCE unexpected failure at %s line %s (exit %s): %s\n' "$SC_SCRIPT" "$line" "$rc" "$cmd" >&2
  printf 'STEP %s FAIL unexpected error (exit %s; the script exits 1)\n' "$(sc_current_step)" "$rc" >&2
  SC_STEP=""
  exit 1
}

# shellcheck disable=SC2329 # invoked by the EXIT trap set in sc_init
# The exit status is kept in SC_EXIT_CODE for an optional sc_exit_hook of the calling script.
SC_EXIT_CODE=0
sc_on_exit() {
  SC_EXIT_CODE="$?"
  if declare -F sc_exit_hook >/dev/null 2>&1; then
    sc_exit_hook || true
  fi
  # No timeout watchdog outlives the script (P13-2-7); removing SC_TMP below also removes their
  # registry files, which every watchdog checks before it signals anything.
  sc_stop_watchdogs
  if [[ -n "$SC_TMP" && -d "$SC_TMP" ]]; then
    rm -rf -- "$SC_TMP"
  fi
}

# sc_stop_watchdogs: stop every timeout watchdog that is still registered (a registry file
# $SC_TMP/watchdog.* holds its PID; sc_timeout removes the file as soon as its command ends).
# Called by sc_on_exit and by run-bounded-pipeline.sh's EXIT trap. Never fails.
sc_stop_watchdogs() {
  local f p
  if [[ -z "${SC_TMP:-}" || ! -d "$SC_TMP" ]]; then
    return 0
  fi
  for f in "$SC_TMP"/watchdog.*; do
    if [[ ! -f "$f" ]]; then continue; fi
    p="$(cat -- "$f" 2>/dev/null || true)"
    rm -f -- "$f" || true
    if [[ "$p" =~ ^[0-9]+$ ]]; then
      kill -TERM "$p" 2>/dev/null || true
    fi
  done
  return 0
}

# sc_init: temporary directory, traps, and the repository root as the working directory.
sc_init() {
  SC_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd -P)"
  cd "$SC_ROOT" || exit 1
  SC_TMP="$(mktemp -d "${TMPDIR:-/tmp}/scholarchain-${SC_SCRIPT}.XXXXXX")"
  chmod 700 "$SC_TMP"
  trap 'sc_on_err "$?" "$LINENO" "$BASH_COMMAND"' ERR
  trap sc_on_exit EXIT
}

sc_tmpfile() {
  if [[ -z "$SC_TMP" || ! -d "$SC_TMP" ]]; then
    printf 'STEP %s FAIL internal: SC_TMP is not set\n' "$(sc_current_step)" >&2
    exit 1
  fi
  mktemp "$SC_TMP/$1.XXXXXX"
}

# Print a command as one CMD line (arguments shell-quoted).
sc_cmd_line() {
  local s
  s="$(printf '%q ' "$@")"
  printf 'CMD %s\n' "${s% }"
}

# Print failure evidence for a command: the command, its exit code, and its captured output.
sc_evidence() {
  local rc="$1" file
  shift 2
  local s
  s="$(printf '%q ' "$@")"
  printf 'EVIDENCE command: %s\n' "${s% }" >&2
  printf 'EVIDENCE exit: %s\n' "$rc" >&2
  for file in ${SC_EVIDENCE_FILES[@]+"${SC_EVIDENCE_FILES[@]}"}; do
    if [[ -s "$file" ]]; then
      printf 'EVIDENCE output follows (%s):\n' "${file##*/}" >&2
      cat -- "$file" >&2
    fi
  done
}

# ---------------------------------------------------------------------------------------------
# Timeouts and retries
# ---------------------------------------------------------------------------------------------

# Command shapes. Every aws call in these scripts is "aws <service> <verb> [options...]", and every
# terraform call is "terraform -chdir=<dir> <subcommand> ...".

# _sc_tf_subcommand <var> <terraform args...>: the first argument after "terraform" that does not
# start with "-".
_sc_tf_subcommand() {
  local __var="$1" a
  shift 2
  for a in "$@"; do
    if [[ "$a" != -* ]]; then
      printf -v "$__var" '%s' "$a"
      return 0
    fi
  done
  printf -v "$__var" '%s' ""
}

# _sc_has_word <word> <args...>: true when one of the args equals <word>.
_sc_has_word() {
  local w="$1" a
  shift
  for a in "$@"; do
    if [[ "$a" == "$w" ]]; then return 0; fi
  done
  return 1
}

# sc_timeout_for <command...>: the documented upper bound, in seconds, for one command.
sc_timeout_for() {
  local sub=""
  case "$1" in
    aws)
      if [[ "${3:-}" == wait && "${2:-}" == ecs ]]; then printf '%s' "$SC_AWS_ECS_WAIT_TIMEOUT"
      elif [[ "${3:-}" == wait && "${2:-}" == emr ]]; then printf '%s' "$SC_AWS_EMR_WAIT_TIMEOUT"
      elif [[ "${3:-}" == wait ]]; then printf '%s' "$SC_AWS_WAIT_TIMEOUT"
      elif [[ "${2:-}" == s3 && ( "${3:-}" == cp || "${3:-}" == sync ) ]]; then printf '%s' "$SC_AWS_S3_COPY_TIMEOUT"
      else printf '%s' "$SC_AWS_TIMEOUT"
      fi ;;
    terraform)
      _sc_tf_subcommand sub "$@"
      case "$sub" in
        apply|destroy) printf '%s' "$SC_TF_APPLY_TIMEOUT" ;;
        plan)  printf '%s' "$SC_TF_PLAN_TIMEOUT" ;;
        *)     printf '%s' "$SC_TF_TIMEOUT" ;;
      esac ;;
    docker)
      if _sc_has_word push "$@"; then printf '%s' "$SC_DOCKER_PUSH_TIMEOUT"
      elif _sc_has_word login "$@"; then printf '%s' "$SC_DOCKER_LOGIN_TIMEOUT"
      elif _sc_has_word build "$@"; then printf '%s' "$SC_LOCAL_TIMEOUT"
      else printf '%s' "$SC_DOCKER_INFO_TIMEOUT"
      fi ;;
    *) printf '%s' "$SC_LOCAL_TIMEOUT" ;;
  esac
}

# sc_is_network_cmd <command...>: true for the commands a dry run must never run.
sc_is_network_cmd() {
  case "$1" in
    aws|terraform|curl) return 0 ;;
    docker) _sc_has_word push "$@" || _sc_has_word login "$@" || _sc_has_word pull "$@"; return ;;
  esac
  return 1
}

# sc_is_idempotent_read <command...>: true for the AWS calls that may be retried.
sc_is_idempotent_read() {
  local verb="${3:-}" a last="" s3=false
  [[ "$1" == aws ]] || return 1
  case "$verb" in
    describe-*|get-*|list-*|head-*|batch-get-*) return 0 ;;
  esac
  if [[ "${2:-}" == s3 && "$verb" == ls ]]; then return 0; fi
  if [[ "${2:-}" == s3 && ( "$verb" == cp || "$verb" == sync ) ]]; then
    # A download (an s3:// source, and a last argument that is a local path or "-") is a read;
    # an upload (last argument s3://...) is not.
    for a in "$@"; do
      if [[ "$a" == s3://* ]]; then s3=true; fi
      last="$a"
    done
    if [[ "$s3" == true && "$last" != s3://* ]]; then return 0; fi
  fi
  return 1
}

# sc_kill_grace_for <command...>: the seconds between SIGTERM and SIGKILL on expiry, or "none"
# (SIGTERM only) for terraform apply and terraform destroy (P13-1-B08-7; see the header).
sc_kill_grace_for() {
  local sub=""
  if [[ "$1" == terraform ]]; then
    _sc_tf_subcommand sub "$@"
    if [[ "$sub" == apply || "$sub" == destroy ]]; then
      printf 'none'
      return 0
    fi
  fi
  printf '%s' "$SC_TIMEOUT_GRACE"
}

# _sc_watchdog <pid> <seconds> <flag file> <grace seconds | none> <registry file>: SIGTERM the pid
# after <seconds>, then SIGKILL after the grace period (never with "none"). Stopped (SIGTERM, which
# also kills its sleep) when the command ends first or the script exits (sc_stop_watchdogs).
# PID-reuse guard (P13-2-7): before every signal it checks that its registry file still exists and
# the target is alive; sc_timeout removes the file as soon as it has reaped the target, and the
# script's exit removes SC_TMP, so a watchdog that somehow survives never signals a reused PID.
# With "none" (terraform apply or destroy) it never sends SIGKILL; it prints a WARN every
# SC_TF_STOP_NOTICE_SECONDS while Terraform is still stopping (no upper bound on that wait; see the
# header).
_sc_watchdog() {
  local target="$1" secs="$2" flag="$3" grace="$4" reg="$5" s since=0
  trap - ERR
  set +e
  sleep "$secs" &
  s=$!
  # shellcheck disable=SC2064 # expand $s now
  trap "kill $s 2>/dev/null; exit 0" TERM
  wait "$s"
  if [[ ! -e "$reg" ]] || ! kill -0 "$target" 2>/dev/null; then exit 0; fi
  : >"$flag"
  kill -TERM "$target" 2>/dev/null
  if [[ "$grace" == none ]]; then
    printf 'WARN timeout: process %s exceeded %s s and was sent SIGTERM only (no SIGKILL: terraform apply or destroy). WAIT: Terraform finishes its running operations and writes its state before it exits; the script then backs up the state. Do not press Ctrl-C again and do not kill Terraform. If you must stop it, first copy %s to a safe place.\n' \
      "$target" "$secs" "$SC_STATE_FILE" >&2
    while :; do
      sleep "$SC_TF_STOP_NOTICE_SECONDS" &
      s=$!
      # shellcheck disable=SC2064 # expand $s now
      trap "kill $s 2>/dev/null; exit 0" TERM
      wait "$s"
      if [[ ! -e "$reg" ]] || ! kill -0 "$target" 2>/dev/null; then exit 0; fi
      since=$((since + SC_TF_STOP_NOTICE_SECONDS))
      printf 'WARN timeout: Terraform (process %s) is still stopping %s s after SIGTERM; keep waiting. If you must stop it, first copy %s to a safe place.\n' \
        "$target" "$since" "$SC_STATE_FILE" >&2
    done
  fi
  sleep "$grace" &
  s=$!
  # shellcheck disable=SC2064 # expand $s now
  trap "kill $s 2>/dev/null; exit 0" TERM
  wait "$s"
  if [[ ! -e "$reg" ]] || ! kill -0 "$target" 2>/dev/null; then exit 0; fi
  kill -KILL "$target" 2>/dev/null
  exit 0
}

# sc_timeout <seconds> <command...>: run the command with an upper bound; 124 on expiry. The
# command runs in the background, so its standard input is /dev/null (no interactive prompt).
# The watchdog is registered in $SC_TMP/watchdog.* (its PID) and stopped as soon as the command
# ends; sc_stop_watchdogs stops any that is left at exit (P13-2-7).
sc_timeout() {
  local secs="$1" rc=0 pid wpid flag grace reg
  shift
  grace="$(sc_kill_grace_for "$@")"
  flag="$(sc_tmpfile timeout-flag)"
  rm -f -- "$flag"
  reg="$(sc_tmpfile watchdog)"
  "$@" &
  pid=$!
  _sc_watchdog "$pid" "$secs" "$flag" "$grace" "$reg" &
  wpid=$!
  printf '%s\n' "$wpid" >"$reg"
  wait "$pid" || rc=$?
  # The command has ended (and is reaped): unregister first, so the watchdog can no longer signal
  # its PID, then stop the watchdog and its sleep.
  rm -f -- "$reg"
  kill -TERM "$wpid" 2>/dev/null || true
  wait "$wpid" 2>/dev/null || true
  if [[ -e "$flag" ]]; then
    rm -f -- "$flag"
    printf 'WARN timeout: %s exceeded %s s and was stopped\n' "$1" "$secs" >&2
    return 124
  fi
  return "$rc"
}

# sc_is_transient <exit code> <stderr file>
sc_is_transient() {
  local rc="$1" e="$2" text
  if [[ "$rc" == 124 ]]; then return 0; fi
  text="$(tr '[:upper:]' '[:lower:]' <"$e" 2>/dev/null || true)"
  [[ "$text" =~ $SC_TRANSIENT_RE ]]
}

# _sc_first_line <file>: the first non-empty line, at most 160 characters (for RETRY reasons).
_sc_first_line() {
  local l
  l="$(awk 'NF { print; exit }' "$1" 2>/dev/null || true)"
  printf '%s' "${l:0:160}"
}

# _sc_attempts <stdout file> <stderr file> <command...>: run with the dry-run guard, the timeout,
# and (idempotent reads only, transient errors only) bounded retries. The files hold the last
# attempt. Returns the exit code.
_sc_attempts() {
  local o="$1" e="$2" rc=0 n=1 max=1 delay=2 secs
  shift 2
  if sc_is_network_cmd "$@"; then
    sc_dry_run_guard "$1 $2 ${3:-}"
  fi
  if sc_is_idempotent_read "$@"; then max="$SC_RETRY_MAX"; fi
  secs="$(sc_timeout_for "$@")"
  while :; do
    rc=0
    sc_timeout "$secs" "$@" >"$o" 2>"$e" || rc=$?
    if [[ "$rc" -eq 0 ]]; then return 0; fi
    if (( n >= max )) || ! sc_is_transient "$rc" "$e"; then return "$rc"; fi
    n=$((n + 1))
    # stderr: callers capture the stdout of this function's callers (P13-1-B08-2).
    printf 'RETRY %s/%s %s exit %s: %s\n' "$n" "$max" "$(sc_current_step)" "$rc" "$(_sc_first_line "$e")" >&2
    sleep "$delay"
    delay=$((delay * 2))
  done
}

# sc_timed <command...>: stream a command (no capture, no retry) with the guard and the timeout.
sc_timed() {
  if sc_is_network_cmd "$@"; then
    sc_dry_run_guard "$1 $2 ${3:-}"
  fi
  sc_timeout "$(sc_timeout_for "$@")" "$@"
}

# sc_run <command...>: print the command, stream its combined output (never hidden), and fail
# the step with evidence when it exits non-zero. Timed; never retried (used for mutations and
# long waits).
sc_run() {
  local out rc
  out="$(sc_tmpfile run)"
  if sc_is_network_cmd "$@"; then
    sc_dry_run_guard "$1 $2 ${3:-}"
  fi
  sc_cmd_line "$@"
  if sc_timed "$@" 2>&1 | tee "$out"; then rc=0; else rc=$?; fi
  if [[ "$rc" -ne 0 ]]; then
    SC_EVIDENCE_FILES=("$out")
    sc_evidence "$rc" -- "$@"
    sc_fail "command exited $rc: $1"
  fi
}

# sc_capture <var> <command...>: run a command and store its stdout in <var>. Its stderr is
# printed. On a non-zero exit the step fails with the command, exit code, stdout, and stderr.
sc_capture() {
  local __var="$1"
  shift
  local o e rc
  o="$(sc_tmpfile out)"
  e="$(sc_tmpfile err)"
  sc_cmd_line "$@" >&2
  if _sc_attempts "$o" "$e" "$@"; then rc=0; else rc=$?; fi
  if [[ "$rc" -ne 0 ]]; then
    SC_EVIDENCE_FILES=("$o" "$e")
    sc_evidence "$rc" -- "$@"
    sc_fail "command exited $rc: $1"
  fi
  if [[ -s "$e" ]]; then
    cat -- "$e" >&2
  fi
  printf -v "$__var" '%s' "$(<"$o")"
}

# sc_try <outvar> <errvar> <command...>: run a command, store stdout and stderr, return its exit
# status (for expected not-found errors). Call it in a condition.
sc_try() {
  local __o="$1" __e="$2"
  shift 2
  local o e rc
  o="$(sc_tmpfile out)"
  e="$(sc_tmpfile err)"
  sc_cmd_line "$@" >&2
  if _sc_attempts "$o" "$e" "$@"; then rc=0; else rc=$?; fi
  printf -v "$__o" '%s' "$(<"$o")"
  printf -v "$__e" '%s' "$(<"$e")"
  return "$rc"
}

# sc_aws_stdout <aws args...>: run "aws <args>" through _sc_attempts and copy its stdout and
# stderr to this process's stdout and stderr (for callers that use command substitution). Its
# stdout is exactly the last attempt's stdout: every RETRY and WARN line goes to stderr.
sc_aws_stdout() {
  local o e rc
  o="$(sc_tmpfile out)"
  e="$(sc_tmpfile err)"
  if _sc_attempts "$o" "$e" aws "$@"; then rc=0; else rc=$?; fi
  cat -- "$o"
  cat -- "$e" >&2
  return "$rc"
}

# sc_member <needle> <items...>: true when needle equals one of the items.
sc_member() {
  local needle="$1" x
  shift
  for x in "$@"; do
    if [[ "$x" == "$needle" ]]; then
      return 0
    fi
  done
  return 1
}

# sc_require_tools <tool...>: exit 3 (missing prerequisite) when a tool is absent.
sc_require_tools() {
  local t
  for t in "$@"; do
    if ! command -v "$t" >/dev/null 2>&1; then
      sc_fail "required tool not found: $t (missing prerequisite)" 3
    fi
  done
}

# sc_require_jdk17: JAVA_HOME must point at a JDK whose specification version is 17 (the EMR
# runtime; the sbt build refuses any other). Exit 3 otherwise. Prints the version.
sc_require_jdk17() {
  local props spec
  if [[ -z "${JAVA_HOME:-}" || ! -x "${JAVA_HOME}/bin/java" ]]; then
    sc_fail "JAVA_HOME is not set to a JDK (JDK 17 required)" 3
  fi
  props="$("${JAVA_HOME}/bin/java" -XshowSettings:properties -version 2>&1 || true)"
  spec="$(awk -F'= ' '/java.specification.version/ { print $2; exit }' <<<"$props")"
  if [[ "$spec" != 17 ]]; then
    sc_fail "JAVA_HOME java has specification version '${spec:-unknown}', JDK 17 required" 3
  fi
  sc_log "java: $(awk -F'= ' '/java.runtime.version/ { print $2; exit }' <<<"$props") (JAVA_HOME=$JAVA_HOME, spec 17)"
}

# sc_require_docker_daemon: exit 3 with the documented marker when the daemon does not answer.
sc_require_docker_daemon() {
  if ! sc_timeout "$SC_DOCKER_INFO_TIMEOUT" docker info >/dev/null 2>&1; then
    sc_fail "docker daemon not running" 3
  fi
}

# sc_check_env <name>: only the approved environments of docs/agents.md are accepted.
sc_check_env() {
  local e="$1" x
  if [[ -z "$e" ]]; then
    sc_fail "--env <name> is required (approved: ${SC_APPROVED_ENVS[*]})" 2
  fi
  for x in "${SC_APPROVED_ENVS[@]}"; do
    if [[ "$x" == "$e" ]]; then
      return 0
    fi
  done
  sc_fail "environment '$e' is not approved (approved: ${SC_APPROVED_ENVS[*]})" 4
}

# Refuse any Region other than us-east-2 and pin both Region variables for child processes.
sc_guard_region() {
  local v
  for v in AWS_REGION AWS_DEFAULT_REGION; do
    if [[ -n "${!v:-}" && "${!v}" != "$SC_REGION" ]]; then
      sc_fail "$v=${!v} is refused; only $SC_REGION is allowed (P12-R2)" 4
    fi
  done
  export AWS_REGION="$SC_REGION" AWS_DEFAULT_REGION="$SC_REGION"
  sc_log "region=$SC_REGION"
}

# The profile names SC_AWS_PROFILE accepts (human ruling C1).
readonly SC_AWS_PROFILE_RE='^[A-Za-z0-9_.-]{1,64}$'
# "profile:<name>" or "env", set by sc_guard_credentials; written into the deployment, rollback,
# and pipeline records as credential_mode.
SC_CREDENTIAL_MODE=""

# sc_guard_credentials [dry-run]: the one shared credential guard of every AWS script (header,
# "Credentials"). SC_AWS_PROFILE set and non-empty selects profile mode, otherwise env mode.
# Refusals: a malformed SC_AWS_PROFILE exits 2; every other refusal exits 4 (a static AKIA key,
# no session token, missing credentials, a failed export-credentials check). With "dry-run" (or
# SC_DRY_RUN=true) no AWS command runs: in env mode missing credentials are only a warning, and in
# profile mode the export-credentials check is skipped with a note. Prints no credential value.
sc_guard_credentials() {
  local mode="${1:-}"
  if [[ "$SC_DRY_RUN" == true ]]; then mode=dry-run; fi
  if [[ -n "${SC_AWS_PROFILE:-}" ]]; then
    _sc_guard_credentials_profile "$mode"
  else
    _sc_guard_credentials_env "$mode"
  fi
}

# _sc_guard_credentials_profile <mode>: profile mode (human ruling C1).
_sc_guard_credentials_profile() {
  local mode="$1" name="${SC_AWS_PROFILE:-}" v cleared=""
  if [[ ! "$name" =~ $SC_AWS_PROFILE_RE ]]; then
    # The value is not printed (only its length): it may be anything the human pasted.
    sc_fail "SC_AWS_PROFILE is not a valid profile name (${#name} characters; it must match $SC_AWS_PROFILE_RE)" 2
  fi
  # Under an agent (CLAUDECODE set; only plan.sh and smoke-test.sh run there) profile mode would
  # make the aws CLI read the human's ~/.aws configuration, which no agent may do. It is refused,
  # except when both AWS configuration files point into this run's own fresh SC_TMP, which only
  # an in-process self-test (scripts/lib/test-credentials.sh) can arrange.
  if [[ -n "${CLAUDECODE+x}" ]] && ! _sc_aws_files_in_tmp; then
    sc_fail "SC_AWS_PROFILE (profile mode) is human-only: under CLAUDECODE it would make the aws CLI read the human's AWS configuration; unset it, or let the human run this script" 4
  fi
  if [[ -n "${AWS_PROFILE:-}" && "$AWS_PROFILE" != "$name" ]]; then
    sc_warn "AWS_PROFILE named a different profile; it is replaced by SC_AWS_PROFILE ($name) for this run"
  fi
  # Environment credentials take precedence over AWS_PROFILE in the AWS CLI and the Terraform AWS
  # provider, so a stale export would defeat the profile; they are cleared for this run.
  for v in AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_CREDENTIAL_EXPIRATION AWS_DEFAULT_PROFILE; do
    if [[ -n "${!v+x}" ]]; then cleared="$cleared $v"; fi
    unset "$v"
  done
  export AWS_PROFILE="$name"
  SC_CREDENTIAL_MODE="profile:$name"
  sc_log "credential mode: profile ($name)"
  if [[ -n "$cleared" ]]; then
    sc_log "cleared from this run's environment (values not printed):$cleared"
  fi
  if [[ "$mode" == dry-run ]]; then
    sc_log "dry run: the temporary-credential check (aws configure export-credentials --profile $name --format env) is not run; the real run runs it before any other AWS call"
    return 0
  fi
  _sc_check_profile_credentials "$name"
  sc_log "credentials: temporary, from profile $name (re-read by the aws CLI and Terraform on expiry; values not printed)"
}

# _sc_aws_files_in_tmp: true when AWS_CONFIG_FILE and AWS_SHARED_CREDENTIALS_FILE are both set,
# have no ".." segment, and lie under this run's SC_TMP.
_sc_aws_files_in_tmp() {
  local v p
  if [[ -z "${SC_TMP:-}" || ! -d "$SC_TMP" ]]; then return 1; fi
  for v in AWS_CONFIG_FILE AWS_SHARED_CREDENTIALS_FILE; do
    p="${!v:-}"
    if [[ -z "$p" || "$p" == *"/../"* || "$p" == *"/.." || "$p" != "$SC_TMP/"* ]]; then return 1; fi
  done
  return 0
}

# _sc_check_profile_credentials <profile>: aws configure export-credentials --profile <profile>
# --format env into a 0600 file under SC_TMP (never to the terminal, a log, or a variable that is
# printed); refuse (exit 4) a failed export, a missing access key ID, secret key, or session
# token, and an AKIA key. xtrace is off while the output is handled. The file is deleted and every
# captured variable is unset right after the check, before any refusal.
_sc_check_profile_credentials() {
  local name="$1" f e rc=0 line key val kid="" has_secret=false has_token=false expiry="" xtrace=false prefix=""
  case "$-" in *x*) xtrace=true; set +x ;; esac
  sc_dry_run_guard "aws configure export-credentials"
  f="$(sc_tmpfile creds)"
  e="$(sc_tmpfile creds-err)"
  chmod 600 "$f" "$e"
  sc_cmd_line aws configure export-credentials --profile "$name" --format env >&2
  sc_timeout "$SC_AWS_TIMEOUT" aws configure export-credentials --profile "$name" --format env >"$f" 2>"$e" || rc=$?
  if [[ "$rc" -eq 0 ]]; then
    while IFS= read -r line || [[ -n "$line" ]]; do
      line="${line%$'\r'}"
      line="${line#export }"
      line="${line#set }"
      if [[ "$line" != *=* ]]; then continue; fi
      key="${line%%=*}"
      val="${line#*=}"
      val="${val#\"}"; val="${val%\"}"; val="${val#\'}"; val="${val%\'}"
      case "$key" in
        AWS_ACCESS_KEY_ID) kid="$val" ;;
        AWS_SECRET_ACCESS_KEY) if [[ -n "$val" ]]; then has_secret=true; fi ;;
        AWS_SESSION_TOKEN) if [[ -n "$val" ]]; then has_token=true; fi ;;
        AWS_CREDENTIAL_EXPIRATION) if [[ "$val" =~ $SC_ISO8601_RE ]]; then expiry="$val"; fi ;;
      esac
    done <"$f"
  fi
  line=""
  val=""
  rm -f -- "$f"
  # Only the key-type prefix is kept; the access key ID itself is dropped here.
  prefix="${kid:0:4}"
  kid=""
  unset line val kid
  if [[ "$rc" -ne 0 ]]; then
    # The error text is shown with every long token redacted, so no credential fragment can reach
    # the terminal even if the credential process printed one.
    printf 'EVIDENCE aws configure export-credentials --profile %s exited %s; stderr (long tokens redacted):\n' "$name" "$rc" >&2
    sed -E 's/[A-Za-z0-9/+=_-]{16,}/<redacted>/g' "$e" | head -n 20 >&2 || true
    rm -f -- "$e"
    if [[ "$xtrace" == true ]]; then set -x; fi
    sc_fail "the temporary credentials of profile $name could not be read (aws configure export-credentials exited $rc); check the profile outside the script" 4
  fi
  rm -f -- "$e"
  if [[ "$xtrace" == true ]]; then set -x; fi
  if [[ -z "$prefix" ]]; then
    sc_fail "profile $name gave no access key ID (aws configure export-credentials); temporary credentials are required" 4
  fi
  if [[ "$prefix" == AKIA ]]; then
    sc_fail "profile $name resolves to a static long-term access key (AKIA...); it is refused; use a profile with temporary credentials" 4
  fi
  if [[ "$has_secret" != true ]]; then
    sc_fail "profile $name gave no secret access key (aws configure export-credentials); temporary credentials are required" 4
  fi
  if [[ "$has_token" != true ]]; then
    sc_fail "profile $name gave no session token, so its credentials are not temporary; it is refused" 4
  fi
  if [[ "$prefix" != ASIA ]]; then
    sc_warn "the access key ID of profile $name does not have the temporary-credential prefix ASIA"
  fi
  if [[ -n "$expiry" ]]; then
    sc_log "the current temporary credentials of profile $name expire at $expiry (the profile's credential_process renews them)"
  fi
}

# _sc_guard_credentials_env <mode>: env mode, the behaviour before human ruling C1.
_sc_guard_credentials_env() {
  local mode="$1" v
  SC_CREDENTIAL_MODE="env"
  sc_log "credential mode: env"
  if [[ -n "${AWS_PROFILE:-}${AWS_DEFAULT_PROFILE:-}" ]]; then
    sc_warn "AWS_PROFILE or AWS_DEFAULT_PROFILE is set; it is unset for this run so only the exported credentials are used"
  fi
  unset AWS_PROFILE AWS_DEFAULT_PROFILE
  if [[ "${AWS_ACCESS_KEY_ID:-}" == AKIA* ]]; then
    sc_fail "a static long-term access key (AKIA...) is refused; use temporary credentials" 4
  fi
  for v in AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN; do
    if [[ -z "${!v:-}" ]]; then
      if [[ "$mode" == dry-run ]]; then
        sc_warn "$v is not set; the real run would refuse (export temporary credentials first)"
      else
        sc_fail "$v is not set; export temporary credentials first: eval \"\$(aws configure export-credentials --profile scholarchain --format env)\", or use profile mode (SC_AWS_PROFILE=<credential_process profile>)" 4
      fi
    fi
  done
  if [[ -n "${AWS_ACCESS_KEY_ID:-}" && "$AWS_ACCESS_KEY_ID" != ASIA* ]]; then
    sc_warn "the access key ID does not have the temporary-credential prefix ASIA"
  fi
  if [[ -n "${AWS_CREDENTIAL_EXPIRATION:-}" ]]; then
    sc_log "temporary credentials expire at $AWS_CREDENTIAL_EXPIRATION"
  fi
  sc_log "credentials: temporary, from the environment (values not printed)"
}

# sc_caller_account <var>: read-only STS call.
sc_caller_account() {
  local __var="$1" acct
  sc_capture acct aws sts get-caller-identity --region "$SC_REGION" --query Account --output text
  if [[ ! "$acct" =~ $SC_ACCOUNT_RE ]]; then
    sc_fail "unexpected caller account value: $acct"
  fi
  printf -v "$__var" '%s' "$acct"
}

# sc_expect_account <12 digits>: the caller account must equal the account the human supplied.
sc_expect_account() {
  local expected="$1" actual
  if [[ ! "$expected" =~ $SC_ACCOUNT_RE ]]; then
    sc_fail "the expected account must be 12 digits, was '$expected'" 2
  fi
  sc_caller_account actual
  if [[ "$actual" != "$expected" ]]; then
    sc_fail "caller account $actual does not match the expected account $expected" 4
  fi
  sc_log "account=$actual (matches the expected account)"
}

# sc_check_role_arn <arn> <account>: a role ARN of <account>; never the root, never a wildcard.
sc_check_role_arn() {
  local arn="$1" account="$2"
  if [[ ! "$arn" =~ $SC_ROLE_ARN_RE || "$arn" == *":root"* || "$arn" == *"*"* ]]; then
    sc_fail "'$arn' is not an IAM role ARN of the form arn:aws:iam::<12 digits>:role/<path and name> (no :root, no *)" 2
  fi
  if [[ "$arn" != "arn:aws:iam::${account}:role/"* ]]; then
    sc_fail "role ARN $arn is not in the caller account $account" 4
  fi
}

# sc_caller_role_arn <var> <account>: the IAM role ARN (with its path) of the caller's assumed-role
# session, read-only (B08-1): the role name from sts get-caller-identity
# (arn:aws:sts::<account>:assumed-role/<name>/<session>), then iam get-role for the ARN with path.
sc_caller_role_arn() {
  local __var="$1" account="$2" caller rest name arn
  sc_capture caller aws sts get-caller-identity --region "$SC_REGION" --query Arn --output text
  if [[ "$caller" != "arn:aws:sts::${account}:assumed-role/"* ]]; then
    sc_fail "the caller $caller is not an assumed-role session; pass --deployment-trust-role-arn <role arn>"
  fi
  rest="${caller#"arn:aws:sts::${account}:assumed-role/"}"
  name="${rest%%/*}"
  if [[ -z "$name" || "$name" == "$rest" ]]; then
    sc_fail "could not read the role name from the caller ARN $caller"
  fi
  sc_capture arn aws iam get-role --role-name "$name" --query Role.Arn --output text
  sc_check_role_arn "$arn" "$account"
  printf -v "$__var" '%s' "$arn"
}

# ---------------------------------------------------------------------------------------------
# Git (read-only)
# ---------------------------------------------------------------------------------------------

sc_git_sha() {
  local __var="$1" sha
  sha="$(git -C "$SC_ROOT" rev-parse HEAD)"
  if [[ ! "$sha" =~ $SC_SHA_RE ]]; then
    sc_fail "git rev-parse HEAD did not return a 40-character SHA: $sha"
  fi
  printf -v "$__var" '%s' "$sha"
}

# sc_git_dirty <var>: "true" when the tree has changes or untracked files.
sc_git_dirty() {
  local __var="$1" s
  s="$(git -C "$SC_ROOT" status --porcelain --untracked-files=all)"
  if [[ -n "$s" ]]; then
    printf -v "$__var" '%s' true
  else
    printf -v "$__var" '%s' false
  fi
}

# Refuse a dirty tree or untracked files (exit 4).
sc_require_clean_tree() {
  local s
  s="$(git -C "$SC_ROOT" status --porcelain --untracked-files=all)"
  if [[ -n "$s" ]]; then
    printf 'EVIDENCE git status --porcelain:\n%s\n' "$s" >&2
    sc_fail "the Git tree is dirty or has untracked files; commit or remove them first" 4
  fi
  sc_log "git tree clean"
}

# sc_tree_changes_outside_evidence <var>: one path per line of every tracked change against HEAD
# (staged or not, renames split into delete and add) and every untracked, not ignored file whose
# path is not under docs/agent-runs/. Empty when only phase evidence differs.
sc_tree_changes_outside_evidence() {
  local __var="$1" d u f out=""
  d="$(sc_tmpfile git-diff)"
  u="$(sc_tmpfile git-untracked)"
  if ! git -C "$SC_ROOT" diff --name-only --no-renames -z HEAD -- >"$d"; then
    sc_fail "git diff --name-only HEAD failed"
  fi
  if ! git -C "$SC_ROOT" ls-files --others --exclude-standard -z >"$u"; then
    sc_fail "git ls-files --others failed"
  fi
  while IFS= read -r -d '' f; do
    if [[ -n "$f" && "$f" != "$SC_EVIDENCE_PREFIX"* ]]; then out+="modified: $f"$'\n'; fi
  done <"$d"
  while IFS= read -r -d '' f; do
    if [[ -n "$f" && "$f" != "$SC_EVIDENCE_PREFIX"* ]]; then out+="untracked: $f"$'\n'; fi
  done <"$u"
  printf -v "$__var" '%s' "$out"
}

# sc_git_clean_outside_evidence <var>: "true" when sc_tree_changes_outside_evidence is empty.
sc_git_clean_outside_evidence() {
  local __var="$1" changes
  sc_tree_changes_outside_evidence changes
  if [[ -z "$changes" ]]; then
    printf -v "$__var" '%s' true
  else
    printf -v "$__var" '%s' false
  fi
}

# sc_require_tree_clean_outside_evidence: refuse (exit 4) any modified or untracked file outside
# docs/agent-runs/ (the "dirty tree" refusal of deploy.sh and rollback.sh).
sc_require_tree_clean_outside_evidence() {
  local bad
  sc_tree_changes_outside_evidence bad
  if [[ -n "$bad" ]]; then
    printf 'EVIDENCE changes outside %s in the tree:\n%s' "$SC_EVIDENCE_PREFIX" "$bad" >&2
    sc_fail "the Git tree is dirty: modified or untracked files outside $SC_EVIDENCE_PREFIX; commit or remove them first" 4
  fi
  sc_log "tree: no change outside $SC_EVIDENCE_PREFIX"
}

# sc_git_committed_unmodified <path>: true when <path> is a regular file committed at HEAD and the
# index and working tree match HEAD for it.
sc_git_committed_unmodified() {
  local p="$1" mode
  mode="$(git -C "$SC_ROOT" ls-tree HEAD -- "$p" | awk '{ print $1 }')"
  if [[ "$mode" != 100644 && "$mode" != 100755 ]]; then return 1; fi
  if ! git -C "$SC_ROOT" diff --quiet HEAD -- "$p"; then return 1; fi
  [[ -f "$SC_ROOT/$p" && ! -L "$SC_ROOT/$p" ]]
}

# _sc_record_value <var> <content> <key>: the value of the single line "<key>: <value>" (trailing
# spaces and CR removed). Returns 1 unless exactly one such line exists.
# Phase 14 work order 16: the locals carry the __sc_rv_ prefix, which no caller uses as <var>.
# Every caller passes the name v; with a local named v here, "printf -v v" (dynamic scoping)
# assigned this function's own v, never the caller's, so the caller's v stayed empty, or unset
# under bash 3.2 when its "local v" shadows an outer v, and set -u stopped the script
# ("v: unbound variable" in sc_check_load_approval at Stage B).
_sc_record_value() {
  local __sc_rv_var="$1" __sc_rv_content="$2" __sc_rv_key="$3" __sc_rv_n __sc_rv_val
  __sc_rv_n="$(awk -v k="$__sc_rv_key" 'index($0, k ": ") == 1 { c++ } END { print c + 0 }' <<<"$__sc_rv_content")"
  if [[ "$__sc_rv_n" != 1 ]]; then
    printf -v "$__sc_rv_var" '%s' ""
    return 1
  fi
  __sc_rv_val="$(awk -v k="$__sc_rv_key" 'index($0, k ": ") == 1 { sub(/\r$/, ""); print substr($0, length(k) + 3); exit }' <<<"$__sc_rv_content")"
  __sc_rv_val="${__sc_rv_val%"${__sc_rv_val##*[![:space:]]}"}"
  printf -v "$__sc_rv_var" '%s' "$__sc_rv_val"
}

# sc_verify_release_tree <env> <source sha> <plan sha256>: the release-tree rule (B08-3 as amended
# by human ruling Q1, P13-R3) and the approval-record check, shared by deploy.sh, rollback.sh,
# and verify-release-tree.sh (B16-1: the agent-side check is this function, by construction).
# Read-only git only; it does not read the plan file and makes no AWS call.
#   - <source sha> is a commit of this repository; the tree has no modified or untracked file
#     outside docs/agent-runs/ (this also refuses a modified or untracked approval record);
#   - the approval record releases/approvals/<env>-<plan sha12>.md is a regular file committed at
#     HEAD and unmodified;
#   - HEAD is <source sha>, or a descendant in which every later commit (merges against each
#     parent) and the net diff touch only docs/agent-runs/ and exactly that approval record;
#   - the record holds exactly one line each of: plan_sha256: <64-hex> (= <plan sha256>),
#     env: <env>, account: <12 digits>, region: us-east-2, source_git_sha: <40-hex> (= <source
#     sha>), approved_by: <non-empty>, approved_utc: <ISO-8601>.
# Sets SC_APPROVAL_RECORD, SC_APPROVAL_ACCOUNT, SC_APPROVAL_BY, SC_APPROVAL_UTC. A violation exits
# 4 (2 for malformed arguments; 1 when a git command itself fails, for example git rev-list, git
# diff-tree, or git diff).
SC_APPROVAL_RECORD=""
SC_APPROVAL_ACCOUNT=""
SC_APPROVAL_BY=""
SC_APPROVAL_UTC=""
sc_verify_release_tree() {
  local env="$1" src="$2" psha="$3" rec head list commits c f bad="" n=0 content v anc anc_err rc
  if [[ ! "$src" =~ $SC_SHA_RE ]]; then
    sc_fail "the source commit '$src' is not a 40-character lower-case Git SHA" 2
  fi
  if [[ ! "$psha" =~ $SC_HEX256_RE ]]; then
    sc_fail "the plan sha256 '$psha' is not 64 lower-case hex characters" 2
  fi
  rec="$SC_APPROVAL_DIR/${env}-${psha:0:12}.md"
  SC_APPROVAL_RECORD="$rec"
  sc_log "approval record: $rec"
  if ! git -C "$SC_ROOT" cat-file -e "${src}^{commit}" 2>/dev/null; then
    sc_fail "the planned commit $src is not in this repository" 4
  fi
  sc_require_tree_clean_outside_evidence
  if ! sc_git_committed_unmodified "$rec"; then
    sc_fail "approval record $rec is missing, untracked, not committed at HEAD, or modified (the human writes and commits it; agents never do)" 4
  fi
  sc_git_sha head
  if [[ "$head" != "$src" ]]; then
    # P13-2-2 and the reviewer risk at this line: git rev-list runs as a plain command into a
    # temporary file (never inside a command substitution, whose ERR trap would print a false
    # FAIL), and a non-zero exit fails the step with its stderr instead of being read as "no
    # commit in head..src" (which would hide the failure).
    anc="$(sc_tmpfile git-ancestry)"
    anc_err="$(sc_tmpfile git-ancestry-err)"
    rc=0
    git -C "$SC_ROOT" rev-list -n 1 "${head}..${src}" >"$anc" 2>"$anc_err" || rc=$?
    if [[ "$rc" -ne 0 ]]; then
      printf 'EVIDENCE git rev-list -n 1 %s..%s exited %s:\n' "$head" "$src" "$rc" >&2
      cat -- "$anc_err" >&2
      sc_fail "git rev-list failed while checking that HEAD descends from the planned commit $src (exit $rc)" 1
    fi
    if [[ -s "$anc" ]]; then
      sc_fail "HEAD $head is not the planned commit $src or a descendant of it" 4
    fi
    list="$(sc_tmpfile git-paths)"
    rc=0
    git -C "$SC_ROOT" rev-list "${src}..${head}" >"$anc" 2>"$anc_err" || rc=$?
    if [[ "$rc" -ne 0 ]]; then
      printf 'EVIDENCE git rev-list %s..%s exited %s:\n' "$src" "$head" "$rc" >&2
      cat -- "$anc_err" >&2
      sc_fail "git rev-list failed while listing the commits after the planned commit $src (exit $rc)" 1
    fi
    commits="$(<"$anc")"
    while IFS= read -r c; do
      if [[ -z "$c" ]]; then continue; fi
      n=$((n + 1))
      if (( n > SC_MAX_EVIDENCE_COMMITS )); then
        sc_fail "more than $SC_MAX_EVIDENCE_COMMITS commits between $src and HEAD; plan again at HEAD" 4
      fi
      if ! git -C "$SC_ROOT" diff-tree --no-commit-id --name-only --no-renames -r -m -z "$c" >"$list"; then
        sc_fail "git diff-tree failed for commit $c"
      fi
      while IFS= read -r -d '' f; do
        if [[ -n "$f" && "$f" != "$SC_EVIDENCE_PREFIX"* && "$f" != "$rec" ]]; then bad+="commit $c: $f"$'\n'; fi
      done <"$list"
    done <<<"$commits"
    if ! git -C "$SC_ROOT" diff --name-only --no-renames -z "$src" "$head" -- >"$list"; then
      sc_fail "git diff --name-only $src $head failed"
    fi
    while IFS= read -r -d '' f; do
      if [[ -n "$f" && "$f" != "$SC_EVIDENCE_PREFIX"* && "$f" != "$rec" ]]; then bad+="diff $src..HEAD: $f"$'\n'; fi
    done <"$list"
    if [[ -n "$bad" ]]; then
      printf 'EVIDENCE paths outside %s and %s changed after the planned commit:\n%s' "$SC_EVIDENCE_PREFIX" "$rec" "$bad" >&2
      sc_fail "HEAD $head differs from the planned commit $src outside $SC_EVIDENCE_PREFIX and $rec; plan again at HEAD" 4
    fi
    sc_log "HEAD $head descends from the planned commit $src through $n commit(s) that touch only $SC_EVIDENCE_PREFIX and $rec"
  else
    sc_log "HEAD is the planned commit $src"
  fi
  content="$(git -C "$SC_ROOT" show "HEAD:$rec")"
  _sc_record_value v "$content" plan_sha256 || sc_fail "approval record $rec needs exactly one line 'plan_sha256: <64-hex>'" 4
  if [[ "$v" != "$psha" ]]; then sc_fail "approval record plan_sha256 '$v' does not match the plan sha256 $psha" 4; fi
  _sc_record_value v "$content" env || sc_fail "approval record $rec needs exactly one line 'env: <env>'" 4
  if [[ "$v" != "$env" ]]; then sc_fail "approval record env '$v' does not match $env" 4; fi
  _sc_record_value v "$content" account || sc_fail "approval record $rec needs exactly one line 'account: <12-digit>'" 4
  if [[ ! "$v" =~ $SC_ACCOUNT_RE ]]; then sc_fail "approval record account '$v' is not 12 digits" 4; fi
  SC_APPROVAL_ACCOUNT="$v"
  _sc_record_value v "$content" region || sc_fail "approval record $rec needs exactly one line 'region: $SC_REGION'" 4
  if [[ "$v" != "$SC_REGION" ]]; then sc_fail "approval record region '$v' is not $SC_REGION" 4; fi
  _sc_record_value v "$content" source_git_sha || sc_fail "approval record $rec needs exactly one line 'source_git_sha: <40-hex>'" 4
  if [[ "$v" != "$src" ]]; then sc_fail "approval record source_git_sha '$v' does not match the planned commit $src" 4; fi
  _sc_record_value v "$content" approved_by || sc_fail "approval record $rec needs exactly one line 'approved_by: <name>'" 4
  if [[ -z "$v" ]]; then sc_fail "approval record approved_by is empty" 4; fi
  SC_APPROVAL_BY="$v"
  _sc_record_value v "$content" approved_utc || sc_fail "approval record $rec needs exactly one line 'approved_utc: <ISO-8601>'" 4
  if [[ ! "$v" =~ $SC_ISO8601_RE ]]; then sc_fail "approval record approved_utc '$v' is not an ISO-8601 timestamp" 4; fi
  SC_APPROVAL_UTC="$v"
  sc_log "approval record $rec: plan_sha256=$psha env=$env account=$SC_APPROVAL_ACCOUNT region=$SC_REGION source_git_sha=$src approved_by=$SC_APPROVAL_BY approved_utc=$SC_APPROVAL_UTC"
}

# sc_record_source_sha <var> <env> <plan sha256>: the source_git_sha line of the committed
# approval record (dry runs, which do not read the plan, use it as the planned commit). Empty
# when the record or the line is missing; sc_verify_release_tree then refuses.
sc_record_source_sha() {
  local __var="$1" env="$2" psha="$3" rec content v="" f
  rec="$SC_APPROVAL_DIR/${env}-${psha:0:12}.md"
  # P13-2-2: a missing record is an expected outcome (git show exits 128), so git show is a plain
  # command in the condition writing a temporary file, not a command substitution (whose ERR trap
  # would print a false STEP ... FAIL).
  f="$(sc_tmpfile approval-record)"
  if git -C "$SC_ROOT" show "HEAD:$rec" >"$f" 2>/dev/null; then
    content="$(<"$f")"
    _sc_record_value v "$content" source_git_sha || v=""
  fi
  printf -v "$__var" '%s' "$v"
}

# ---------------------------------------------------------------------------------------------
# Baked data and its load approval record (Phase 14, E1 ruling 1a and 1b; prep-interfaces.md
# sections 3, 6, and 7)
# ---------------------------------------------------------------------------------------------

# The run ID form of the approved v3.1 run (RunId.derive: run-<32 lower-case hex>).
readonly SC_RUN_ID_RE='^run-[0-9a-f]{32}$'
# The image labels that carry the baked data identity (set by package.sh, checked by deploy.sh).
readonly SC_LABEL_DATA_RUN_ID=org.scholarchain.data-run-id
readonly SC_LABEL_DATA_LMS=org.scholarchain.data-load-manifest-sha256
readonly SC_LABEL_DATA_INDEX=org.scholarchain.data-index-sha256

# sc_load_approval_path <env> <run id>: releases/approvals/<env>-load-<run id>.md (human-owned).
sc_load_approval_path() { printf '%s/%s-load-%s.md' "$SC_APPROVAL_DIR" "$1" "$2"; }

# sc_check_load_approval <env> <run id> <load manifest sha256> <data index sha256>: the load
# approval record (D10; prep-interfaces.md section 7) is a regular file committed at HEAD and
# unmodified (index and working tree equal HEAD), and holds exactly one line each of
#   run_id: <run id>   load_manifest_sha256: <64-hex>   data_index_sha256: <64-hex>
#   env: <env>         approved_by: <non-empty>         approved_utc: <ISO-8601>
# with the first four equal to the arguments. Parsed like the plan approval records
# (_sc_record_value). Read-only git only. Returns 0, or 1 with SC_LOAD_APPROVAL_ERR set (package.sh
# then reports a non-releasable package; deploy.sh refuses with exit 4). Sets
# SC_LOAD_APPROVAL_RECORD always, and SC_LOAD_APPROVAL_BY and SC_LOAD_APPROVAL_UTC on success.
SC_LOAD_APPROVAL_RECORD=""
SC_LOAD_APPROVAL_ERR=""
SC_LOAD_APPROVAL_BY=""
SC_LOAD_APPROVAL_UTC=""
sc_check_load_approval() {
  local env="$1" run="$2" lms="$3" dis="$4" rec f content v
  SC_LOAD_APPROVAL_ERR=""
  SC_LOAD_APPROVAL_BY=""
  SC_LOAD_APPROVAL_UTC=""
  rec="$(sc_load_approval_path "$env" "$run")"
  SC_LOAD_APPROVAL_RECORD="$rec"
  if [[ ! "$run" =~ $SC_RUN_ID_RE ]]; then
    SC_LOAD_APPROVAL_ERR="the data run ID '$run' is not run-<32 lower-case hex>"
    return 1
  fi
  if [[ ! "$lms" =~ $SC_HEX256_RE || ! "$dis" =~ $SC_HEX256_RE ]]; then
    SC_LOAD_APPROVAL_ERR="the load manifest sha256 and the data index sha256 must be 64 lower-case hex characters"
    return 1
  fi
  if ! sc_git_committed_unmodified "$rec"; then
    SC_LOAD_APPROVAL_ERR="load approval record $rec is missing, untracked, not committed at HEAD, or modified (the human writes and commits it before scripts/package.sh and scripts/plan.sh; agents never write it)"
    return 1
  fi
  # A plain command into a temporary file, not a command substitution (P13-2-2).
  f="$(sc_tmpfile load-approval-record)"
  if ! git -C "$SC_ROOT" show "HEAD:$rec" >"$f" 2>/dev/null; then
    SC_LOAD_APPROVAL_ERR="git show HEAD:$rec failed"
    return 1
  fi
  content="$(<"$f")"
  if ! _sc_record_value v "$content" run_id || [[ "$v" != "$run" ]]; then
    SC_LOAD_APPROVAL_ERR="load approval record $rec needs exactly one line 'run_id: $run' (found '${v:-none}')"
    return 1
  fi
  if ! _sc_record_value v "$content" load_manifest_sha256 || [[ "$v" != "$lms" ]]; then
    SC_LOAD_APPROVAL_ERR="load approval record $rec needs exactly one line 'load_manifest_sha256: $lms' (found '${v:-none}')"
    return 1
  fi
  if ! _sc_record_value v "$content" data_index_sha256 || [[ "$v" != "$dis" ]]; then
    SC_LOAD_APPROVAL_ERR="load approval record $rec needs exactly one line 'data_index_sha256: $dis' (found '${v:-none}')"
    return 1
  fi
  if ! _sc_record_value v "$content" env || [[ "$v" != "$env" ]]; then
    SC_LOAD_APPROVAL_ERR="load approval record $rec needs exactly one line 'env: $env' (found '${v:-none}')"
    return 1
  fi
  if ! _sc_record_value v "$content" approved_by || [[ -z "$v" ]]; then
    SC_LOAD_APPROVAL_ERR="load approval record $rec needs exactly one non-empty line 'approved_by: <name>'"
    return 1
  fi
  SC_LOAD_APPROVAL_BY="$v"
  if ! _sc_record_value v "$content" approved_utc || [[ ! "$v" =~ $SC_ISO8601_RE ]]; then
    SC_LOAD_APPROVAL_ERR="load approval record $rec needs exactly one line 'approved_utc: <ISO-8601>'"
    SC_LOAD_APPROVAL_BY=""
    return 1
  fi
  SC_LOAD_APPROVAL_UTC="$v"
  return 0
}

# ---------------------------------------------------------------------------------------------
# Store loading (scripts/load-stores.sh; Phase 15 prep-interfaces.md section 5). Local only: none
# of these helpers calls AWS. They live here so scripts/lib/test-load-stores.sh can test them.
# ---------------------------------------------------------------------------------------------

# The stores of the loader, in the order of the container command.
readonly SC_LOAD_STORES='neptune dynamodb s3-vectors'

# Python program of sc_stage_load_inputs (python3 -I -c, standard library only). Arguments: data
# index file, run id, run root, store root, semantic-context prefix, staging directory.
# No single quote may appear in it.
# shellcheck disable=SC2016 # a Python program, not a shell expansion
readonly SC_PY_STAGE_LOAD='
import base64, hashlib, json, os, re, stat, sys

index_file, run_id, run_root, store_root, semantic, out = sys.argv[1:7]
MAX_FILE = 8 * 1024 * 1024
MAX_TOTAL = 512 * 1024 * 1024
MAX_FILES = 20000
PATH_RE = re.compile(r"^[A-Za-z0-9._=+@%,-]+(/[A-Za-z0-9._=+@%,-]+)*$")


def refuse(msg):
    sys.stderr.write("EVIDENCE load inputs: " + msg + "\n")
    sys.exit(4)


def read_regular(path):
    try:
        st = os.lstat(path)
    except OSError:
        refuse("missing file " + path)
    if not stat.S_ISREG(st.st_mode):
        refuse("not a regular file: " + path)
    with open(path, "rb") as f:
        return f.read()


def walk(root):
    found = []
    for d, dirs, files in os.walk(root):
        for n in dirs + files:
            p = os.path.join(d, n)
            if os.path.islink(p):
                refuse("symbolic link: " + p)
        found.extend(os.path.join(d, n) for n in files)
    return found


index = json.loads(read_regular(index_file).decode("utf-8"))
if index.get("schemaVersion") != "scholarchain-data-index-v1" or index.get("runId") != run_id:
    refuse("the data index is not scholarchain-data-index-v1 for run " + run_id)
entries = {}
for e in index["files"]:
    p = e["path"]
    if not PATH_RE.match(p) or any(s in (".", "..") for s in p.split("/")):
        refuse("unexpected path in the data index: " + repr(p))
    entries[p] = e
manifest_re = re.compile(r"^run/export/manifests/[^/.][^/]*\.json$")
lms_text = "".join(
    entries[p]["sha256"] + "  " + p + "\n" for p in sorted(entries) if manifest_re.match(p)
)
if hashlib.sha256(lms_text.encode("utf-8")).hexdigest() != index.get("loadManifestSha256"):
    refuse("loadManifestSha256 of the data index does not match its manifest entries")


def wanted(p):
    return bool(manifest_re.match(p)) or p.startswith(("run/export/neptune/", "run/export/load/"))


def hidden(p):
    return p.rsplit("/", 1)[1][0] in "._"


staged = []
total = 0
counts = {}


def stage(area, rel, data):
    global total
    if len(data) >= MAX_FILE:
        refuse(rel + " is 8 MiB or larger (a multipart upload has no MD5 ETag to verify)")
    total += len(data)
    if total > MAX_TOTAL or len(staged) >= MAX_FILES:
        refuse("the load inputs exceed 512 MiB or 20000 files")
    dest = os.path.join(out, area, rel)
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    with open(dest, "xb") as f:
        f.write(data)
    staged.append((area, rel, len(data), hashlib.sha256(data).hexdigest(), hashlib.md5(data).hexdigest()))


selected = [p for p in sorted(entries) if wanted(p)]
for p in selected:
    data = read_regular(os.path.join(run_root, p[len("run/"):]))
    if len(data) != entries[p]["size"] or hashlib.sha256(data).hexdigest() != entries[p]["sha256"]:
        refuse(p + " differs from the approved data index")
    if hidden(p):
        continue
    stage("export", p[len("run/export/"):], data)
    if manifest_re.match(p):
        m = json.loads(data.decode("utf-8"))
        if m.get("provenance", {}).get("runId") != run_id:
            refuse(p + " names another run")
        c = m.get("expectedCounts") or {}
        target = m.get("target")
        key = {"NEPTUNE": ("neptune", "neptune"), "DYNAMODB": ("dynamodb", "dynamoDb"),
               "S3_VECTORS": ("s3-vectors", "s3Vectors")}.get(target)
        if key and isinstance(c.get(key[1]), int):
            counts[key[0]] = c[key[1]]
for sub in ("manifests", "neptune", "load"):
    base = os.path.join(run_root, "export", sub)
    if os.path.islink(base) or not os.path.isdir(base):
        refuse("not a directory: " + base)
    for f in walk(base):
        p = "run/" + os.path.relpath(f, run_root)
        if not hidden(p) and p not in entries:
            refuse(p + " is not in the approved data index")

roots = []
objects = os.path.join(store_root, "objects")
for b in sorted(os.listdir(objects)) if os.path.isdir(objects) else []:
    c = os.path.join(objects, b, semantic.rstrip("/"), "embedding-cache", "v1")
    if os.path.isdir(c):
        roots.append(c)
if len(roots) != 1:
    refuse("expected exactly one embedding cache below " + objects + ", found " + str(len(roots)))
for f in sorted(walk(roots[0])):
    name = os.path.relpath(f, roots[0])
    m = re.match(r"^([0-9a-f]{64})\.json\.obj$", name)
    if not m:
        refuse("unexpected file in the embedding cache: " + name)
    try:
        o = json.loads(read_regular(f).decode("utf-8"))
        body = base64.b64decode(o["body"], validate=True)
        ok = (o["format"] == "local-object-v1" and o["metadata"] == {"sc-format": "embedding-cache-entry-v1"}
              and json.loads(body.decode("utf-8"))["cacheKey"] == "sha256:" + m.group(1))
    except (ValueError, KeyError, TypeError):
        ok = False
    if not ok:
        refuse("not an embedding-cache-entry-v1 object: " + name)
    stage("cache", "embedding-cache/v1/" + m.group(1) + ".json", body)

with open(os.path.join(out, "plan.tsv"), "x", encoding="utf-8") as f:
    for s in sorted(staged):
        f.write("\t".join(str(x) for x in s) + "\n")
with open(os.path.join(out, "counts.json"), "x", encoding="utf-8") as f:
    json.dump(counts, f, sort_keys=True)
'

# sc_stage_load_inputs <data index> <run id> <run root> <store> <semantic prefix> <staging dir>:
# verify the export files of the run against the (approved) data index and the embedding cache
# against its own keys, and stage them below <staging dir>/export and <staging dir>/cache, the
# cache entries decoded from the local stand-in envelope to the object bytes of their S3 layout.
# Writes plan.tsv (area, key below its prefix, bytes, sha256, md5) and counts.json (expected counts
# of the load manifests). Hidden files (names starting with "." or "_") are verified, never staged.
# Returns 0; 4 when an input is refused (EVIDENCE line on stderr); other codes are failures.
sc_stage_load_inputs() {
  python3 -I -c "$SC_PY_STAGE_LOAD" "$@"
}

# sc_compare_listing <plan.tsv> <area> <key prefix> <listing json> <missing file> <conflict file>:
# compare the planned objects of one area with an S3 listing ([[key, etag], ...] or null). Planned
# keys that are absent go to <missing file>; keys with another ETag (S3 MD5) go to <conflict file>.
sc_compare_listing() {
  local plan="$1" area="$2" prefix="$3" listing="$4" missing="$5" conflict="$6" have
  have="$(sc_tmpfile listing)"
  jq -r '(. // [])[] | [.[0], (.[1] | gsub("\""; ""))] | @tsv' "$listing" >"$have"
  : >"$missing"
  : >"$conflict"
  awk -F'\t' -v area="$area" -v prefix="$prefix" -v missing="$missing" -v conflict="$conflict" '
    FILENAME == ARGV[1] { etag[$1] = $2; next }
    $1 == area {
      k = prefix $2
      if (!(k in etag)) print $2 >>missing
      else if (etag[k] != $5) print k >>conflict
    }' "$have" "$plan"
}

# _sc_put_one <src file> <bucket> <key> <owner account> <metadata or ""> <stderr file>: one
# conditional PutObject (If-None-Match: *), bounded by SC_AWS_TIMEOUT. Run in the background.
_sc_put_one() {
  local -a put_opts=()
  # The caller reports the failure; the inherited ERR trap would print a false STEP ... FAIL.
  trap - ERR
  if [[ -n "$5" ]]; then put_opts=(--metadata "$5"); fi
  sc_timeout "$SC_AWS_TIMEOUT" aws s3api put-object --region "$SC_REGION" --bucket "$2" --key "$3" --body "$1" \
    --if-none-match '*' --expected-bucket-owner "$4" ${put_opts[@]+"${put_opts[@]}"} --output json >/dev/null 2>"$6"
}

# sc_put_missing <src dir> <bucket> <key prefix> <file with one relative key per line> <owner
# account> [metadata]: upload the listed files with one conditional PutObject each, at most
# SC_PUT_CONCURRENCY at a time. S3 answers 412 for an existing key, so nothing is overwritten. No
# retry here; the CLI's own retry after a lost response can end in 412, and a rerun then finds the
# equal object. Returns 0; 1 after the batch holding the first failure (EVIDENCE on stderr), with no
# further upload started.
readonly SC_PUT_CONCURRENCY=8
sc_put_missing() {
  local src="$1" bucket="$2" prefix="$3" list="$4" owner="$5" meta="${6:-}" rel dir i done_n=0 bad=0 more=true
  local -a pids keys
  sc_dry_run_guard "aws s3api put-object"
  dir="$(mktemp -d "$SC_TMP/put.XXXXXX")"
  exec 9<"$list"
  while [[ "$more" == true && "$bad" == 0 ]]; do
    pids=()
    keys=()
    while (( ${#keys[@]} < SC_PUT_CONCURRENCY )); do
      if ! IFS= read -r rel <&9; then more=false; break; fi
      _sc_put_one "$src/$rel" "$bucket" "$prefix$rel" "$owner" "$meta" "$dir/${#keys[@]}" 9<&- &
      pids+=("$!")
      keys+=("$prefix$rel")
    done
    for ((i = 0; i < ${#keys[@]}; i++)); do
      if wait "${pids[$i]}"; then
        done_n=$((done_n + 1))
      else
        bad=$((bad + 1))
        printf 'EVIDENCE put-object s3://%s/%s failed: %s\n' "$bucket" "${keys[$i]}" "$(_sc_first_line "$dir/$i")" >&2
      fi
    done
    if (( done_n % 400 == 0 && done_n > 0 )); then sc_log "uploaded $done_n object(s) to s3://$bucket/$prefix"; fi
  done
  exec 9<&-
  sc_log "conditional puts to s3://$bucket/$prefix: ok=$done_n failed=$bad"
  [[ "$bad" == 0 ]]
}

# sc_loader_overrides <container> <task role arn> <neptune bulk-load role arn> <poll interval ms>
# <max status polls> <command word...>: the ecs run-task --overrides JSON (compact).
sc_loader_overrides() {
  local container="$1" role="$2" bulk="$3" interval="$4" polls="$5"
  shift 5
  # The words are read as lines (not jq --args, which would parse a word such as --run-id itself).
  printf '%s\n' "$@" | jq -R -s -c --arg c "$container" --arg role "$role" --arg bulk "$bulk" \
    --arg interval "$interval" --arg polls "$polls" '
    {taskRoleArn: $role,
     containerOverrides: [{name: $c, command: split("\n")[:-1],
       environment: [{name: "SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN", value: $bulk},
                     {name: "SCHOLARCHAIN_NEPTUNE_LOADER_POLL_INTERVAL_MS", value: $interval},
                     {name: "SCHOLARCHAIN_NEPTUNE_LOADER_MAX_STATUS_POLLS", value: $polls}]}]}'
}

# sc_parse_load_log <log file> <counts.json> <run id>: one JSON object from the LOAD and LOAD_RESULT lines of
# a load-stores task: {stores: [{store, expected, loaded, rejected, status, duration_ms,
# manifest_expected}], result_status, complete, problems: [...]}. complete is true only when
# LOAD_RESULT says COMPLETE exactly once and every store has exactly one line, COMPLETE, with
# loaded = expected and no rejected record. Lines of another run ID are a problem.
sc_parse_load_log() {
  local log="$1" counts_file="$2" run="$3"
  jq -R -s --slurpfile counts "$counts_file" --arg run "$run" --arg want "$SC_LOAD_STORES" '
    (split("\n")) as $l
    | [$l[] | capture("(?:^|[^A-Z_])LOAD store=(?<store>[a-z0-9-]+) run=(?<run>[^ ]+) expected=(?<expected>[0-9]+) loaded=(?<loaded>[0-9]+) rejected=(?<rejected>[0-9]+) status=(?<status>[A-Z]+) durationMs=(?<duration_ms>[0-9]+)")] as $raw
    | [$raw[] | {store, run, status, expected: (.expected | tonumber), loaded: (.loaded | tonumber),
        rejected: (.rejected | tonumber), duration_ms: (.duration_ms | tonumber)}
        | .manifest_expected = $counts[0][.store]] as $stores
    | [$l[] | capture("LOAD_RESULT status=(?<s>[A-Z_]+)") | .s] as $results
    | ($want | split(" ")) as $names
    | ([$names[] as $n | ([$stores[] | select(.store == $n)]) as $m
        | if ($m | length) != 1 then "store \($n): \($m | length) LOAD lines, expected 1"
          elif $m[0].run != $run then "store \($n): the LOAD line names run \($m[0].run)"
          elif $m[0].status != "COMPLETE" then "store \($n): status \($m[0].status)"
          elif $m[0].loaded != $m[0].expected then "store \($n): loaded \($m[0].loaded) of \($m[0].expected)"
          elif $m[0].rejected != 0 then "store \($n): \($m[0].rejected) rejected"
          else empty end]
       + (if ($results | length) != 1 then ["\($results | length) LOAD_RESULT lines, expected 1"]
          elif $results[0] != "COMPLETE" then ["LOAD_RESULT status \($results[0])"] else [] end)) as $problems
    | {stores: $stores, result_status: ($results[0] // null), complete: ($problems | length == 0), problems: $problems}' "$log"
}

# sc_task_may_be_running <run-task sent: true|false> <task arn or ""> <exit code or "">: JSON false,
# true, or "unknown" (run-task was sent and no task ARN came back, for example after a timeout).
sc_task_may_be_running() {
  if [[ "$1" != true || -n "$3" ]]; then printf 'false'
  elif [[ -n "$2" ]]; then printf 'true'
  else printf '"unknown"'
  fi
}

# sc_parse_verify_log <log file> <run id>: {checks: [{store, check, ok, line}], result_status, passed,
# problems: [...]} from the VERIFY lines and the final VERIFY_RESULT line. passed is true only when
# every store has a line, every line says ok=true, and there is exactly one VERIFY_RESULT line with
# status OK, exit 0, and this run ID (without it the list of checks may be incomplete).
sc_parse_verify_log() {
  jq -R -s --arg want "$SC_LOAD_STORES" --arg run "$2" '
    (split("\n")) as $l
    | [$l[] | capture("(?<line>VERIFY store=(?<store>[a-z0-9-]+) check=(?<check>[^ ]+) expected=.* actual=.* ok=(?<ok>true|false))")
        | .ok = (.ok == "true")] as $checks
    | [$l[] | capture("(?<line>VERIFY_RESULT status=(?<status>[A-Z_]+) run=(?<run>[^ ]+) exit=(?<exit>[0-9]+))")] as $results
    | ((if ($results | length) != 1 then ["\($results | length) VERIFY_RESULT lines, expected 1"]
        elif $results[0].status != "OK" or $results[0].exit != "0" or $results[0].run != $run then ["not OK for this run: \($results[0].line)"]
        else [] end)
       + [$want | split(" ")[] as $n | select([$checks[] | select(.store == $n)] | length == 0) | "store \($n): no VERIFY line"]
       + [$checks[] | select(.ok | not) | "failed: \(.line)"]) as $problems
    | {checks: $checks, result_status: ($results[0].status // null), passed: ($problems | length == 0), problems: $problems}' "$1"
}

# ---------------------------------------------------------------------------------------------
# Evidence screen (scripts/collect-evidence.sh; Phase 14 carry-forward 34, P15-R1 P0-a)
# ---------------------------------------------------------------------------------------------

# Repository paths (exact, relative to the repository root) whose name holds key, token, secret, or
# credential and that are evidence, each with its justification as a comment. Empty: the fixed
# candidate names of collect-evidence.sh need no exception, and a JUnit report of such a suite is
# left out (listed as EXCLUDED) until it is added here by name.
SC_EVIDENCE_NAME_ALLOWLIST=()

# sc_secrets_dirs: the secrets directory of the human (never read), as written and physically.
sc_secrets_dirs() {
  local d
  if [[ -z "${HOME:-}" ]]; then return 0; fi
  printf '%s\n' "$HOME/scholarchain-secrets"
  if d="$(cd "$HOME" 2>/dev/null && pwd -P)"; then printf '%s\n' "$d/scholarchain-secrets"; fi
  if d="$(cd "$HOME/scholarchain-secrets" 2>/dev/null && pwd -P)"; then printf '%s\n' "$d"; fi
}

# sc_in_secrets_dir <path>: true when the path, as written or with the symbolic links of its
# directory resolved, or the target of a symbolic link, lies in a secrets directory. The comparison
# ignores case (the default macOS file system does). Reads no file content.
sc_in_secrets_dir() {
  local p="$1" abs phys="" s cand target="" dir
  case "$p" in /*) abs="$p" ;; *) abs="$PWD/$p" ;; esac
  if [[ -d "$abs" ]]; then
    phys="$(cd "$abs" 2>/dev/null && pwd -P)" || phys=""
  else
    phys="$(cd "$(dirname "$abs")" 2>/dev/null && pwd -P)" || phys=""
    if [[ -n "$phys" ]]; then phys="$phys/$(basename "$abs")"; fi
    if [[ -L "$abs" ]]; then
      target="$(readlink "$abs")" || target=""
      case "$target" in /*|"") ;; *) target="$(dirname "$abs")/$target" ;; esac
      if [[ -n "$target" ]] && dir="$(cd "$(dirname "$target")" 2>/dev/null && pwd -P)"; then
        target="$dir/$(basename "$target")"
      fi
    fi
  fi
  while IFS= read -r s; do
    s="$(LC_ALL=C tr '[:upper:]' '[:lower:]' <<<"$s")"
    for cand in "$abs" "$phys" "$target"; do
      cand="$(LC_ALL=C tr '[:upper:]' '[:lower:]' <<<"$cand")"
      if [[ -n "$cand" && ( "$cand" == "$s" || "$cand" == "$s"/* ) ]]; then return 0; fi
    done
  done < <(sc_secrets_dirs)
  return 1
}

# sc_secret_name <path>: true when a segment of the path holds key, token, secret, or credential
# (any case) and the path is not in SC_EVIDENCE_NAME_ALLOWLIST. Pass a path relative to the
# repository or to the parent of the runs directory, so the home directory name does not count.
sc_secret_name() {
  local p="$1" low
  if sc_member "$p" ${SC_EVIDENCE_NAME_ALLOWLIST[@]+"${SC_EVIDENCE_NAME_ALLOWLIST[@]}"}; then return 1; fi
  low="$(LC_ALL=C tr '[:upper:]' '[:lower:]' <<<"$p")"
  case "$low" in
    *key*|*token*|*secret*|*credential*) return 0 ;;
  esac
  return 1
}

# sc_is_hex64_file <file>: true when the whole content is one line of exactly 64 hex characters
# (any case; surrounding white space, a CR, a byte-order mark, and blank lines do not count). A
# checksum line with a file name is not such a file. Prints nothing.
sc_is_hex64_file() {
  local n
  n="$(wc -c <"$1" | tr -d ' ')"
  if (( n < 64 || n > 4096 )); then return 1; fi
  LC_ALL=C awk '
    { sub(/^\357\273\277/, ""); gsub(/^[ \t\r]+|[ \t\r]+$/, "")
      if ($0 == "") next
      n++
      if (length($0) != 64 || $0 ~ /[^0-9A-Fa-f]/) bad = 1 }
    END { exit !(n == 1 && !bad) }' "$1"
}

# sc_evidence_secret_reason <path> <name path>: the exclusion reason on stdout (empty when the file
# passes). The name and location checks come first, so an excluded file's content is never read.
sc_evidence_secret_reason() {
  if sc_in_secrets_dir "$1"; then
    printf 'in the secrets directory'
  elif sc_secret_name "$2"; then
    printf 'name contains key, token, secret, or credential'
  elif [[ -f "$1" && ! -L "$1" ]] && sc_is_hex64_file "$1"; then
    printf 'a single line of 64 hex characters (token-like)'
  fi
}

# ---------------------------------------------------------------------------------------------
# Budget (shared by run-bounded-pipeline.sh and run-experiment.sh)
# ---------------------------------------------------------------------------------------------

# sc_budget_check <ledger> <estimate usd> [project cap usd]: the per-run cap (8 USD) and the
# remaining-budget check. The ledger must hold exactly one line CUMULATIVE_AWS_SPEND_USD=<decimal>
# (and no other line mentioning that name). Returns 0, or 1 with SC_BUDGET_ERR set (the callers
# exit 4). Sets SC_BUDGET_SPEND and SC_BUDGET_REMAINING. Local file read only.
SC_BUDGET_ERR=""
SC_BUDGET_SPEND=""
SC_BUDGET_REMAINING=""
sc_budget_check() {
  local ledger="$1" est="$2" cap="${3:-$SC_MAX_PROJECT_CAP_USD}" line mentions=0 matches=0 spend=""
  SC_BUDGET_ERR=""
  if [[ ! "$est" =~ $SC_DECIMAL_RE ]]; then SC_BUDGET_ERR="the run estimate '$est' is not a decimal number of USD"; return 1; fi
  if [[ ! "$cap" =~ $SC_DECIMAL_RE ]]; then SC_BUDGET_ERR="the project cap '$cap' is not a decimal number of USD"; return 1; fi
  if awk -v e="$est" -v h="$SC_MAX_RUN_COST_USD" 'BEGIN { exit !(e > h) }'; then
    SC_BUDGET_ERR="the run estimate $est USD exceeds the per-run hard cap of $SC_MAX_RUN_COST_USD USD"
    return 1
  fi
  if awk -v c="$cap" -v h="$SC_MAX_PROJECT_CAP_USD" 'BEGIN { exit !(c > h) }'; then
    SC_BUDGET_ERR="the project cap $cap USD exceeds the maximum of $SC_MAX_PROJECT_CAP_USD USD"
    return 1
  fi
  if [[ ! -f "$ledger" || -L "$ledger" ]]; then
    SC_BUDGET_ERR="cost ledger $ledger is missing or a symbolic link"
    return 1
  fi
  while IFS= read -r line || [[ -n "$line" ]]; do
    line="${line%$'\r'}"
    if [[ "$line" == *CUMULATIVE_AWS_SPEND_USD* ]]; then mentions=$((mentions + 1)); fi
    if [[ "$line" =~ $SC_LEDGER_LINE_RE ]]; then
      matches=$((matches + 1))
      spend="${BASH_REMATCH[1]}"
    fi
  done <"$ledger"
  if (( mentions == 0 )); then
    SC_BUDGET_ERR="cost ledger $ledger has no CUMULATIVE_AWS_SPEND_USD=<decimal> line"
    return 1
  fi
  if (( matches != 1 || mentions != 1 )); then
    SC_BUDGET_ERR="cost ledger $ledger is malformed or ambiguous: $mentions line(s) mention CUMULATIVE_AWS_SPEND_USD, $matches match CUMULATIVE_AWS_SPEND_USD=<decimal>; exactly one is required"
    return 1
  fi
  SC_BUDGET_SPEND="$spend"
  SC_BUDGET_REMAINING="$(awk -v c="$cap" -v s="$spend" 'BEGIN { printf "%.2f", c - s }')"
  if awk -v e="$est" -v r="$SC_BUDGET_REMAINING" 'BEGIN { exit !(e > r) }'; then
    SC_BUDGET_ERR="the run estimate $est USD exceeds the remaining project budget $SC_BUDGET_REMAINING USD (cap $cap - spend $spend)"
    return 1
  fi
  return 0
}

# ---------------------------------------------------------------------------------------------
# Experiment manifests (experiments/schema/experiment-manifest.schema.json, P13-R9)
# ---------------------------------------------------------------------------------------------

# jq program: one error line per violation of the schema (draft 2020-12) plus the cross-field
# rules the schema description assigns to the runner (experiment_id = file name; cost estimate <=
# max_cost_usd; approved record path = releases/approvals/dev-experiment-<id>.md). Empty output
# means valid. $fileid is the file name without .json.
# shellcheck disable=SC2016 # jq program, not a shell expansion
readonly SC_JQ_MANIFEST='
def isint: type == "number" and . == floor;
def isstr(lo; hi): type == "string" and length >= lo and length <= hi;
def oneof($xs): . as $v | $xs | any(. == $v);
def scalar: type == "string" or type == "number" or type == "boolean";
def need(cond; msg): if cond then empty else msg end;
["schema_version","experiment_id","title","description","spec_experiment","kind","env","region","dataset_snapshot","approval","resource_limits","cost_estimate_usd","parameters","metrics"] as $required
| ($required + ["notes"]) as $allowed
| ["max_duration_minutes","max_emr_instances","max_ecs_tasks","max_concurrency","max_requests","max_llm_calls","max_cost_usd"] as $limits
| (if type == "object" then .kind == "http-load" else false end) as $hl
| if type != "object" then "the manifest is not a JSON object" else
  ( (keys - $allowed)[] | "unknown top-level field: \(.)" ),
  ( ($required - keys)[] | "missing required field: \(.)" ),
  ( if has("schema_version") then need(.schema_version == "scholarchain.experiment-manifest/1"; "schema_version must be scholarchain.experiment-manifest/1") else empty end ),
  ( if has("experiment_id") then
      need((.experiment_id | type) == "string" and (.experiment_id | test("^[a-z0-9][a-z0-9-]{2,62}$")); "experiment_id must match ^[a-z0-9][a-z0-9-]{2,62}$"),
      need(.experiment_id == $fileid; "experiment_id must equal the file name without .json (\($fileid))")
    else empty end ),
  ( if has("title") then need(.title | isstr(1; 120); "title must be a string of 1 to 120 characters") else empty end ),
  ( if has("description") then need(.description | isstr(1; 2000); "description must be a string of 1 to 2000 characters") else empty end ),
  ( if has("spec_experiment") then need(.spec_experiment | oneof(["A","B","C","D","E","F"]); "spec_experiment must be one of A B C D E F") else empty end ),
  ( if has("kind") then need(.kind | oneof(["pipeline","query-load","http-load","retrieval-modes","embedding-backlog","failure-recovery"]); "kind must be one of pipeline query-load http-load retrieval-modes embedding-backlog failure-recovery") else empty end ),
  ( if has("env") then need(.env == "dev"; "env must be dev") else empty end ),
  ( if has("region") then need(.region == "us-east-2"; "region must be us-east-2") else empty end ),
  ( if has("dataset_snapshot") then need(.dataset_snapshot | isstr(1; 200); "dataset_snapshot must be a string of 1 to 200 characters") else empty end ),
  ( if has("approval") then
      ( .experiment_id as $id | .approval
        | if type != "object" then "approval must be an object"
          elif .status == "not-approved" then need(keys == ["status"]; "approval: a not-approved approval has only the key status")
          elif .status == "approved" then
            ( if keys != ["record","status"] then "approval: an approved approval has exactly the keys status and record"
              else
                need((.record | type) == "string" and (.record | test("^releases/approvals/dev-experiment-[a-z0-9-]+\\.md$")); "approval.record must match ^releases/approvals/dev-experiment-[a-z0-9-]+\\.md$"),
                need(.record == "releases/approvals/dev-experiment-\($id).md"; "approval.record must be releases/approvals/dev-experiment-\($id).md")
              end )
          else "approval.status must be not-approved or approved" end )
    else empty end ),
  ( if has("resource_limits") then
      ( .resource_limits as $r
        | if ($r | type) != "object" then "resource_limits must be an object" else
            ( (($r | keys) - $limits)[] | "resource_limits: unknown field \(.)" ),
            ( ($limits - ($r | keys))[] | "resource_limits: missing field \(.)" ),
            ( [["max_duration_minutes",1,240],["max_emr_instances",0,4],["max_ecs_tasks",0,(if $hl then 8 else 2 end)],["max_concurrency",1,100],["max_requests",0,(if $hl then 300000 else 20000 end)],["max_llm_calls",0,(if $hl then 20 else 5000 end)]][] as [$k, $lo, $hi]
              | if ($r | has($k)) then ($r[$k] | need(isint and . >= $lo and . <= $hi; "resource_limits.\($k) must be an integer from \($lo) to \($hi)")) else empty end ),
            ( if ($r | has("max_cost_usd")) then ($r.max_cost_usd | need(type == "number" and . > 0 and . <= 8; "resource_limits.max_cost_usd must be a number greater than 0 and at most 8")) else empty end )
          end )
    else empty end ),
  ( if has("cost_estimate_usd") then
      need((.cost_estimate_usd | type) == "number" and .cost_estimate_usd >= 0 and .cost_estimate_usd <= 8; "cost_estimate_usd must be a number from 0 to 8"),
      ( if ((.resource_limits | type) == "object") and ((.resource_limits.max_cost_usd | type) == "number") and ((.cost_estimate_usd | type) == "number")
        then need(.cost_estimate_usd <= .resource_limits.max_cost_usd; "cost_estimate_usd must not exceed resource_limits.max_cost_usd") else empty end )
    else empty end ),
  ( if has("parameters") then
      ( .parameters
        | if type != "object" then "parameters must be an object" else
            need(length <= 50; "parameters may have at most 50 properties"),
            need($hl or ((has("phases") or has("actions")) | not); "parameters.phases and parameters.actions are only for kind http-load"),
            need(($hl | not) or has("phases"); "parameters.phases is required for kind http-load"),
            ( to_entries[] | select(((.value | scalar) or (.value | type == "array" and all(.[]; scalar)) or ($hl and (.key == "phases" or .key == "actions") and (.value | type == "array"))) | not) | "parameters.\(.key) must be a string, number, boolean, or an array of those" )
          end )
    else empty end ),
  ( if has("metrics") then
      ( .metrics
        | if type != "array" then "metrics must be an array"
          elif length < 1 or length > 30 then "metrics must have 1 to 30 items"
          else
            ( to_entries[] | .key as $i | .value
              | if type != "object" then "metrics[\($i)] must be an object" else
                  ( (keys - ["namespace","metric_name","dimensions","stat","period_seconds"])[] | "metrics[\($i)]: unknown field \(.)" ),
                  ( (["namespace","metric_name","dimensions","stat","period_seconds"] - keys)[] | "metrics[\($i)]: missing field \(.)" ),
                  ( if has("namespace") then need((.namespace | type) == "string" and (.namespace | length) >= 1; "metrics[\($i)].namespace must be a non-empty string") else empty end ),
                  ( if has("metric_name") then need((.metric_name | type) == "string" and (.metric_name | length) >= 1; "metrics[\($i)].metric_name must be a non-empty string") else empty end ),
                  ( if has("dimensions") then
                      ( if (.dimensions | type) != "object" then "metrics[\($i)].dimensions must be an object"
                        else
                          need((.dimensions | length) <= 30; "metrics[\($i)].dimensions may have at most 30 properties"),
                          need(all(.dimensions | keys[]; length >= 1); "metrics[\($i)].dimensions: every dimension name must be non-empty"),
                          need(all(.dimensions[]; type == "string" and length >= 1); "metrics[\($i)].dimensions: every dimension value must be a non-empty string")
                        end )
                    else empty end ),
                  ( if has("stat") then need(.stat | oneof(["Average","Sum","Maximum","Minimum","SampleCount","p50","p95","p99"]); "metrics[\($i)].stat must be Average Sum Maximum Minimum SampleCount p50 p95 or p99") else empty end ),
                  ( if has("period_seconds") then need(.period_seconds | isint and . >= 60 and . <= 3600; "metrics[\($i)].period_seconds must be an integer from 60 to 3600") else empty end )
                end )
          end )
    else empty end ),
  ( if has("notes") then need(.notes | isstr(0; 4000); "notes must be a string of at most 4000 characters") else empty end )
  end'

# sc_validate_experiment_manifest <file> [structure|full] [cost ledger]: the shared validator
# (check.sh runs it in structure mode on every experiments/manifests/*.json; run-experiment.sh in
# full mode). Structure mode: JSON, the schema, and the cross-field rules; the placeholder
# dimension value UNRESOLVED-<...> is accepted. Full mode also requires, in this order:
# approval.status approved; the manifest is experiments/manifests/<id>.json, committed and
# unmodified; the approval record is committed and unmodified and holds exactly one line each of
# experiment_id (= the id), manifest_sha256 (= the file's sha256), env: dev, approved_by
# (non-empty), approved_utc (ISO-8601), and max_cost_usd (= resource_limits.max_cost_usd);
# cost_estimate_usd <= max_cost_usd <= 8 and max_cost_usd fits the remaining budget of the cost
# ledger (sc_budget_check); and a clean tree. Returns 0, or 1 with SC_MANIFEST_ERRORS (one line
# per problem). Local reads and read-only git only.
SC_MANIFEST_ERRORS=""
sc_validate_experiment_manifest() {
  local f="$1" mode="${2:-structure}" ledger="${3:-}" id errs abs rel status rec content v want maxc
  SC_MANIFEST_ERRORS=""
  if [[ ! -f "$f" || -L "$f" ]]; then SC_MANIFEST_ERRORS="manifest $f is not a regular file"; return 1; fi
  if ! jq empty "$f" >/dev/null 2>&1; then SC_MANIFEST_ERRORS="manifest $f is not valid JSON"; return 1; fi
  id="$(basename "$f" .json)"
  # trap - ERR first (P13-2-2): a jq failure is handled right here; it must not also print a false
  # STEP ... FAIL from the ERR trap inherited by the substitution (set -E).
  if ! errs="$(trap - ERR; jq -r --arg fileid "$id" "$SC_JQ_MANIFEST" "$f")"; then
    SC_MANIFEST_ERRORS="the jq validator failed on $f"
    return 1
  fi
  if [[ -n "$errs" ]]; then SC_MANIFEST_ERRORS="$errs"; return 1; fi
  if [[ "$mode" == structure ]]; then return 0; fi
  if [[ "$mode" != full ]]; then SC_MANIFEST_ERRORS="unknown validation mode $mode"; return 1; fi

  status="$(jq -r '.approval.status' "$f")"
  if [[ "$status" != approved ]]; then
    SC_MANIFEST_ERRORS="approval.status is '$status': only approved manifests are executed (P13-R9)"
    return 1
  fi
  abs="$(sc_abs_path "$f")"
  rel="${abs#"$SC_ROOT"/}"
  if [[ "$rel" != "experiments/manifests/${id}.json" ]]; then
    SC_MANIFEST_ERRORS="manifest $f is not experiments/manifests/${id}.json in this repository"
    return 1
  fi
  if ! sc_git_committed_unmodified "$rel"; then
    SC_MANIFEST_ERRORS="manifest $rel is not committed at HEAD, or is modified"
    return 1
  fi
  rec="$(jq -r '.approval.record' "$f")"
  if ! sc_git_committed_unmodified "$rec"; then
    SC_MANIFEST_ERRORS="approval record $rec is missing, untracked, not committed at HEAD, or modified"
    return 1
  fi
  content="$(git -C "$SC_ROOT" show "HEAD:$rec")"
  if ! _sc_record_value v "$content" experiment_id || [[ "$v" != "$id" ]]; then
    SC_MANIFEST_ERRORS="approval record $rec: needs exactly one line 'experiment_id: $id'"
    return 1
  fi
  want="$(sc_sha256 "$abs")"
  if ! _sc_record_value v "$content" manifest_sha256 || [[ "$v" != "$want" ]]; then
    SC_MANIFEST_ERRORS="approval record $rec: needs exactly one line 'manifest_sha256: $want' (the sha256 of the committed manifest)"
    return 1
  fi
  if ! _sc_record_value v "$content" env || [[ "$v" != dev ]]; then
    SC_MANIFEST_ERRORS="approval record $rec: needs exactly one line 'env: dev'"
    return 1
  fi
  if ! _sc_record_value v "$content" approved_by || [[ -z "$v" ]]; then
    SC_MANIFEST_ERRORS="approval record $rec: needs exactly one non-empty line 'approved_by: <name>'"
    return 1
  fi
  if ! _sc_record_value v "$content" approved_utc || [[ ! "$v" =~ $SC_ISO8601_RE ]]; then
    SC_MANIFEST_ERRORS="approval record $rec: needs exactly one line 'approved_utc: <ISO-8601>'"
    return 1
  fi
  maxc="$(jq -r '.resource_limits.max_cost_usd' "$f")"
  if ! _sc_record_value v "$content" max_cost_usd || [[ ! "$v" =~ $SC_DECIMAL_RE ]] \
    || ! awk -v a="$v" -v b="$maxc" 'BEGIN { exit !(a + 0 == b + 0) }'; then
    SC_MANIFEST_ERRORS="approval record $rec: needs exactly one line 'max_cost_usd: $maxc' (= resource_limits.max_cost_usd)"
    return 1
  fi
  if [[ -z "$ledger" ]]; then SC_MANIFEST_ERRORS="full validation needs the cost ledger"; return 1; fi
  if ! sc_budget_check "$ledger" "$maxc"; then
    SC_MANIFEST_ERRORS="budget: $SC_BUDGET_ERR"
    return 1
  fi
  if [[ -n "$(git -C "$SC_ROOT" status --porcelain --untracked-files=all)" ]]; then
    SC_MANIFEST_ERRORS="the Git tree is dirty or has untracked files; an experiment runs from a clean tree"
    return 1
  fi
  return 0
}

# ---------------------------------------------------------------------------------------------
# Files and Terraform
# ---------------------------------------------------------------------------------------------

sc_sha256() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum -- "$1" | awk '{print $1}'
  else
    shasum -a 256 -- "$1" | awk '{print $1}'
  fi
}

# sc_sha256_text: sha256 of standard input.
sc_sha256_text() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum | awk '{print $1}'
  else
    shasum -a 256 | awk '{print $1}'
  fi
}

sc_abs_path() {
  local p="$1"
  printf '%s/%s' "$(cd "$(dirname "$p")" && pwd -P)" "$(basename "$p")"
}

# terraform init with the committed lock file (local state; never a state command).
sc_tf_init() {
  sc_run terraform -chdir="$SC_TF_DIR" init -input=false -lockfile=readonly
}

# sc_tf_outputs <dest file> [allow-empty | ""] [env]: terraform output -json (local state read;
# timed). Without allow-empty, an empty document (no applied state) fails the step. With <env>
# (deploy.sh and rollback.sh, after a successful apply), every failure first retires the previous
# target/deploy/<env>-terraform-outputs.json (sc_retire_outputs_file), so a stale copy cannot be
# mistaken for the outputs of this apply. Only the human-run scripts call it (deploy.sh,
# rollback.sh, cleanup.sh, and smoke-test.sh outside CLAUDECODE).
sc_tf_outputs() {
  local dest="$1" mode="${2:-}" env="${3:-}" e rc
  e="$(sc_tmpfile err)"
  sc_cmd_line terraform -chdir="$SC_TF_DIR" output -json >&2
  if _sc_attempts "$dest" "$e" terraform -chdir="$SC_TF_DIR" output -json; then rc=0; else rc=$?; fi
  if [[ "$rc" -ne 0 ]]; then
    SC_EVIDENCE_FILES=("$e")
    sc_evidence "$rc" -- terraform -chdir="$SC_TF_DIR" output -json
    if [[ -n "$env" ]]; then sc_retire_outputs_file "$env" "terraform output -json failed (exit $rc)"; fi
    sc_fail "terraform output failed"
  fi
  if ! jq -e 'type == "object"' "$dest" >/dev/null 2>&1; then
    if [[ -n "$env" ]]; then sc_retire_outputs_file "$env" "terraform output -json did not return a JSON object"; fi
    sc_fail "terraform output -json did not return a JSON object"
  fi
  if [[ "$mode" != allow-empty ]] && ! jq -e 'length > 0' "$dest" >/dev/null; then
    if [[ -n "$env" ]]; then sc_retire_outputs_file "$env" "terraform output -json is empty"; fi
    sc_fail "terraform output -json is empty: no applied state for this environment"
  fi
}

# sc_retire_outputs_file <env> <reason>: when the outputs of the current apply cannot be written,
# rename a previous target/deploy/<env>-terraform-outputs.json to <file>.stale-<utc> and print a
# WARN, so no consumer (--terraform-outputs) can take it for the current outputs. No-op when
# there is no previous file.
sc_retire_outputs_file() {
  local env="$1" reason="$2" dest stale
  dest="$(sc_outputs_file_path "$env")"
  if [[ ! -e "$dest" && ! -L "$dest" ]]; then
    return 0
  fi
  stale="${dest}.stale-$(sc_utc_compact)"
  if mv -f -- "$dest" "$stale"; then
    sc_warn "$reason after the apply: the previous outputs file $dest no longer matches the state and was renamed to $stale; do not pass it as --terraform-outputs; rerun terraform output -json (or the deploy) to write a current one"
  else
    sc_warn "$reason after the apply, and the previous outputs file $dest could not be renamed; it is STALE: delete or rename it before any --terraform-outputs use"
  fi
}

# The sanctioned outputs file (P13-1-B08-4, human ruling Q3 (a)): deploy.sh and rollback.sh (both
# human-run) write it after a successful apply; smoke-test.sh, run-experiment.sh,
# archive-evidence.sh, and run-bounded-pipeline.sh read it through --terraform-outputs, so no
# agent-run script needs to read the local state.
sc_outputs_file_path() { printf 'target/deploy/%s-terraform-outputs.json' "$1"; }

# sc_save_outputs <terraform output -json file> <env>: write the outputs whose "sensitive" is
# false to target/deploy/<env>-terraform-outputs.json (replacing the previous copy: it is the
# latest state of the outputs, not a record). Every other output is dropped by name; the dropped
# names (never their values) are printed. Sets SC_OUTPUTS_FILE.
SC_OUTPUTS_FILE=""
sc_save_outputs() {
  local src="$1" env="$2" dest tmp dropped n
  dest="$(sc_outputs_file_path "$env")"
  mkdir -p -- "$(dirname "$dest")"
  dropped="$(jq -r 'to_entries[] | select(.value.sensitive != false) | .key' "$src")"
  if [[ -n "$dropped" ]]; then
    sc_warn "outputs not written because they are sensitive (or not marked non-sensitive), names only: ${dropped//$'\n'/ }"
  fi
  tmp="$(sc_tmpfile outputs-save)"
  jq -S 'with_entries(select(.value.sensitive == false))' "$src" >"$tmp"
  n="$(jq 'length' "$tmp")"
  mv -f -- "$tmp" "$dest"
  chmod 644 "$dest"
  SC_OUTPUTS_FILE="$dest"
  sc_result "terraform_outputs_file=$dest outputs=$n dropped_sensitive=${dropped:+${dropped//$'\n'/,}} sha256=$(sc_sha256 "$dest")"
}

# sc_private_plan_copy <plan file> <var>: copy the saved plan ONCE into a mode-700 directory under
# SC_TMP (mode 600) and store the copy's path in <var> (P13-1-B08-5). The checksum, terraform show,
# and terraform apply all use that copy, so a change to the original after the checksum has no
# effect. Refused (exit 2) when the original is missing or a symbolic link.
sc_private_plan_copy() {
  local src="$1" __var="$2" d
  if [[ ! -f "$src" || -L "$src" ]]; then
    sc_fail "plan file not found or a symbolic link: $src" 2
  fi
  d="$(mktemp -d "$SC_TMP/plan.XXXXXX")"
  chmod 700 "$d"
  (umask 077 && cp -- "$src" "$d/approved.tfplan")
  chmod 600 "$d/approved.tfplan"
  sc_log "plan copied once to the private directory $d (mode 700); every later step uses that copy"
  printf -v "$__var" '%s' "$d/approved.tfplan"
}

# sc_outputs_file <file> <dest file>: a saved "terraform output -json" document (local file, no
# Terraform call); refused (exit 2) unless it is a non-empty JSON object of {value: ...} entries.
sc_outputs_file() {
  local src="$1" dest="$2"
  if [[ ! -f "$src" || -L "$src" ]]; then
    sc_fail "terraform outputs file not found or a symbolic link: $src" 2
  fi
  if ! jq -e 'type == "object" and length > 0 and all(.[]; type == "object" and has("value"))' "$src" >/dev/null 2>&1; then
    sc_fail "$src is not a terraform output -json document" 2
  fi
  cp -- "$src" "$dest"
}

# sc_out <outputs file> <output name> [jq filter on .value]: one raw output value; fails if null.
sc_out() {
  local file="$1" name="$2" filter="${3:-.}" v
  v="$(jq -r --arg n "$name" ".[\$n].value | $filter // empty" "$file")"
  if [[ -z "$v" ]]; then
    sc_fail "terraform output $name ($filter) is missing or null"
  fi
  printf '%s' "$v"
}

# sc_plan_json <plan file> <dest file>: terraform show -json of a saved plan (timed; never in a
# dry run).
sc_plan_json() {
  local plan="$1" dest="$2" e rc
  e="$(sc_tmpfile err)"
  sc_cmd_line terraform -chdir="$SC_TF_DIR" show -json "$plan" >&2
  if _sc_attempts "$dest" "$e" terraform -chdir="$SC_TF_DIR" show -json "$plan"; then rc=0; else rc=$?; fi
  if [[ "$rc" -ne 0 ]]; then
    SC_EVIDENCE_FILES=("$e")
    sc_evidence "$rc" -- terraform -chdir="$SC_TF_DIR" show -json "$plan"
    sc_fail "terraform show -json failed for $plan"
  fi
  if ! jq -e '.format_version and (.resource_changes | type == "array" or . == null)' "$dest" >/dev/null; then
    sc_fail "terraform show -json did not return a plan document"
  fi
}

# jq program: add/change/destroy counts as Terraform counts them (a replace is one add and one
# destroy). Data-source reads and no-ops are not counted.
# shellcheck disable=SC2016 # jq program, not a shell expansion
readonly SC_JQ_COUNTS='
  [.resource_changes[]? | .change.actions] as $a
  | "add=\([$a[] | select(index("create"))] | length) change=\([$a[] | select(. == ["update"])] | length) destroy=\([$a[] | select(index("delete"))] | length)"'

# jq program: resources that are deleted or replaced, one per line, stateful types flagged.
# shellcheck disable=SC2016,SC2034 # jq program, not a shell expansion; used by the callers
readonly SC_JQ_DELETES='
  .resource_changes[]? | select(.change.actions | index("delete"))
  | "\(.address) type=\(.type) actions=\(.change.actions | join(","))\(if (.type | test($re)) then " STATEFUL" else "" end)"'

# sc_plan_normalized <plan json> <dest file>: append the normalized resource-change list of
# P13-R4 to <dest file> and print its sha256 (the normalized digest). One line per
# resource_changes[] entry: "<address><TAB><actions joined by ,><TAB><sha256 of jq -S -c of
# change.after with every path that change.after_unknown marks true removed>", sorted by address
# (LC_ALL=C). Hashes only, never values. No other value is excluded: the configuration has no
# timestamp-like value known at plan time (see plan.sh). Used by plan.sh, deploy.sh, and
# rollback.sh, so the digest in a deployment record is the digest of the plan summary.
sc_plan_normalized() {
  local json="$1" dest="$2" canon unsorted row addr acts vhash
  canon="$(sc_tmpfile canonical)"
  unsorted="$(sc_tmpfile normalized)"
  jq -c '.resource_changes[]?
    | .change as $c
    | [ .address,
        ($c.actions | join(",")),
        ( [ ($c.after_unknown // {}) | paths(. == true) ] as $unknown
          | ($c.after | if . == null then null else delpaths($unknown) end) | tojson ) ]' \
    "$json" >"$canon"
  : >"$unsorted"
  while IFS= read -r row; do
    addr="$(jq -r '.[0]' <<<"$row")"
    acts="$(jq -r '.[1]' <<<"$row")"
    vhash="$(jq -r '.[2]' <<<"$row" | jq -S -c . | sc_sha256_text)"
    printf '%s\t%s\t%s\n' "$addr" "$acts" "$vhash" >>"$unsorted"
  done <"$canon"
  LC_ALL=C sort "$unsorted" >>"$dest"
  sc_sha256 "$dest"
}

# sc_plan_var <plan json> <variable>: the raw value of one plan variable (empty when absent).
sc_plan_var() {
  jq -r --arg n "$2" '.variables[$n].value // empty | if type == "array" then join(",") else tostring end' "$1"
}

# sc_verify_plan_common <plan file> <sha256> <image tag or ""> <env> <account> <json dest>: the
# checks every apply path makes on a saved plan before it applies it. Besides the checksum
# (= --approved-plan-sha256), environment, Region, and account, the plan must record its
# configuration commit (source_git_sha, with source_git_clean = true: no change outside
# docs/agent-runs/ at plan time) and carry deployment_trusted_role_arns, each a role ARN of the
# account (B08-1, B08-3). Refusals exit 4.
sc_verify_plan_common() {
  local plan="$1" want_sha="$2" want_tag="$3" env="$4" account="$5" json="$6" got v a n src
  sc_verify_plan_checksum "$plan" "$want_sha"
  sc_plan_json "$plan" "$json"
  if jq -e '.errored == true' "$json" >/dev/null; then
    sc_fail "the saved plan is marked errored" 4
  fi
  src="$(sc_plan_var "$json" source_git_sha)"
  if [[ ! "$src" =~ $SC_SHA_RE ]]; then
    sc_fail "plan source_git_sha is '$src': the plan does not record its configuration commit (make it with scripts/plan.sh)" 4
  fi
  if [[ "$(sc_plan_var "$json" source_git_clean)" != true ]]; then
    sc_fail "plan source_git_clean is not true: the plan was made with changes outside $SC_EVIDENCE_PREFIX; commit them and plan again" 4
  fi
  # An empty <image tag> means: the image must be the planned commit itself (deploy).
  if [[ -z "$want_tag" ]]; then
    want_tag="$src"
  fi
  v="$(jq -r '.variables.image_tag.value // empty' "$json")"
  if [[ "$v" != "$want_tag" ]]; then
    sc_fail "plan image_tag is '$v', expected $want_tag" 4
  fi
  v="$(jq -r '.variables.environment.value // empty' "$json")"
  if [[ "$v" != "$env" ]]; then
    sc_fail "plan environment is '$v', expected $env" 4
  fi
  v="$(jq -r '.variables.region.value // empty' "$json")"
  if [[ "$v" != "$SC_REGION" ]]; then
    sc_fail "plan region is '$v', expected $SC_REGION" 4
  fi
  v="$(jq -r '(.variables.allowed_account_ids.value // []) | join(",")' "$json")"
  if [[ "$v" != "$account" ]]; then
    sc_fail "plan allowed_account_ids is '$v', expected exactly $account (plan.sh pins the account)" 4
  fi
  n="$(jq -r '(.variables.deployment_trusted_role_arns.value // []) | length' "$json")"
  if [[ "$n" -lt 1 ]]; then
    sc_fail "the plan has no deployment_trusted_role_arns value" 4
  fi
  while IFS= read -r a; do
    sc_check_role_arn "$a" "$account"
  done < <(jq -r '.variables.deployment_trusted_role_arns.value[]' "$json")
  got="$(sc_sha256 "$plan")"
  sc_log "plan sha256=$got variables: image_tag=$want_tag environment=$env region=$SC_REGION allowed_account_ids=$account source_git_sha=$src source_git_clean=true"
  sc_log "plan deployment_trusted_role_arns: $(sc_plan_var "$json" deployment_trusted_role_arns)"
  sc_log "plan counts: $(jq -r "$SC_JQ_COUNTS" "$json")"
}

# sc_verify_plan_checksum <plan file> <approved sha256>: local file checks only (dry runs too).
sc_verify_plan_checksum() {
  local plan="$1" want="$2" got
  if [[ ! -f "$plan" || -L "$plan" ]]; then
    sc_fail "plan file not found or a symbolic link: $plan" 2
  fi
  if [[ ! "$want" =~ $SC_HEX256_RE ]]; then
    sc_fail "--approved-plan-sha256 must be 64 lower-case hex characters" 2
  fi
  got="$(sc_sha256 "$plan")"
  if [[ "$got" != "$want" ]]; then
    sc_fail "plan checksum mismatch: file $got, approved $want" 4
  fi
  sc_log "plan sha256=$got (matches --approved-plan-sha256)"
}

# sc_backup_state <env> <git sha> <script>: copy the local dev state (human ruling Q3 (b)) to
# ~/scholarchain-tfstate-backups/<env>-<utc>-<sha12>-<script>.tfstate (directory mode 700, file
# mode 600) and print RESULT state_backup=<path> sha256=<hex>. The content is never printed.
# Sets SC_STATE_BACKUP_PATH and SC_STATE_BACKUP_SHA256.
SC_STATE_BACKUP_PATH=""
SC_STATE_BACKUP_SHA256=""
sc_backup_state() {
  local env="$1" sha="$2" script="$3" src dir dest
  src="$SC_ROOT/$SC_STATE_FILE"
  if [[ ! -f "$src" ]]; then
    sc_warn "no local state file at $SC_STATE_FILE: nothing to back up"
    sc_result "state_backup=none sha256=none"
    SC_STATE_BACKUP_PATH=""
    SC_STATE_BACKUP_SHA256=""
    return 0
  fi
  if [[ -z "${HOME:-}" ]]; then
    sc_fail "HOME is not set: cannot place the state backup"
  fi
  dir="${HOME}/${SC_STATE_BACKUP_DIR_NAME}"
  (umask 077 && mkdir -p -- "$dir")
  chmod 700 "$dir"
  dest="$dir/${env}-$(sc_utc_compact)-${sha:0:12}-${script}.tfstate"
  if [[ -e "$dest" ]]; then
    sc_fail "state backup $dest already exists"
  fi
  (umask 077 && cp -- "$src" "$dest")
  chmod 600 "$dest"
  SC_STATE_BACKUP_PATH="$dest"
  SC_STATE_BACKUP_SHA256="$(sc_sha256 "$dest")"
  sc_result "state_backup=$dest sha256=$SC_STATE_BACKUP_SHA256"
}

# sc_tf_apply <plan file> <env> <git sha> <script>: terraform apply of exactly the saved plan,
# bounded by SC_TF_APPLY_TIMEOUT (SIGTERM only on expiry, no SIGKILL), never retried. The state is
# backed up after the apply, whether it succeeded, failed, timed out (exit 124: the backup runs
# after Terraform has stopped by itself), or the script got INT or TERM (see below); a failure
# then stops the script with evidence. Used by deploy.sh, rollback.sh, and cleanup.sh (its
# destroy plan).
#
# Signals (P13-2-7). While Terraform runs, INT and TERM sent to the script are trapped and NOT
# forwarded: the script prints a WARN, keeps waiting until Terraform has exited by itself, backs
# up the state, and then exits 1 with STEP <step> FAIL. The apply runs in a background job that
# starts with INT ignored, so neither the job's subshell nor tee can die on Ctrl-C and break
# Terraform's output pipe (which could end Terraform with SIGPIPE in mid-apply). Terraform
# itself installs its own handlers: a Ctrl-C at the terminal reaches it directly (the whole
# process group gets it) and it stops gracefully, writing its state; a second Ctrl-C makes
# Terraform exit at once, which the WARN tells the human not to do ("Do not press Ctrl-C again").
# A TERM sent to the script alone does not reach Terraform, which then runs the apply to its end.
#
# Outputs file (P13-3-1). Before every failure exit (failed, timed-out, or interrupted apply or
# destroy) it retires a previous target/deploy/<env>-terraform-outputs.json
# (sc_retire_outputs_file "<env>" "terraform apply did not complete"), so a copy that no longer
# matches the state cannot be passed as --terraform-outputs; in cleanup.sh this is correct too.
# Interrupt with Terraform exit 0 (only a TERM arrived, so Terraform ran the apply to its end):
# chosen behaviour is to keep the exit 1 and print a WARN that the apply completed, that the
# outputs file and the deployment record were NOT written, and what to run next. The normal
# post-apply path is deliberately not run: the signal is a request to stop the script, and the
# later steps (outputs, image push in bootstrap mode, ECS waits, record) call AWS and can take
# up to 20 minutes, which a stop request must not start.
SC_APPLY_SIGNAL=""
SC_APPLY_WAKE=""
# shellcheck disable=SC2329 # invoked by the INT and TERM traps set in sc_tf_apply
_sc_apply_on_signal() {
  SC_APPLY_SIGNAL="$1"
  SC_APPLY_WAKE=1
  printf 'WARN received SIG%s during terraform apply: NOT forwarded. The script waits for Terraform to exit by itself, backs up the state, and then exits non-zero. WAIT. Do not press Ctrl-C again and do not kill Terraform (a Ctrl-C at the terminal also reaches Terraform, which then stops gracefully and writes its state; a second Ctrl-C makes it exit at once and can lose state). If you must stop it, first copy %s to a safe place.\n' \
    "$1" "$SC_STATE_FILE" >&2
}

sc_tf_apply() {
  local plan="$1" env="$2" sha="$3" script="$4" out rc=0 bg prev=""
  out="$(sc_tmpfile apply)"
  sc_dry_run_guard terraform apply
  sc_cmd_line terraform -chdir="$SC_TF_DIR" apply -input=false "$plan"
  SC_APPLY_SIGNAL=""
  # The job and its children (subshell, tee, watchdog, Terraform) start with INT ignored, as every
  # background job of a non-interactive bash does; the explicit trap makes it independent of that
  # rule. Terraform installs its own INT handler. TERM is not ignored: a TERM sent to the script's
  # PID reaches only the script (trapped below); the watchdog needs TERM to be stoppable.
  trap '' INT
  (
    trap - ERR
    sc_timed terraform -chdir="$SC_TF_DIR" apply -input=false "$plan" 2>&1 | tee "$out"
  ) &
  bg=$!
  trap '_sc_apply_on_signal INT' INT
  trap '_sc_apply_on_signal TERM' TERM
  # A trapped signal makes wait return early (status > 128) while Terraform still runs: wait again
  # until the job has really ended. A 127 after such an early return means the job had already
  # been reaped; the status of the earlier return is then kept.
  while :; do
    rc=0
    SC_APPLY_WAKE=""
    wait "$bg" || rc=$?
    if [[ -n "$SC_APPLY_WAKE" ]] && (( rc > 128 )); then
      prev="$rc"
      continue
    fi
    if [[ "$rc" -eq 127 && -n "$prev" ]]; then rc="$prev"; fi
    break
  done
  trap - INT TERM
  sc_backup_state "$env" "$sha" "$script"
  if [[ -n "$SC_APPLY_SIGNAL" ]]; then
    SC_EVIDENCE_FILES=("$out")
    sc_evidence "$rc" -- terraform -chdir="$SC_TF_DIR" apply -input=false "$plan"
    sc_retire_outputs_file "$env" "terraform apply did not complete"
    if [[ "$rc" -eq 0 ]]; then
      sc_warn "apply completed (exit 0) after an interrupt (SIG$SC_APPLY_SIGNAL); the outputs file $(sc_outputs_file_path "$env") and the deployment record were NOT written, and the post-apply steps did not run; review the outputs with: terraform -chdir=$SC_TF_DIR output -json; then re-run verification: for deploy.sh or rollback.sh make a new plan with scripts/plan.sh from the clean tree (it should show no changes), approve it, and run the script again with it, which writes the outputs file and the record; for cleanup.sh run it again (remove-leftovers and verify did not run)"
    fi
    sc_fail "interrupted by SIG$SC_APPLY_SIGNAL during terraform apply (not forwarded); the script waited until Terraform exited ($rc) and then backed up the state (see RESULT state_backup); review the output and the state before any new plan" 1
  fi
  if [[ "$rc" -ne 0 ]]; then
    SC_EVIDENCE_FILES=("$out")
    sc_evidence "$rc" -- terraform -chdir="$SC_TF_DIR" apply -input=false "$plan"
    sc_retire_outputs_file "$env" "terraform apply did not complete"
    if [[ "$rc" -eq 124 ]]; then
      sc_fail "terraform apply timed out after $SC_TF_APPLY_TIMEOUT s and stopped on SIGTERM (exit 124; the state was backed up after it stopped; see RESULT state_backup)"
    fi
    sc_fail "terraform apply exited $rc (the state was backed up; see RESULT state_backup)"
  fi
}

# ---------------------------------------------------------------------------------------------
# Images
# ---------------------------------------------------------------------------------------------

# sc_ecr_repository_uri <var> <repository name>: read-only.
sc_ecr_repository_uri() {
  local __var="$1" name="$2" uri
  sc_capture uri aws ecr describe-repositories --region "$SC_REGION" --repository-names "$name" \
    --query 'repositories[0].repositoryUri' --output text
  if [[ -z "$uri" || "$uri" == None ]]; then
    sc_fail "ECR repository $name not found"
  fi
  printf -v "$__var" '%s' "$uri"
}

# sc_ecr_image_digest <var> <repository name> <tag>: the digest, or empty when the tag is absent.
sc_ecr_image_digest() {
  local __var="$1" repo="$2" tag="$3" out err
  if sc_try out err aws ecr describe-images --region "$SC_REGION" --repository-name "$repo" \
    --image-ids "imageTag=$tag" --query 'imageDetails[0].imageDigest' --output text; then
    if [[ "$out" == None ]]; then out=""; fi
    printf -v "$__var" '%s' "$out"
    return 0
  fi
  if [[ "$err" == *ImageNotFoundException* ]]; then
    printf -v "$__var" '%s' ""
    return 0
  fi
  printf 'EVIDENCE %s\n' "$err" >&2
  sc_fail "ecr describe-images failed for $repo:$tag"
}

# sc_build_image <full image reference> <git sha> <dirty: true|false> <releasable: true|false>
# [<data dir> <data run id> <load manifest sha256> <data index sha256>]: build the services image
# for linux/arm64 from docker/services/Dockerfile, from a private build context that holds the
# services assembly jar as app.jar and a copy of the repository prompts/ directory as prompts/
# (the Dockerfile copies prompts/ to /opt/scholarchain/prompts/; Phase 14 work order 10). With a
# data dir (target/package-data/<run id>, staged by package.sh), the named build context
# scholarchain-data=<data dir> replaces the Dockerfile's empty "FROM scratch AS scholarchain-data"
# stage, so the data is baked into /opt/scholarchain/data/; without it the data root is empty.
# Local only (package.sh). The image carries the labels org.scholarchain.git-sha=<sha>,
# org.scholarchain.dirty=<true|false>, org.scholarchain.releasable=<true|false> (P13-1-B08-3;
# since Phase 14 releasable means a clean tree AND baked data AND a matching load approval
# record, decided by package.sh), and the data labels org.scholarchain.data-run-id,
# org.scholarchain.data-load-manifest-sha256, and org.scholarchain.data-index-sha256 ("none"
# without data). deploy.sh checks these labels on the image itself, not only in the manifest.
# Sets SC_SERVICES_JAR.
SC_SERVICES_JAR=""
sc_build_image() {
  local ref="$1" sha="$2" dirty="$3" releasable="$4" data_dir="${5:-}" data_run="${6:-none}"
  local data_lms="${7:-none}" data_dis="${8:-none}" ctx arch
  local -a jars=() data_args=()
  case "$dirty" in
    true|false) ;;
    *) sc_fail "internal: sc_build_image needs dirty=true or false, got '$dirty'" ;;
  esac
  case "$releasable" in
    true|false) ;;
    *) sc_fail "internal: sc_build_image needs releasable=true or false, got '$releasable'" ;;
  esac
  if [[ "$dirty" == true && "$releasable" == true ]]; then
    sc_fail "internal: a dirty build is never releasable"
  fi
  if [[ -n "$data_dir" ]]; then
    if [[ ! -d "$data_dir" || -L "$data_dir" || ! -f "$data_dir/data-index.json" ]]; then
      sc_fail "internal: the staged data directory $data_dir is missing or has no data-index.json"
    fi
    data_args=(--build-context "scholarchain-data=$data_dir")
  fi
  if [[ ! -d "$SC_ROOT/prompts" || -L "$SC_ROOT/prompts" ]]; then
    sc_fail "the repository prompts/ directory is missing (the image copies it to /opt/scholarchain/prompts/)" 3
  fi
  sc_run sbt -batch services/assembly
  shopt -s nullglob
  jars=(modules/services/target/scala-*/scholarchain-services-assembly.jar)
  shopt -u nullglob
  if [[ "${#jars[@]}" -ne 1 ]]; then
    sc_fail "expected exactly one services assembly jar, found ${#jars[@]}"
  fi
  SC_SERVICES_JAR="${jars[0]}"
  sc_log "services jar=$SC_SERVICES_JAR sha256=$(sc_sha256 "$SC_SERVICES_JAR")"
  ctx="$(mktemp -d "$SC_TMP/docker-context.XXXXXX")"
  cp -- "$SC_SERVICES_JAR" "$ctx/app.jar"
  # The prompts directory as it is in the working tree (a clean tree for a releasable build).
  cp -R -- "$SC_ROOT/prompts" "$ctx/prompts"
  sc_log "build context $ctx: app.jar and prompts/ ($(find "$ctx/prompts" -type f | wc -l | tr -d ' ') files)${data_dir:+; named context scholarchain-data=$data_dir}"
  sc_run docker build --platform linux/arm64 -f docker/services/Dockerfile \
    ${data_args[@]+"${data_args[@]}"} \
    --label "org.opencontainers.image.revision=$sha" --label "org.scholarchain.git-sha=$sha" \
    --label "org.scholarchain.dirty=$dirty" --label "org.scholarchain.releasable=$releasable" \
    --label "$SC_LABEL_DATA_RUN_ID=$data_run" --label "$SC_LABEL_DATA_LMS=$data_lms" \
    --label "$SC_LABEL_DATA_INDEX=$data_dis" \
    --tag "$ref" "$ctx"
  sc_capture arch docker image inspect --format '{{.Architecture}}' "$ref"
  if [[ "$arch" != arm64 ]]; then
    sc_fail "image $ref has architecture '$arch', expected arm64"
  fi
  sc_log "image $ref built (linux/arm64) from commit $sha (dirty=$dirty releasable=$releasable data_run_id=$data_run data_index_sha256=$data_dis)"
}

# sc_verify_image_data_labels <image id> <run id> <load manifest sha256> <data index sha256>
# [exit code]: the local image's data labels (set by package.sh) equal the given values. Local
# Docker only (dry runs too). A mismatch exits with [exit code]: 4 (refused, the default; deploy.sh)
# or 1 (a build failure; package.sh right after docker build).
sc_verify_image_data_labels() {
  local id="$1" run="$2" lms="$3" dis="$4" code="${5:-4}" labels err v
  if ! sc_try labels err docker image inspect --format '{{json .Config.Labels}}' "$id"; then
    sc_fail "the packaged image $id is not present in the local Docker daemon" "$code"
  fi
  v="$(jq -r --arg k "$SC_LABEL_DATA_RUN_ID" '(. // {})[$k] // "absent"' <<<"$labels")"
  if [[ "$v" != "$run" ]]; then sc_fail "image $id has label $SC_LABEL_DATA_RUN_ID=$v, expected $run" "$code"; fi
  v="$(jq -r --arg k "$SC_LABEL_DATA_LMS" '(. // {})[$k] // "absent"' <<<"$labels")"
  if [[ "$v" != "$lms" ]]; then sc_fail "image $id has label $SC_LABEL_DATA_LMS=$v, expected $lms" "$code"; fi
  v="$(jq -r --arg k "$SC_LABEL_DATA_INDEX" '(. // {})[$k] // "absent"' <<<"$labels")"
  if [[ "$v" != "$dis" ]]; then sc_fail "image $id has label $SC_LABEL_DATA_INDEX=$v, expected $dis" "$code"; fi
  sc_log "image $id data labels: run_id=$run load_manifest_sha256=$lms data_index_sha256=$dis"
}

# sc_verify_packaged_image <image id> <env> <git sha>: the local image itself (not only the
# manifest) is the clean build of <git sha> (P13-1-B08-3). Local Docker only (dry runs too):
#   - its labels are org.scholarchain.releasable=true, org.scholarchain.dirty=false, and
#     org.scholarchain.git-sha=<git sha>;
#   - the local tag scholarchain-<env>-services:<git sha> (never a -dirty tag) resolves to the same
#     image ID.
# Refusals exit 4.
sc_verify_packaged_image() {
  local id="$1" env="$2" sha="$3" labels err v tag tid
  if ! sc_try labels err docker image inspect --format '{{json .Config.Labels}}' "$id"; then
    sc_fail "the packaged image $id is not present in the local Docker daemon; run scripts/package.sh again at $sha" 4
  fi
  v="$(jq -r '(. // {})["org.scholarchain.releasable"] // "absent"' <<<"$labels")"
  if [[ "$v" != true ]]; then sc_fail "image $id has label org.scholarchain.releasable=$v, expected true (built from a dirty tree or not by scripts/package.sh)" 4; fi
  v="$(jq -r '(. // {})["org.scholarchain.dirty"] // "absent"' <<<"$labels")"
  if [[ "$v" != false ]]; then sc_fail "image $id has label org.scholarchain.dirty=$v, expected false" 4; fi
  v="$(jq -r '(. // {})["org.scholarchain.git-sha"] // "absent"' <<<"$labels")"
  if [[ "$v" != "$sha" ]]; then sc_fail "image $id has label org.scholarchain.git-sha=$v, expected the plan's source_git_sha $sha" 4; fi
  tag="scholarchain-${env}-services:${sha}"
  if ! sc_try tid err docker image inspect --format '{{.Id}}' "$tag"; then
    sc_fail "the local tag $tag does not exist; run scripts/package.sh at $sha from a clean tree" 4
  fi
  if [[ "$tid" != "$id" ]]; then
    sc_fail "the local tag $tag resolves to $tid, not to the manifest's image $id" 4
  fi
  sc_log "image $id: releasable=true dirty=false git-sha=$sha; local tag $tag resolves to it"
}

# _sc_ecr_login <registry> <docker config dir>: run under sc_timeout only. The password goes
# through a pipe from the AWS CLI to docker; it is never printed or stored outside the temporary
# Docker config, which is removed at exit.
_sc_ecr_login() {
  trap - ERR
  aws ecr get-login-password --region "$SC_REGION" \
    | docker --config "$2" login --username AWS --password-stdin "$1"
}

# _sc_manifest_config_digest <repository> <manifest digest>: the config digest of one ECR image
# manifest (read-only batch-get-image). For an image index or manifest list, the config digest of
# its linux/arm64 entry. Empty when it cannot be read.
_sc_manifest_config_digest() {
  local repo="$1" mdig="$2" man err media sub
  local -a types=(application/vnd.docker.distribution.manifest.v2+json application/vnd.oci.image.manifest.v1+json
    application/vnd.oci.image.index.v1+json application/vnd.docker.distribution.manifest.list.v2+json)
  if ! sc_try man err aws ecr batch-get-image --region "$SC_REGION" --repository-name "$repo" \
    --image-ids "imageDigest=$mdig" --accepted-media-types "${types[@]}" --query 'images[0].imageManifest' --output text; then
    return 0
  fi
  if [[ -z "$man" || "$man" == None ]] || ! jq -e 'type == "object"' >/dev/null 2>&1 <<<"$man"; then return 0; fi
  media="$(jq -r '.mediaType // empty' <<<"$man")"
  if [[ "$media" == *index* || "$media" == *list* ]] || jq -e 'has("manifests")' >/dev/null <<<"$man"; then
    sub="$(jq -r '[.manifests[]? | select(.platform.os == "linux" and .platform.architecture == "arm64") | .digest][0] // empty' <<<"$man")"
    if [[ -z "$sub" ]]; then return 0; fi
    if ! sc_try man err aws ecr batch-get-image --region "$SC_REGION" --repository-name "$repo" \
      --image-ids "imageDigest=$sub" --accepted-media-types "${types[@]}" --query 'images[0].imageManifest' --output text; then
      return 0
    fi
    if [[ -z "$man" || "$man" == None ]] || ! jq -e 'type == "object"' >/dev/null 2>&1 <<<"$man"; then return 0; fi
  fi
  jq -r '.config.digest // empty' <<<"$man"
}

# sc_ecr_digest_is_local <repository> <repository uri> <ECR digest> <local image id>: true when the
# image behind <ECR digest> is the packaged local image (P13-1-B08-6), by any of: (a) the local
# image's RepoDigests contain <uri>@<digest> (it was pushed from this daemon); (b) the ECR digest
# equals the local image ID (containerd image store, where the ID is the manifest or index
# digest); (c) the config digest of the ECR manifest (its linux/arm64 entry for an index) equals
# the local image ID (classic image store, where the ID is the config digest). Sets
# SC_DIGEST_MATCH to a, b, or c. Read-only.
SC_DIGEST_MATCH=""
sc_ecr_digest_is_local() {
  local repo="$1" uri="$2" digest="$3" image_id="$4" rd err cfg
  SC_DIGEST_MATCH=""
  if sc_try rd err docker image inspect --format '{{json .RepoDigests}}' "$image_id" \
    && jq -e --arg r "${uri}@${digest}" '(. // []) | any(.[]; . == $r)' >/dev/null 2>&1 <<<"$rd"; then
    SC_DIGEST_MATCH=a
    return 0
  fi
  if [[ "$digest" == "$image_id" ]]; then
    SC_DIGEST_MATCH=b
    return 0
  fi
  cfg="$(_sc_manifest_config_digest "$repo" "$digest")"
  if [[ -n "$cfg" && "$cfg" == "$image_id" ]]; then
    SC_DIGEST_MATCH=c
    return 0
  fi
  return 1
}

# _sc_require_digest_is_local <repository> <uri> <tag> <ECR digest> <local image id> <context>:
# refuse (exit 4) an ECR tag whose image is not the packaged local image.
_sc_require_digest_is_local() {
  local repo="$1" uri="$2" tag="$3" digest="$4" image_id="$5" ctx="$6"
  if ! sc_ecr_digest_is_local "$repo" "$uri" "$digest" "$image_id"; then
    printf 'EVIDENCE %s: ECR %s:%s has digest %s; the packaged local image is %s (no RepoDigests entry, manifest digest, or config digest matches)\n' \
      "$ctx" "$uri" "$tag" "$digest" "$image_id" >&2
    sc_fail "the immutable tag $uri:$tag in ECR holds a different image (digest $digest) than the packaged image $image_id; refused" 4
  fi
  sc_log "$ctx: ECR $uri:$tag digest $digest is the packaged image $image_id (match rule $SC_DIGEST_MATCH)"
}

# sc_ecr_push_local <repository name> <repository uri> <tag> <local image id>: tag the packaged
# local image as <uri>:<tag> and push it (what was packaged is what is deployed). An existing
# immutable tag is success (no push) only when its digest is the packaged image
# (sc_ecr_digest_is_local); a different image under the tag is refused with exit 4
# (P13-1-B08-6). The push is retried at most SC_RETRY_MAX times; before each retry the tag is
# looked up, and an existing tag counts as success under the same digest rule (idempotent put).
# After the push the digest actually in ECR is read again, compared, and recorded in
# SC_PUSHED_DIGEST.
SC_PUSHED_DIGEST=""
sc_ecr_push_local() {
  local repo="$1" uri="$2" tag="$3" image_id="$4" digest registry dcfg rc n=1 delay=2
  sc_ecr_image_digest digest "$repo" "$tag"
  if [[ -n "$digest" ]]; then
    _sc_require_digest_is_local "$repo" "$uri" "$tag" "$digest" "$image_id" "existing tag"
    SC_PUSHED_DIGEST="$digest"
    sc_result "image $uri:$tag already exists with the packaged image (digest $digest); push skipped (immutable tag)"
    return 0
  fi
  sc_run docker tag "$image_id" "$uri:$tag"
  registry="${uri%%/*}"
  dcfg="$(mktemp -d "$SC_TMP/docker-config.XXXXXX")"
  sc_dry_run_guard docker login
  sc_cmd_line aws ecr get-login-password --region "$SC_REGION" "|" docker --config "$dcfg" login --username AWS --password-stdin "$registry"
  if sc_timeout "$SC_DOCKER_LOGIN_TIMEOUT" _sc_ecr_login "$registry" "$dcfg"; then rc=0; else rc=$?; fi
  if [[ "$rc" -ne 0 ]]; then
    sc_fail "docker login to $registry failed (exit $rc)"
  fi
  while :; do
    sc_cmd_line docker --config "$dcfg" push "$uri:$tag"
    if sc_timed docker --config "$dcfg" push "$uri:$tag"; then rc=0; else rc=$?; fi
    if [[ "$rc" -eq 0 ]]; then break; fi
    sc_ecr_image_digest digest "$repo" "$tag"
    if [[ -n "$digest" ]]; then
      sc_warn "docker push exited $rc, but $uri:$tag now exists (digest $digest); checking that it is the packaged image"
      break
    fi
    if (( n >= SC_RETRY_MAX )); then
      sc_fail "docker push of $uri:$tag failed $n time(s) (last exit $rc)"
    fi
    n=$((n + 1))
    printf 'RETRY %s/%s %s docker push exit %s\n' "$n" "$SC_RETRY_MAX" "$(sc_current_step)" "$rc" >&2
    sleep "$delay"
    delay=$((delay * 2))
  done
  sc_ecr_image_digest digest "$repo" "$tag"
  if [[ -z "$digest" ]]; then
    sc_fail "image $uri:$tag not found in ECR after the push"
  fi
  _sc_require_digest_is_local "$repo" "$uri" "$tag" "$digest" "$image_id" "after the push"
  SC_PUSHED_DIGEST="$digest"
  sc_result "pushed $uri:$tag digest in ECR $digest (match rule $SC_DIGEST_MATCH)"
}

# ---------------------------------------------------------------------------------------------
# HTTP and ECS verification
# ---------------------------------------------------------------------------------------------

# sc_http_expect <url> <expected status> <attempts>: GET with a bounded number of attempts (a GET
# of /healthz or /readyz is an idempotent read), each with a 10 s client timeout.
sc_http_expect() {
  local url="$1" want="$2" attempts="$3" i code body
  sc_dry_run_guard curl GET "$url"
  body="$(sc_tmpfile http)"
  # Only the response body goes to stdout; the CMD, log, and RETRY lines go to stderr (B08-2).
  for ((i = 1; i <= attempts; i++)); do
    sc_cmd_line curl -sS -o "$body" -w '%{http_code}' --max-time 10 "$url" >&2
    code="$(curl -sS -o "$body" -w '%{http_code}' --max-time 10 "$url" || true)"
    sc_log "GET $url attempt $i/$attempts status=$code" >&2
    if [[ "$code" == "$want" ]]; then
      cat -- "$body"
      printf '\n'
      return 0
    fi
    if (( i < attempts )); then
      printf 'RETRY %s/%s %s GET %s status %s\n' "$((i + 1))" "$attempts" "$(sc_current_step)" "$url" "$code" >&2
      sleep 6
    fi
  done
  printf 'EVIDENCE last response body of %s:\n' "$url" >&2
  cat -- "$body" >&2
  printf '\n' >&2
  return 1
}

# sc_verify_revision <cluster> <service> <git sha> <api endpoint> [<expected image digest>]: the
# deployed revision runs the image tagged with <git sha>, at least one task runs, and /healthz
# answers through the API. With <expected image digest> (sha256:<64-hex>: deploy.sh passes the
# digest it pushed or found in ECR for the packaged image, rollback.sh the ECR digest of
# --to-sha), every container of every RUNNING task must also report exactly that imageDigest
# (aws ecs describe-tasks containers[].imageDigest, the manifest digest ECS resolved), not only a
# matching tag suffix (Phase 14 carry-forward). Read-only calls only. Sets
# SC_VERIFY_TASK_DEFINITION, SC_VERIFY_RUNNING, and SC_VERIFY_DIGEST.
SC_VERIFY_TASK_DEFINITION=""
SC_VERIFY_RUNNING=""
SC_VERIFY_DIGEST=""
sc_verify_revision() {
  local cluster="$1" service="$2" sha="$3" api="$4" want_digest="${5:-}" svc td image running tasks n bad
  if [[ -n "$want_digest" && ! "$want_digest" =~ ^sha256:[0-9a-f]{64}$ ]]; then
    sc_fail "internal: the expected image digest '$want_digest' is not sha256:<64-hex>"
  fi
  sc_run aws ecs wait services-stable --region "$SC_REGION" --cluster "$cluster" --services "$service"
  sc_capture svc aws ecs describe-services --region "$SC_REGION" --cluster "$cluster" --services "$service" --output json
  td="$(jq -r '.services[0].taskDefinition // empty' <<<"$svc")"
  running="$(jq -r '.services[0].runningCount // 0' <<<"$svc")"
  sc_log "service $service taskDefinition=$td runningCount=$running deployments=$(jq -r '.services[0].deployments | length' <<<"$svc")"
  if [[ -z "$td" ]]; then
    sc_fail "service $service has no task definition"
  fi
  sc_capture image aws ecs describe-task-definition --region "$SC_REGION" --task-definition "$td" \
    --query 'taskDefinition.containerDefinitions[0].image' --output text
  if [[ "$image" != *":$sha" ]]; then
    sc_fail "task definition $td runs image $image, expected tag $sha"
  fi
  if (( running < 1 )); then
    sc_fail "service $service runs $running tasks, expected at least 1"
  fi
  sc_capture tasks aws ecs list-tasks --region "$SC_REGION" --cluster "$cluster" --service-name "$service" \
    --desired-status RUNNING --query taskArns --output json
  n="$(jq 'length' <<<"$tasks")"
  if (( n < 1 )); then
    sc_fail "no RUNNING task found for $service"
  fi
  local -a arns=()
  local a
  while IFS= read -r a; do
    if [[ -n "$a" ]]; then arns+=("$a"); fi
  done < <(jq -r '.[]' <<<"$tasks")
  sc_capture tasks aws ecs describe-tasks --region "$SC_REGION" --cluster "$cluster" --tasks "${arns[@]}" --output json
  bad="$(jq -r --arg sha "$sha" --arg td "$td" '[.tasks[] | select(.taskDefinitionArn != $td or ([.containers[] | select((.image | endswith(":" + $sha)) | not)] | length > 0))] | length' <<<"$tasks")"
  if [[ "$bad" != 0 ]]; then
    printf 'EVIDENCE %s\n' "$(jq -c '[.tasks[] | {taskArn, taskDefinitionArn, lastStatus, images: [.containers[].image]}]' <<<"$tasks")" >&2
    sc_fail "$bad running task(s) do not run $td with image tag $sha"
  fi
  sc_log "running tasks: $n, all on $td with image tag $sha"
  if [[ -n "$want_digest" ]]; then
    bad="$(jq -r --arg d "$want_digest" '[.tasks[].containers[] | select(.imageDigest != $d)] | length' <<<"$tasks")"
    if [[ "$bad" != 0 ]]; then
      printf 'EVIDENCE %s\n' "$(jq -c '[.tasks[] | {taskArn, containers: [.containers[] | {name, image, imageDigest}]}]' <<<"$tasks")" >&2
      sc_fail "$bad running container(s) do not report the image digest $want_digest (the packaged and pushed image)"
    fi
    SC_VERIFY_DIGEST="$want_digest"
    sc_log "running tasks: every container reports imageDigest $want_digest"
  fi
  if ! sc_http_expect "${api%/}/healthz" 200 10; then
    sc_fail "/healthz did not answer 200 through $api"
  fi
  SC_VERIFY_TASK_DEFINITION="$td"
  SC_VERIFY_RUNNING="$running"
  sc_result "deployed revision verified: image tag $sha${want_digest:+, image digest $want_digest}, $running running task(s), /healthz 200"
}

# sc_write_new_json <path> <json>: write a JSON document to a new file (noclobber: an existing
# file is never overwritten). The directory is created.
sc_write_new_json() {
  local path="$1" json="$2"
  mkdir -p -- "$(dirname "$path")"
  if [[ -e "$path" ]]; then
    sc_fail "$path already exists; records are never overwritten"
  fi
  (set -o noclobber && jq -S . <<<"$json" >"$path")
}

# ---------------------------------------------------------------------------------------------
# EMR-created network resources (human-rulings-02 item 5). On emr-spark-8 private-subnet
# clusters EMR creates its service interface endpoint in the cluster VPC, and the managed policy
# may also create default EMR security groups. Neither is in Terraform. Terraform manages only the
# S3 and DynamoDB gateway endpoints in the project VPC (P12-R4 b), so every endpoint of any other
# type in that VPC is treated as EMR-created. They are found by VPC ID, never by state address.
# All helpers below are read-only.
# ---------------------------------------------------------------------------------------------

# sc_project_emr_clusters <var> <env> <name prefix> <project tag value>: IDs (one per line) of
# the non-terminated clusters tagged Project/Environment or named with the project prefix.
sc_project_emr_clusters() {
  local __var="$1" env="$2" prefix="$3" project="$4" clist cid cinfo found=""
  sc_capture clist aws emr list-clusters --region "$SC_REGION" --active --query 'Clusters[].[Id,Name,Status.State]' --output json
  while IFS= read -r cid; do
    if [[ -z "$cid" ]]; then continue; fi
    sc_capture cinfo aws emr describe-cluster --region "$SC_REGION" --cluster-id "$cid" \
      --query '{name: Cluster.Name, state: Cluster.Status.State, tags: Cluster.Tags}' --output json
    if jq -e --arg p "$project" --arg e "$env" --arg n "$prefix" \
      '(.name | startswith($n)) or ((.tags // []) | (any(.Key == "Project" and .Value == $p) and any(.Key == "Environment" and .Value == $e)))' \
      <<<"$cinfo" >/dev/null; then
      sc_log "EMR cluster $cid $(jq -c '{name, state}' <<<"$cinfo")"
      found+="$cid"$'\n'
    fi
  done < <(jq -r '.[]?[0]' <<<"$clist")
  printf -v "$__var" '%s' "$found"
}

# sc_project_vpcs <var> <env> <project tag value>: IDs (one per line) of the VPCs tagged
# Project/Environment (the naming fallback when no Terraform state is left).
sc_project_vpcs() {
  local __var="$1" env="$2" project="$3" vlist
  sc_capture vlist aws ec2 describe-vpcs --region "$SC_REGION" \
    --filters "Name=tag:Project,Values=$project" "Name=tag:Environment,Values=$env" \
    --query 'Vpcs[].VpcId' --output json
  printf -v "$__var" '%s' "$(jq -r '.[]?' <<<"$vlist")"
}

# sc_vpc_emr_endpoints <var> <vpc id> [excluded endpoint id...]: JSON array of the endpoints in
# the VPC whose type is not Gateway and that are not gone (deleted, rejected, expired), minus the
# excluded IDs. Each item: {id, type, service, state}.
sc_vpc_emr_endpoints() {
  local __var="$1" vpc="$2"
  shift 2
  local eraw eexcl
  eexcl="$(jq -cn '$ARGS.positional' --args "$@")"
  sc_capture eraw aws ec2 describe-vpc-endpoints --region "$SC_REGION" --filters "Name=vpc-id,Values=$vpc" --output json
  printf -v "$__var" '%s' "$(jq -c --argjson ex "$eexcl" '[.VpcEndpoints[]?
    | select(.VpcEndpointType != "Gateway")
    | select((.State // "" | ascii_downcase) as $s | (["deleted", "rejected", "expired"] | index($s)) | not)
    | select(.VpcEndpointId as $i | ($ex | index($i)) | not)
    | {id: .VpcEndpointId, type: .VpcEndpointType, service: .ServiceName, state: .State}]' <<<"$eraw")"
}

# sc_vpc_emr_security_groups <var> <vpc id> [excluded group id...]: JSON array of the
# EMR-managed security groups in the VPC: name ElasticMapReduce-* or a tag key aws:elasticmapreduce:*,
# never the VPC default group, minus the excluded IDs (the Terraform-managed groups). Each item:
# {id, name}.
sc_vpc_emr_security_groups() {
  local __var="$1" vpc="$2"
  shift 2
  local graw gexcl
  gexcl="$(jq -cn '$ARGS.positional' --args "$@")"
  sc_capture graw aws ec2 describe-security-groups --region "$SC_REGION" --filters "Name=vpc-id,Values=$vpc" --output json
  printf -v "$__var" '%s' "$(jq -c --argjson ex "$gexcl" '[.SecurityGroups[]?
    | select(.GroupName != "default")
    | select(.GroupId as $g | ($ex | index($g)) | not)
    | select((.GroupName | startswith("ElasticMapReduce-")) or any((.Tags // [])[]; .Key | startswith("aws:elasticmapreduce:")))
    | {id: .GroupId, name: .GroupName}]' <<<"$graw")"
}
