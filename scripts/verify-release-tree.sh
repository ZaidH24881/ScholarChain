#!/usr/bin/env bash
# scripts/verify-release-tree.sh: the release-tree and approval-record check of deploy.sh and
# rollback.sh, on its own (B16-1, human rulings Q1 and Q2 (2), P13-R3).
#
# Owner (author): infra-engineer. Executors (docs/agents.md): deploy-engineer and infra-engineer,
# with --env. Read-only: it runs read-only git commands only (rev-parse, cat-file, ls-tree,
# ls-files, diff, diff-tree, rev-list, show), makes no AWS call, does not read the plan file
# (the plan sha256 comes from the plan summary), and has no CLAUDECODE refusal.
#
# It calls sc_verify_release_tree in scripts/lib/common.sh, the same function deploy.sh and
# rollback.sh call before they apply, so the agent-side pre-deploy check is identical to the
# script's by construction:
#   - the tree has no modified or untracked file outside docs/agent-runs/;
#   - releases/approvals/<env>-<plan-sha12>.md is committed at HEAD and unmodified;
#   - HEAD is --source-sha, or a descendant whose every later commit and net diff touch only
#     docs/agent-runs/ and exactly that approval record;
#   - the record holds plan_sha256 (= --plan-sha256), env, account (12 digits), region
#     (us-east-2), source_git_sha (= --source-sha), approved_by, and approved_utc (ISO-8601).
# What it cannot check without the plan file (deploy.sh and rollback.sh check it): the plan's
# own sha256, source_git_clean, account, Region, and contents.
#
# Markers: STEP args, STEP tools, STEP release-tree (START | OK | FAIL <reason>); RESULT lines.
# Exit codes (sc_verify_release_tree, sc_fail, and sc_on_err in scripts/lib/common.sh):
#   0  pass;
#   1  failure during execution: a git command that fails (git rev-list, git diff-tree, git diff),
#      or any unexpected error caught by the ERR trap, which always exits 1 (P13-3-2);
#   2  usage error: an unknown argument or a missing value, a missing --env, --source-sha, or
#      --plan-sha256, a --source-sha that is not 40 lower-case hex, or a --plan-sha256 that is not
#      64 lower-case hex;
#   3  missing prerequisite: git or awk not found;
#   4  refused: an environment that is not approved; the planned commit is not in this repository;
#      a modified or untracked file outside docs/agent-runs/; the approval record missing,
#      untracked, not committed at HEAD, or modified; HEAD neither the planned commit nor a
#      descendant whose commits and net diff touch only docs/agent-runs/ and that record; more
#      than 200 commits after the planned commit; or a record line missing, duplicated, or not
#      matching (plan_sha256, env, account, region, source_git_sha, approved_by, approved_utc)
#   (P13-3-4).

set -Eeuo pipefail
IFS=$'\n\t'

SC_SCRIPT=verify-release-tree
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"

usage() {
  cat <<'EOF'
Usage: scripts/verify-release-tree.sh --env <name> --source-sha <40-hex> --plan-sha256 <64-hex>

Required:
  --env <name>             approved environment (dev)
  --source-sha <40-hex>    the plan's source_git_sha (plan summary: "git sha")
  --plan-sha256 <64-hex>   the plan file's sha256 (plan summary: plan_file_sha256=)

Read-only git check of the release-tree rule and the approval record that deploy.sh and
rollback.sh enforce. No AWS call; the plan file is not read.
Exit codes: 0 pass, 1 failure during execution, 2 usage, 3 missing prerequisite, 4 refused.
EOF
}

ENV_NAME=""
SOURCE_SHA=""
PLAN_SHA=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)         [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_NAME="$2"; shift 2 ;;
    --source-sha)  [[ $# -ge 2 ]] || { usage >&2; exit 2; }; SOURCE_SHA="$2"; shift 2 ;;
    --plan-sha256) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; PLAN_SHA="$2"; shift 2 ;;
    -h|--help)     usage; exit 0 ;;
    *)             usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init

sc_step args
sc_check_env "$ENV_NAME"
if [[ -z "$SOURCE_SHA" || -z "$PLAN_SHA" ]]; then
  usage >&2
  sc_fail "--source-sha and --plan-sha256 are required" 2
fi

sc_step tools
sc_require_tools git awk

sc_step release-tree
sc_verify_release_tree "$ENV_NAME" "$SOURCE_SHA" "$PLAN_SHA"
HEAD_SHA=""
sc_git_sha HEAD_SHA
sc_step_done
sc_result "release tree OK: env=$ENV_NAME head=$HEAD_SHA source_git_sha=$SOURCE_SHA plan_sha256=$PLAN_SHA approval_record=$SC_APPROVAL_RECORD account=$SC_APPROVAL_ACCOUNT approved_by=$SC_APPROVAL_BY approved_utc=$SC_APPROVAL_UTC"
