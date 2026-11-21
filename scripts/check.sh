#!/usr/bin/env bash
# scripts/check.sh: full non-cloud validation of the repository (carry-forward B05-10).
#
# Owner (author): infra-engineer. Executors (docs/agents.md): * (every agent and the
# orchestrator; no --env required; --env dev is accepted). Local build and test only, so it has no
# CLAUDECODE refusal (P12-R7 as clarified by human-rulings-02 item 1): it changes no AWS state and
# spends no money. No AWS call and no AWS credentials: terraform init uses -backend=false; its only
# network use is the public Terraform registry, when the providers are not cached yet.
#
# Agent-safe by construction:
#   - it runs from the repository root (sc_init) in the foreground, and starts at most one JVM:
#     the single "sbt -batch check" below (the standing practice; nothing else here is a JVM);
#   - it executes no other file under scripts/ (bash -n and shellcheck only read them); the only
#     other program file it runs is the control-plane validator .claude/hooks/validate-agent-files.sh;
#   - standing practice (CLAUDE.md, Definition of done): only the orchestrator runs the full
#     sbt check, one sbt process at a time. Other agents run "scripts/check.sh --skip-sbt".
#
# Checks (every check runs; the script exits non-zero when any fails; each has its own
# STEP <name> START and STEP <name> OK | FAIL marker):
#   sbt-check            sbt -batch check (the repository definition of done; JDK 17 only)
#   terraform-fmt        terraform fmt -check -recursive infra/terraform
#   terraform-init       terraform -chdir=infra/terraform init -backend=false -input=false
#   terraform-validate   terraform -chdir=infra/terraform validate
#   bash-syntax:<file>   bash -n on every scripts/**/*.sh
#   shell-lint           the shellcheck -x lint on every scripts/**/*.sh
#   agent-files          bash .claude/hooks/validate-agent-files.sh
#
# Options: --skip-sbt skips sbt check (for a quick infrastructure-only pass; the result says so).

set -Eeuo pipefail
IFS=$'\n\t'

SC_SCRIPT=check
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"

usage() {
  cat <<'EOF'
Usage: scripts/check.sh [--env <name>] [--skip-sbt]

Options:
  --env <name>   approved environment (dev); accepted for uniformity, nothing is environment-specific
  --skip-sbt     skip sbt check (the result is then marked partial)
  -h, --help     this help

Full non-cloud validation. Makes no AWS call. Runs under agents and the orchestrator; by standing
practice only the orchestrator runs it without --skip-sbt (one sbt process at a time).
Markers: STEP <name> START | STEP <name> OK | STEP <name> FAIL <reason>; RESULT lines.
EOF
}

ENV_NAME=""
SKIP_SBT=false
while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)      [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_NAME="$2"; shift 2 ;;
    --skip-sbt) SKIP_SBT=true; shift ;;
    -h|--help)  usage; exit 0 ;;
    *)          usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init

sc_step args
if [[ -n "$ENV_NAME" ]]; then
  sc_check_env "$ENV_NAME"
fi

sc_step tools
sc_require_tools terraform shellcheck bash find
if [[ "$SKIP_SBT" != true ]]; then
  sc_require_tools sbt
fi
sc_step_done

FAILED=()
# check <name> <command...>: run one check, stream its output, and record a failure.
check() {
  local name="$1" rc
  shift
  printf 'STEP %s START\n' "$name"
  sc_cmd_line "$@"
  if "$@" 2>&1; then rc=0; else rc=$?; fi
  if [[ "$rc" -eq 0 ]]; then
    printf 'STEP %s OK\n' "$name"
  else
    printf 'EVIDENCE %s exited %s (output above)\n' "$1" "$rc" >&2
    printf 'STEP %s FAIL exit %s\n' "$name" "$rc" >&2
    FAILED+=("$name")
  fi
}

if [[ "$SKIP_SBT" == true ]]; then
  sc_warn "sbt check skipped (--skip-sbt): this is not a full check"
else
  check sbt-check sbt -batch check
fi
check terraform-fmt terraform fmt -check -recursive "$SC_TF_DIR"
check terraform-init terraform -chdir="$SC_TF_DIR" init -backend=false -input=false -lockfile=readonly
check terraform-validate terraform -chdir="$SC_TF_DIR" validate

SCRIPTS=()
while IFS= read -r f; do
  SCRIPTS+=("$f")
done < <(find scripts -type f -name '*.sh' | LC_ALL=C sort)
if [[ "${#SCRIPTS[@]}" -eq 0 ]]; then
  printf 'STEP bash-syntax FAIL no scripts found\n' >&2
  FAILED+=(bash-syntax)
else
  for f in "${SCRIPTS[@]}"; do
    check "bash-syntax:$f" bash -n "$f"
  done
  check shell-lint shellcheck -x "${SCRIPTS[@]}"
fi
check agent-files bash .claude/hooks/validate-agent-files.sh

sc_step result
if [[ "${#FAILED[@]}" -gt 0 ]]; then
  sc_fail "failed checks: ${FAILED[*]}"
fi
sc_step_done
sc_result "all checks passed$(if [[ "$SKIP_SBT" == true ]]; then printf ' (sbt check skipped)'; fi)"
