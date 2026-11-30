#!/usr/bin/env bash
# scripts/release-manifest.sh: write the ScholarChain release manifest (P17-R6) from committed files.
#
# Owner (author): infra-engineer. Executors: NONE. This script is NOT in the script-authority table
# of docs/agents.md, so no tool call may run it in any form (including --help and --dry-run); only
# the human runs it, in a terminal outside Claude Code. It refuses to run when CLAUDECODE is set, in
# every mode, like the other human-only scripts. (Carry-forward for factory-engineer: an explicit
# row "scripts/release-manifest.sh none no" would document this; it changes no decision.)
#
# Local only: no AWS call, no network call, no docker, no sbt, no terraform, no credentials. It reads
# only files committed at HEAD (the tree must be clean) plus the check log given on the command line,
# and it never reads Terraform state, plan files, .env files, or secrets.
#
# Inputs:
#   --commit <40-hex>     must equal git rev-parse HEAD; the tree must be clean (git status
#                         --porcelain --untracked-files=all prints nothing, except the two output
#                         files of an earlier run of this script), else exit 4
#   --check-log <path>    the human's clean-clone "sbt clean check" log (final check C1). The sbt
#                         test summary lines ("Passed: Total N, Failed N, Errors N, Passed N[, Skipped
#                         N][, Ignored N][, Canceled N][, Pending N]", also "Failed:" and "Error:")
#                         are summed over all lines (one per aggregated test task). Exit 4 when no
#                         summary line is found, when Failed or Errors is not 0, or when the log has
#                         no "[success]" line. A log inside the repository must be committed (clean
#                         tree); keep it under ~/scholarchain-runs/phase-17/ otherwise.
#   --out-dir <dir>       default releases (relative paths are relative to the repository root;
#                         the directory must exist)
#   --plan-summary <path> optional: a committed plan summary (for example
#                         docs/agent-runs/phase-17/plan-summary-04.txt); its plan_file_sha256,
#                         plan_normalized_digest, and add/change/destroy counts are recorded
#   --dry-run             check the arguments and print every file it would read and write; write
#                         nothing (no Git or content checks)
#   -h, --help            usage
#
# Read (committed files only):
#   - final deployments 01 to 03 (03 is the final):
#       releases/deployments/dev-20261124T025700Z-1bcef4f79814.json   (01)
#       releases/deployments/dev-20261124T080114Z-28185d37c89b.json   (02)
#       releases/deployments/dev-20261124T095237Z-8ba39db96a7c.json   (03, final)
#     image digests, image tag, per-service digests, plan file sha256, normalized digest, approval;
#     every other releases/deployments/*.json is listed as history with the same fields (null when a
#     record does not have one); the sibling .md report's sha256 when it exists
#   - releases/approvals/dev-*.md: sha256 of each, and its kind (plan, load, pipeline, experiment)
#   - datasets/dataset-manifest.yaml: manifest_version and sha256; per source: key, name,
#     snapshot_date, integrity sha256, published checksum (and algorithm), samples (path, sha256)
#   - releases/load-runs/*.json (the load run run-038f46c4fec96549c8eff2ff2e90d2d7 is required) and
#     releases/pipeline-runs/*.json (the EMR runs), with status
#   - prompts/** (every committed file except .gitkeep): path, sha256, version field (JSON:
#     version, schema_version, or $id; Markdown: the first "version:" line), version in the name
#   - model IDs, each checked against its source (exit 4 naming the value when it is missing or
#     differs from the expected value of P17-R6):
#       synthesis and verification model: infra/terraform/variables.tf (synthesis_model_id,
#         verification_model_id defaults), also present in modules/rag/src/main/resources/
#         scholarchain-rag.conf (model-id)
#       embedding model: infra/terraform/variables.tf (embedding_model_id default), also present in
#         scholarchain-rag.conf and prompts/embedding/embedding-model-spec-v1.md
#       embedding model version: infra/terraform/environments/dev.tfvars (embedding_model_version)
#   - evidence/*/SHA256SUMS: sha256 of each, line count, and whether "shasum -a 256 -c" verifies it
#     inside its directory (a failure is recorded and printed as WARN; it does not stop the run)
#   - deliverables: README.md, docs/*.md except docs/agents.md, reports/final-report.md,
#     experiments/results/summary.md, evaluation.md, evaluation-summary.md (sha256 each; a missing
#     named file is refused, exit 4); constitutional: docs/agents.md, CLAUDE.md,
#     .claude/settings.json, .mcp.json
#
# Write: <out-dir>/release-manifest.json (jq -S, sorted keys, schema_version 1, generated_utc) and
# <out-dir>/release-manifest.md (a Markdown rendering of the same JSON). The sha256 of both is printed
# (RESULT lines). Two runs with the same commit and check log give the same content except
# generated_utc. Ownership carry-forward: releases/release-manifest.* is script-written and should be
# "generated" (factory-engineer, CF-2), like the JSON release records.
#
# Markers: STEP <name> START | STEP <name> OK | STEP <name> FAIL <reason>; WARN, RESULT, DRY-RUN.
# Exit codes: 0 OK; 1 failure (unexpected error); 2 usage; 3 missing prerequisite; 4 refused (CLAUDECODE,
# commit is not HEAD, dirty tree, check log without totals or with failures, missing input, model ID
# not found or different).

set -Eeuo pipefail
IFS=$'\n\t'

if [[ -n "${CLAUDECODE+x}" ]]; then
  printf 'STEP guard START\n'
  printf 'STEP guard FAIL CLAUDECODE is set: release-manifest.sh is human-only (not in the script-authority table) and refuses agent-invoked runs in every mode, including --dry-run and --help\n' >&2
  exit 4
fi

export LC_ALL=C

readonly SCHEMA_VERSION=1
readonly LOAD_RUN_ID=run-038f46c4fec96549c8eff2ff2e90d2d7
readonly -a FINAL_DEPLOYS=(
  "01|releases/deployments/dev-20261124T025700Z-1bcef4f79814.json"
  "02|releases/deployments/dev-20261124T080114Z-28185d37c89b.json"
  "03|releases/deployments/dev-20261124T095237Z-8ba39db96a7c.json"
)
readonly FINAL_LABEL=03
# Expected model values (P17-R6). Each is checked against its source file below; never used unchecked.
readonly EXPECT_SYNTHESIS_MODEL=claude-haiku-5-5
readonly EXPECT_EMBEDDING_MODEL=voyage-4-lite
readonly EXPECT_EMBEDDING_VERSION=ems1-8904872500bf63ee
readonly TF_VARIABLES=infra/terraform/variables.tf
readonly TF_DEV_VARS=infra/terraform/environments/dev.tfvars
readonly RAG_CONF=modules/rag/src/main/resources/scholarchain-rag.conf
readonly EMBED_SPEC=prompts/embedding/embedding-model-spec-v1.md
readonly DATASET_MANIFEST=datasets/dataset-manifest.yaml
readonly -a NAMED_DELIVERABLES=(
  README.md
  reports/final-report.md
  experiments/results/summary.md
  experiments/results/evaluation.md
  experiments/results/evaluation-summary.md
)
readonly -a CONSTITUTIONAL=(docs/agents.md CLAUDE.md .claude/settings.json .mcp.json)

CUR_STEP=init
step() { CUR_STEP="$1"; printf 'STEP %s START\n' "$1"; }
step_ok() { printf 'STEP %s OK%s\n' "$CUR_STEP" "${1:+ $1}"; }
fail() { printf 'STEP %s FAIL %s\n' "$CUR_STEP" "$1" >&2; exit "${2:-1}"; }
warn() { printf 'WARN %s\n' "$1" >&2; }
on_err() {
  local rc=$?
  printf 'STEP %s FAIL unexpected error (exit %s, line %s)\n' "$CUR_STEP" "$rc" "${BASH_LINENO[0]}" >&2
  exit 1
}
trap on_err ERR

usage() {
  cat <<'EOF'
Usage: scripts/release-manifest.sh --commit <40-hex> --check-log <path> [--out-dir <dir>]
                                   [--plan-summary <path>] [--dry-run]

Required:
  --commit <40-hex>       the release commit; must equal git rev-parse HEAD, with a clean tree
  --check-log <path>      the clean-clone "sbt clean check" log (final check C1)

Options:
  --out-dir <dir>         output directory (default releases; relative to the repository root)
  --plan-summary <path>   a committed plan summary to record (for example plan-summary-04.txt)
  --dry-run               print what would be read and written; write nothing
  -h, --help              this help

Human-only: not in the script-authority table; refuses to run when CLAUDECODE is set (every mode).
Local only: no AWS, network, docker, sbt, or terraform. Writes <out-dir>/release-manifest.json and
<out-dir>/release-manifest.md and prints their sha256.
Markers: STEP <name> START | OK | FAIL <reason>; WARN, RESULT, DRY-RUN.
Exit codes: 0 OK, 1 failure, 2 usage, 3 missing prerequisite, 4 refused.
EOF
}

COMMIT=""
CHECK_LOG=""
OUT_DIR=releases
PLAN_SUMMARY=""
DRY_RUN=false
while [[ $# -gt 0 ]]; do
  case "$1" in
    --commit)       [[ $# -ge 2 ]] || { usage >&2; exit 2; }; COMMIT="$2"; shift 2 ;;
    --check-log)    [[ $# -ge 2 ]] || { usage >&2; exit 2; }; CHECK_LOG="$2"; shift 2 ;;
    --out-dir)      [[ $# -ge 2 ]] || { usage >&2; exit 2; }; OUT_DIR="$2"; shift 2 ;;
    --plan-summary) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; PLAN_SUMMARY="$2"; shift 2 ;;
    --dry-run)      DRY_RUN=true; shift ;;
    -h|--help)      usage; exit 0 ;;
    *)              usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

step tools
for t in git jq shasum awk sed grep sort wc tr date; do
  command -v "$t" >/dev/null 2>&1 || fail "missing tool: $t" 3
done
step_ok

step args
if [[ "$DRY_RUN" != true ]]; then
  [[ -n "$COMMIT" ]] || { usage >&2; fail "--commit is required" 2; }
  [[ -n "$CHECK_LOG" ]] || { usage >&2; fail "--check-log is required" 2; }
fi
if [[ -n "$COMMIT" && ! "$COMMIT" =~ ^[0-9a-f]{40}$ ]]; then
  fail "--commit must be a full 40-character lower-case Git SHA" 2
fi
# The check log is resolved against the caller's directory, before the script changes directory.
CHECK_LOG_ABS=""
if [[ -n "$CHECK_LOG" ]]; then
  [[ -f "$CHECK_LOG" && -r "$CHECK_LOG" ]] || fail "--check-log $CHECK_LOG is not a readable file" 2
  CHECK_LOG_ABS="$(cd "$(dirname -- "$CHECK_LOG")" && pwd -P)/$(basename -- "$CHECK_LOG")"
fi
SCRIPT_DIR="$(cd "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
ROOT="$(cd "$SCRIPT_DIR/.." && pwd -P)"
cd "$ROOT"
TOP="$(git rev-parse --show-toplevel)"
[[ "$(cd "$TOP" && pwd -P)" == "$ROOT" ]] || fail "the repository root $TOP is not the parent of scripts/" 1
[[ -d "$OUT_DIR" ]] || fail "--out-dir $OUT_DIR does not exist" 2
OUT_ABS="$(cd "$OUT_DIR" && pwd -P)"
if [[ "$OUT_ABS" == "$ROOT" ]]; then OUT_REL="."; elif [[ "$OUT_ABS" == "$ROOT"/* ]]; then OUT_REL="${OUT_ABS#"$ROOT"/}"; else OUT_REL=""; fi
OUT_JSON="$OUT_ABS/release-manifest.json"
OUT_MD="$OUT_ABS/release-manifest.md"
if [[ -n "$PLAN_SUMMARY" && ! -f "$PLAN_SUMMARY" ]]; then
  fail "--plan-summary $PLAN_SUMMARY does not exist (relative to the repository root)" 2
fi
step_ok

# display <absolute path>: the path relative to the repository, or with $HOME shown as ~.
display() {
  local p="$1"
  # A literal ~ is printed on purpose (no user name in the manifest).
  if [[ "$p" == "$ROOT"/* ]]; then printf '%s' "${p#"$ROOT"/}"
  elif [[ -n "${HOME:-}" && "$p" == "$HOME"/* ]]; then printf '%s/%s' '~' "${p#"$HOME"/}"
  else printf '%s' "$p"; fi
}
sha256() { shasum -a 256 -- "$1" | awk '{print $1}'; }
tracked() { git ls-files --error-unmatch -- "$1" >/dev/null 2>&1; }
# require_committed <path> <what>: refuse (exit 4) unless <path> is a file committed in the repository.
require_committed() {
  if [[ ! -f "$1" ]] || ! tracked "$1"; then fail "$2 $1 is missing or not committed" 4; fi
}

if [[ "$DRY_RUN" == true ]]; then
  step dry-run
  printf 'DRY-RUN would check: commit == git rev-parse HEAD (%s) and a clean tree\n' "$(git rev-parse HEAD)"
  printf 'DRY-RUN would read check log: %s\n' "${CHECK_LOG_ABS:+$(display "$CHECK_LOG_ABS")}"
  for e in "${FINAL_DEPLOYS[@]}"; do printf 'DRY-RUN would read final deployment %s: %s\n' "${e%%|*}" "${e#*|}"; done
  git ls-files -- 'releases/deployments/*.json' | while IFS= read -r f; do printf 'DRY-RUN would read deployment record: %s\n' "$f"; done
  git ls-files -- 'releases/approvals/dev-*.md' | while IFS= read -r f; do printf 'DRY-RUN would hash approval record: %s\n' "$f"; done
  printf 'DRY-RUN would read dataset manifest: %s\n' "$DATASET_MANIFEST"
  git ls-files -- 'releases/load-runs/*.json' 'releases/pipeline-runs/*.json' | while IFS= read -r f; do printf 'DRY-RUN would read run record: %s\n' "$f"; done
  git ls-files -- prompts | grep -v '/\.gitkeep$' | while IFS= read -r f; do printf 'DRY-RUN would hash prompt or schema: %s\n' "$f"; done
  printf 'DRY-RUN would read model sources: %s %s %s %s\n' "$TF_VARIABLES" "$TF_DEV_VARS" "$RAG_CONF" "$EMBED_SPEC"
  git ls-files -- 'evidence/*/SHA256SUMS' | while IFS= read -r f; do printf 'DRY-RUN would verify evidence list: %s\n' "$f"; done
  for f in "${NAMED_DELIVERABLES[@]}" "${CONSTITUTIONAL[@]}"; do printf 'DRY-RUN would hash deliverable: %s\n' "$f"; done
  git ls-files -- 'docs/*.md' | grep -E '^docs/[^/]+\.md$' | grep -v '^docs/agents\.md$' | while IFS= read -r f; do printf 'DRY-RUN would hash deliverable: %s\n' "$f"; done
  if [[ -n "$PLAN_SUMMARY" ]]; then printf 'DRY-RUN would read plan summary: %s\n' "$PLAN_SUMMARY"; fi
  printf 'DRY-RUN would write: %s\n' "$(display "$OUT_JSON")"
  printf 'DRY-RUN would write: %s\n' "$(display "$OUT_MD")"
  step_ok "nothing written"
  exit 0
fi

TMP="$(mktemp -d "${TMPDIR:-/tmp}/release-manifest.XXXXXX")"
trap 'rm -rf -- "$TMP"' EXIT

step tree
HEAD_SHA="$(git rev-parse HEAD)"
[[ "$HEAD_SHA" == "$COMMIT" ]] || fail "--commit $COMMIT is not HEAD ($HEAD_SHA)" 4
DIRTY="$(git status --porcelain --untracked-files=all)"
if [[ -n "$OUT_REL" ]]; then
  if [[ "$OUT_REL" == "." ]]; then own_json=release-manifest.json; own_md=release-manifest.md
  else own_json="$OUT_REL/release-manifest.json"; own_md="$OUT_REL/release-manifest.md"; fi
  DIRTY="$(printf '%s\n' "$DIRTY" | grep -v -x -F -e "?? $own_json" -e " M $own_json" -e "?? $own_md" -e " M $own_md" || true)"
fi
if [[ -n "$DIRTY" ]]; then
  printf '%s\n' "$DIRTY" >&2
  fail "the tree is not clean (above); commit or remove these changes (the check log too, if it is inside the repository)" 4
fi
step_ok "head=$HEAD_SHA clean=true"

step check-log
CLEAN_LOG="$TMP/check-log.txt"
# Portability (BSD and GNU): every sed and grep pattern is given with -e, and "--" comes only after
# all options. BSD sed and grep stop option parsing at the first operand, so a "--" placed after a
# pattern operand is read as a file named "--". $'...' turns \x1b into the real ESC byte, because
# BSD sed does not interpret \x escapes itself.
sed -e $'s/\x1b\\[[0-9;]*[A-Za-z]//g' -- "$CHECK_LOG_ABS" | tr -d '\r' >"$CLEAN_LOG"
SUMMARY_LINES="$TMP/summary-lines.txt"
grep -E -e '(Passed|Failed|Error): Total [0-9]+' -- "$CLEAN_LOG" >"$SUMMARY_LINES" || true
N_SUMMARY="$(grep -c -e . -- "$SUMMARY_LINES" || true)"
[[ "$N_SUMMARY" -gt 0 ]] || fail "no sbt test summary line (Passed: Total N, ...) in $(display "$CHECK_LOG_ABS")" 4
TOTALS="$(awk '
  {
    line = $0
    sub(/^.*(Passed|Failed|Error): /, "", line)
    n = split(line, parts, /, */)
    for (i = 1; i <= n; i++) {
      if (split(parts[i], kv, / +/) == 2 && kv[2] ~ /^[0-9]+$/) { sum[kv[1]] += kv[2] }
    }
  }
  END {
    printf "%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\n", sum["Total"], sum["Passed"], sum["Failed"], sum["Errors"], sum["Skipped"], sum["Ignored"], sum["Canceled"], sum["Pending"]
  }' "$SUMMARY_LINES")"
IFS=$'\t' read -r T_TOTAL T_PASSED T_FAILED T_ERRORS T_SKIPPED T_IGNORED T_CANCELED T_PENDING <<<"$TOTALS"
N_SUCCESS="$(grep -c -e '^\[success\]' -- "$CLEAN_LOG" || true)"
N_ERROR_LINES="$(grep -c -e '^\[error\]' -- "$CLEAN_LOG" || true)"
[[ "$T_TOTAL" -gt 0 ]] || fail "the test total is 0 in $(display "$CHECK_LOG_ABS")" 4
[[ "$T_FAILED" -eq 0 && "$T_ERRORS" -eq 0 ]] || fail "the check log reports failed=$T_FAILED errors=$T_ERRORS" 4
[[ "$N_SUCCESS" -gt 0 ]] || fail "the check log has no [success] line" 4
if [[ "$N_ERROR_LINES" -gt 0 ]]; then warn "the check log has $N_ERROR_LINES [error] line(s); recorded as error_lines"; fi
jq -n -S --arg log "$(display "$CHECK_LOG_ABS")" --arg sha "$(sha256 "$CHECK_LOG_ABS")" \
  --rawfile lines "$SUMMARY_LINES" \
  --argjson total "$T_TOTAL" --argjson passed "$T_PASSED" --argjson failed "$T_FAILED" \
  --argjson errors "$T_ERRORS" --argjson skipped "$T_SKIPPED" --argjson ignored "$T_IGNORED" \
  --argjson canceled "$T_CANCELED" --argjson pending "$T_PENDING" \
  --argjson success "$N_SUCCESS" --argjson errlines "$N_ERROR_LINES" \
  '{check_log: $log, check_log_sha256: $sha, total: $total, passed: $passed, failed: $failed,
    errors: $errors, skipped: $skipped, ignored: $ignored, canceled: $canceled, pending: $pending,
    success_lines: $success, error_lines: $errlines,
    summary_lines: ($lines | split("\n") | map(select(length > 0) | sub("^\\s+"; "")))}' >"$TMP/tests.json"
step_ok "total=$T_TOTAL passed=$T_PASSED failed=$T_FAILED errors=$T_ERRORS skipped=$T_SKIPPED ignored=$T_IGNORED"

# deploy_json <record> <label>: one deployment record as a JSON object (null for missing fields).
deploy_json() {
  local f="$1" label="$2" report="${1%.json}.md" rep="" rep_sha="" appr appr_sha=""
  if [[ -f "$report" ]] && tracked "$report"; then rep="$report"; rep_sha="$(sha256 "$report")"; fi
  appr="$(jq -r 'try (.approval.record // "") catch ""' "$f")"
  if [[ -n "$appr" && -f "$appr" ]] && tracked "$appr"; then appr_sha="$(sha256 "$appr")"; fi
  jq -S --arg path "$f" --arg sha "$(sha256 "$f")" --arg label "$label" --arg rep "$rep" \
    --arg rep_sha "$rep_sha" --arg appr_sha "$appr_sha" '
    def g(f): try (f // null) catch null;
    def nz(s): if s == "" then null else s end;
    {
      label: nz($label), record: $path, record_sha256: $sha, report: nz($rep), report_sha256: nz($rep_sha),
      kind: g(.kind), schema_version: g(.schema_version), env: g(.env), account: g(.account),
      region: g(.region), source_git_sha: g(.source_git_sha), start_utc: g(.start_utc),
      end_utc: g(.end_utc),
      image: {repository_uri: g(.image.repository_uri), tag: g(.image.tag),
              pushed_digest: g(.image.pushed_digest),
              running_digest_verified: g(.image.running_digest_verified)},
      services: ([g(.ecs.services[]?)] | map(select(. != null) | {key: g(.key), service: g(.service),
                  image_tag: g(.image_tag), running_digest_verified: g(.running_digest_verified),
                  task_definition_revision: g(.task_definition_revision)}) | sort_by(.key)),
      plan: {file: (g(.plan.file) | if . == null then null else (tostring | split("/") | last) end),
             file_sha256: g(.plan.file_sha256), normalized_digest: g(.plan.normalized_digest)},
      approval: {record: g(.approval.record), record_sha256: nz($appr_sha),
                 approved_by: g(.approval.approved_by), approved_utc: g(.approval.approved_utc)},
      # Bind both values from the record first: inside a pipe, "." is no longer the record (P17-1-1).
      # null (rendered NOT RECORDED) unless the record path is a string and the plan sha256 is 64 hex.
      approval_matches_plan: (g(.approval.record) as $rec | g(.plan.file_sha256) as $psha
        | if ($rec | type) != "string" or ($psha | type) != "string"
             or ($psha | test("^[0-9a-f]{64}$") | not) then null
          else ($rec | endswith("-" + ($psha | .[0:12]) + ".md")) end),
      data_run_id: g(.data.run_id)
    }' "$f"
}

step deployments
: >"$TMP/final.jsonl"
for e in "${FINAL_DEPLOYS[@]}"; do
  label="${e%%|*}"; f="${e#*|}"
  require_committed "$f" "final deployment $label record"
  deploy_json "$f" "$label" >>"$TMP/final.jsonl"
done
jq -s 'sort_by(.label)' "$TMP/final.jsonl" >"$TMP/final.json"
MISSING="$(jq -r '.[] | select(.image.pushed_digest == null or .plan.file_sha256 == null or .approval.record_sha256 == null) | .record' "$TMP/final.json")"
[[ -z "$MISSING" ]] || fail "a final deployment record lacks an image digest, plan sha256, or committed approval record: $MISSING" 4
: >"$TMP/history.jsonl"
while IFS= read -r f; do
  skip=false
  for e in "${FINAL_DEPLOYS[@]}"; do [[ "$f" == "${e#*|}" ]] && skip=true; done
  if [[ "$skip" == false ]]; then deploy_json "$f" "" >>"$TMP/history.jsonl"; fi
done < <(git ls-files -- 'releases/deployments/*.json' | sort)
jq -s 'sort_by(.record)' "$TMP/history.jsonl" >"$TMP/history.json"
ENV_JSON="$(jq -S --arg src "${FINAL_DEPLOYS[2]#*|}" '{env: .env, account: .account, region: .region, api_endpoint: (.api_endpoint // null), source: $src}' "${FINAL_DEPLOYS[2]#*|}")"
step_ok "final=$(jq length "$TMP/final.json") history=$(jq length "$TMP/history.json")"

step approvals
: >"$TMP/approvals.tsv"
while IFS= read -r f; do
  b="${f##*/}"
  if [[ "$b" =~ ^dev-[0-9a-f]{12}\.md$ ]]; then kind=plan
  elif [[ "$b" == dev-load-* ]]; then kind=load
  elif [[ "$b" == dev-pipeline-* ]]; then kind=pipeline
  elif [[ "$b" == dev-experiment-* ]]; then kind=experiment
  else kind=other; fi
  printf '%s\t%s\t%s\n' "$f" "$(sha256 "$f")" "$kind" >>"$TMP/approvals.tsv"
done < <(git ls-files -- 'releases/approvals/dev-*.md' | sort)
jq -R -s 'split("\n") | map(select(length > 0) | split("\t") | {path: .[0], sha256: .[1], kind: .[2]}) | sort_by(.path)' \
  "$TMP/approvals.tsv" >"$TMP/approvals.json"
step_ok "approvals=$(jq length "$TMP/approvals.json")"

step datasets
require_committed "$DATASET_MANIFEST" "dataset manifest"
awk '
  function unq(s) { sub(/^[^:]*:[ ]*/, "", s); sub(/[ ]+#.*$/, "", s); gsub(/^"|"$/, "", s); return s }
  /^[A-Za-z_]+:/ {
    top = $0; sub(/:.*/, "", top)
    if (top == "manifest_version") { print "_manifest\tmanifest_version\t" unq($0) }
    src = ""; next
  }
  top != "datasets" { next }
  /^  [a-z_]+:[ ]*$/ { src = $1; sub(/:$/, "", src); blk = ""; sb = ""; print src "\tkey\t" src; next }
  src == "" { next }
  /^    [a-z_]+:/ { blk = $1; sub(/:.*/, "", blk); sb = ""; if (blk == "name") { print src "\tname\t" unq($0) }; next }
  blk == "snapshot" && /^      snapshot_date:/ { print src "\tsnapshot_date\t" unq($0); next }
  blk == "integrity" && /^      [a-z_]+:/ {
    k = $1; sub(/:.*/, "", k); sb = k
    if (k == "sha256") { print src "\tsha256\t" unq($0) }
    else if (k == "published_checksum" && $0 !~ /:[ ]*$/) { print src "\tpublished_checksum\t" unq($0) }
    next
  }
  blk == "integrity" && sb == "published_checksum" && /^        algorithm:/ { print src "\tpublished_checksum_algorithm\t" unq($0); next }
  blk == "integrity" && sb == "published_checksum" && /^        value:/ { print src "\tpublished_checksum\t" unq($0); next }
  blk == "samples" && /^      - path:/ { print src "\tsample_path\t" unq($0); next }
  blk == "samples" && /^        sha256:/ { print src "\tsample_sha256\t" unq($0); next }
' "$DATASET_MANIFEST" >"$TMP/datasets.tsv"
jq -R -s -S --arg path "$DATASET_MANIFEST" --arg sha "$(sha256 "$DATASET_MANIFEST")" '
  (split("\n") | map(select(length > 0) | split("\t"))) as $rows
  | def one($r; $f): ([$r[] | select(.[1] == $f) | .[2]] | first);
  {
    manifest: $path, manifest_sha256: $sha,
    manifest_version: one([$rows[] | select(.[0] == "_manifest")]; "manifest_version"),
    sources: ([$rows[] | select(.[0] != "_manifest") | .[0]] | unique | map(. as $s
      | [$rows[] | select(.[0] == $s)] as $r
      | {key: $s, name: one($r; "name"), snapshot_date: one($r; "snapshot_date"),
         sha256: one($r; "sha256"), published_checksum: one($r; "published_checksum"),
         published_checksum_algorithm: one($r; "published_checksum_algorithm"),
         samples: (reduce ($r[] | select(.[1] == "sample_path" or .[1] == "sample_sha256")) as $x ([];
           if $x[1] == "sample_path" then . + [{path: $x[2], sha256: null}]
           elif length > 0 then .[length - 1].sha256 = $x[2] else . end) | sort_by(.path))}))
  }' "$TMP/datasets.tsv" >"$TMP/datasets.json"
[[ "$(jq '.sources | length' "$TMP/datasets.json")" -gt 0 ]] || fail "no dataset source found in $DATASET_MANIFEST" 4
step_ok "sources=$(jq -r '[.sources[].key] | join(",")' "$TMP/datasets.json")"

step runs
LOAD_MAIN="releases/load-runs/dev-$LOAD_RUN_ID.json"
require_committed "$LOAD_MAIN" "load run record"
: >"$TMP/load.jsonl"
while IFS= read -r f; do
  jq -S --arg path "$f" --arg sha "$(sha256 "$f")" '
    def g(f): try (f // null) catch null;
    {record: $path, record_sha256: $sha, schema_version: g(.schema_version), run_id: g(.run_id),
     status: (g(.status) // g(.result.result_status)), start_utc: g(.start_utc), end_utc: g(.end_utc),
     stores: ([g(.result.stores[]?)] | map(select(. != null) | {store: g(.store), status: g(.status),
              loaded: g(.loaded), expected: g(.expected), rejected: g(.rejected)}) | sort_by(.store))}' "$f" >>"$TMP/load.jsonl"
done < <(git ls-files -- 'releases/load-runs/*.json' | sort)
jq -s 'sort_by(.record)' "$TMP/load.jsonl" >"$TMP/load.json"
: >"$TMP/pipeline.jsonl"
while IFS= read -r f; do
  jq -S --arg path "$f" --arg sha "$(sha256 "$f")" '
    def g(f): try (f // null) catch null;
    {record: $path, record_sha256: $sha, schema_version: g(.schema_version), stage: g(.stage),
     run: g(.run), status: g(.status), git_sha: g(.git_sha), dataset_snapshot: g(.dataset_snapshot),
     inputs_sha256: g(.inputs_sha256), start_utc: g(.start_utc), end_utc: g(.end_utc)}' "$f" >>"$TMP/pipeline.jsonl"
done < <(git ls-files -- 'releases/pipeline-runs/*.json' | sort)
jq -s 'sort_by(.record)' "$TMP/pipeline.jsonl" >"$TMP/pipeline.json"
step_ok "load_records=$(jq length "$TMP/load.json") pipeline_records=$(jq length "$TMP/pipeline.json")"

step prompts
: >"$TMP/prompts.jsonl"
while IFS= read -r f; do
  vf=""
  case "$f" in
    *.json) vf="$(jq -r 'def g(f): try (f // null) catch null; (g(.version) // g(.schema_version) // g(.["$id"])) | if . == null then "" else tostring end' "$f")" ;;
    *.md)   vf="$(grep -m 1 -i -E -e '^[*_ ]*version[*_ ]*[:=]' -- "$f" | sed -E -e 's/^[*_ ]*[Vv][Ee][Rr][Ss][Ii][Oo][Nn][*_ ]*[:=][ ]*//' || true)" ;;
  esac
  nv=""
  if [[ "${f##*/}" =~ -(v[0-9]+)\.[A-Za-z]+$ ]]; then nv="${BASH_REMATCH[1]}"; fi
  jq -n -S --arg path "$f" --arg sha "$(sha256 "$f")" --arg vf "$vf" --arg nv "$nv" \
    '{path: $path, sha256: $sha, version_field: (if $vf == "" then null else $vf end),
      name_version: (if $nv == "" then null else $nv end)}' >>"$TMP/prompts.jsonl"
done < <(git ls-files -- prompts | grep -v '/\.gitkeep$' | sort)
jq -s 'sort_by(.path)' "$TMP/prompts.jsonl" >"$TMP/prompts.json"
[[ "$(jq length "$TMP/prompts.json")" -gt 0 ]] || fail "no committed file under prompts/" 4
step_ok "files=$(jq length "$TMP/prompts.json")"

# tf_default <variable name>: the default of a Terraform variable block in $TF_VARIABLES.
tf_default() {
  awk -v want="variable \"$1\" {" '
    index($0, want) == 1 { inb = 1; next }
    inb && /^}/ { inb = 0 }
    inb && /^  default *=/ { s = $0; sub(/^[^=]*= */, "", s); sub(/ *#.*$/, "", s); gsub(/"/, "", s); print s; exit }
  ' "$TF_VARIABLES"
}
# check_model <name> <found> <expected>
check_model() {
  [[ -n "$2" ]] || fail "model value $1 not found in its source file" 4
  [[ "$2" == "$3" ]] || fail "model value $1 is '$2' in its source, expected '$3' (P17-R6)" 4
}

step models
for f in "$TF_VARIABLES" "$TF_DEV_VARS" "$RAG_CONF" "$EMBED_SPEC"; do
  require_committed "$f" "model source"
done
SYN="$(tf_default synthesis_model_id)"
VER_MODEL="$(tf_default verification_model_id)"
EMB="$(tf_default embedding_model_id)"
EMB_VER="$(awk '/^embedding_model_version *=/ { s = $0; sub(/^[^=]*= */, "", s); sub(/ *#.*$/, "", s); gsub(/"/, "", s); print s; exit }' "$TF_DEV_VARS")"
check_model synthesis_model_id "$SYN" "$EXPECT_SYNTHESIS_MODEL"
check_model verification_model_id "$VER_MODEL" "$EXPECT_SYNTHESIS_MODEL"
check_model embedding_model_id "$EMB" "$EXPECT_EMBEDDING_MODEL"
check_model embedding_model_version "$EMB_VER" "$EXPECT_EMBEDDING_VERSION"
grep -F -q -- "model-id = \"$SYN\"" "$RAG_CONF" || fail "synthesis model $SYN not found as model-id in $RAG_CONF" 4
grep -F -q -- "model-id = \"$EMB\"" "$RAG_CONF" || fail "embedding model $EMB not found as model-id in $RAG_CONF" 4
grep -F -q -- "$EMB" "$EMBED_SPEC" || fail "embedding model $EMB not found in $EMBED_SPEC" 4
jq -n -S --arg syn "$SYN" --arg ver "$VER_MODEL" --arg emb "$EMB" --arg embv "$EMB_VER" \
  --arg tfv "$TF_VARIABLES" --arg dev "$TF_DEV_VARS" --arg conf "$RAG_CONF" --arg spec "$EMBED_SPEC" \
  --arg tfv_sha "$(sha256 "$TF_VARIABLES")" --arg dev_sha "$(sha256 "$TF_DEV_VARS")" \
  --arg conf_sha "$(sha256 "$RAG_CONF")" --arg spec_sha "$(sha256 "$EMBED_SPEC")" '
  {synthesis_model_id: {value: $syn, sources: [$tfv + " (variable synthesis_model_id default)", $conf + " (model-id)"]},
   verification_model_id: {value: $ver, sources: [$tfv + " (variable verification_model_id default)"]},
   embedding_model_id: {value: $emb, sources: [$tfv + " (variable embedding_model_id default)", $conf + " (model-id)", $spec]},
   embedding_model_version: {value: $embv, sources: [$dev + " (embedding_model_version)"]},
   source_files: ([{path: $tfv, sha256: $tfv_sha}, {path: $dev, sha256: $dev_sha},
                   {path: $conf, sha256: $conf_sha}, {path: $spec, sha256: $spec_sha}] | sort_by(.path))}' >"$TMP/models.json"
step_ok "synthesis=$SYN embedding=$EMB version=$EMB_VER"

step evidence
: >"$TMP/evidence.jsonl"
EV_FAIL=0
while IFS= read -r f; do
  d="${f%/SHA256SUMS}"
  if (cd "$d" && shasum -a 256 -c --status SHA256SUMS) >/dev/null 2>&1; then ok=true; else ok=false; EV_FAIL=$((EV_FAIL + 1)); warn "$f does not verify (shasum -a 256 -c in $d)"; fi
  jq -n -S --arg dir "$d" --arg sha "$(sha256 "$f")" --argjson n "$(grep -c -e . -- "$f" || true)" --argjson ok "$ok" \
    '{directory: $dir, sha256sums_sha256: $sha, entries: $n, verified: $ok}' >>"$TMP/evidence.jsonl"
done < <(git ls-files -- 'evidence/*/SHA256SUMS' | sort)
jq -s 'sort_by(.directory)' "$TMP/evidence.jsonl" >"$TMP/evidence.json"
step_ok "directories=$(jq length "$TMP/evidence.json") not_verified=$EV_FAIL"

step deliverables
: >"$TMP/deliv.tsv"
{
  printf '%s\n' "${NAMED_DELIVERABLES[@]}"
  git ls-files -- 'docs/*.md' | grep -E '^docs/[^/]+\.md$' | grep -v '^docs/agents\.md$' || true
} | sort -u >"$TMP/deliv-list.txt"
while IFS= read -r f; do
  require_committed "$f" "deliverable"
  printf '%s\t%s\tdeliverable\n' "$f" "$(sha256 "$f")" >>"$TMP/deliv.tsv"
done <"$TMP/deliv-list.txt"
for f in "${CONSTITUTIONAL[@]}"; do
  require_committed "$f" "constitutional file"
  printf '%s\t%s\tconstitutional\n' "$f" "$(sha256 "$f")" >>"$TMP/deliv.tsv"
done
jq -R -s 'split("\n") | map(select(length > 0) | split("\t") | {path: .[0], sha256: .[1], class: .[2]}) | sort_by(.path)' \
  "$TMP/deliv.tsv" >"$TMP/deliv.json"
step_ok "files=$(jq length "$TMP/deliv.json")"

step plan-summary
if [[ -n "$PLAN_SUMMARY" ]]; then
  tracked "$PLAN_SUMMARY" || fail "--plan-summary $PLAN_SUMMARY is not committed" 4
  ps_sha="$(grep -m 1 -e '^plan_file_sha256=' -- "$PLAN_SUMMARY" | sed -e 's/^[^=]*=//' || true)"
  ps_dig="$(grep -m 1 -e '^plan_normalized_digest=' -- "$PLAN_SUMMARY" | sed -e 's/^[^=]*=//' || true)"
  ps_cnt="$(grep -m 1 -E -e 'add=[0-9]+ change=[0-9]+ destroy=[0-9]+' -- "$PLAN_SUMMARY" | grep -o -E -e 'add=[0-9]+ change=[0-9]+ destroy=[0-9]+' || true)"
  jq -n -S --arg path "$PLAN_SUMMARY" --arg sha "$(sha256 "$PLAN_SUMMARY")" --arg p "$ps_sha" --arg d "$ps_dig" --arg c "$ps_cnt" '
    def nz(s): if s == "" then null else s end;
    {summary: $path, summary_sha256: $sha, plan_file_sha256: nz($p), plan_normalized_digest: nz($d), counts: nz($c)}' >"$TMP/plan.json"
  step_ok "counts=${ps_cnt:-NOT RECORDED}"
else
  printf 'null\n' >"$TMP/plan.json"
  step_ok "not given"
fi

step write
GEN_UTC="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
jq -n -S --argjson schema "$SCHEMA_VERSION" --arg commit "$COMMIT" --arg utc "$GEN_UTC" --arg final "$FINAL_LABEL" \
  --argjson env "$ENV_JSON" --arg load_run "$LOAD_RUN_ID" \
  --slurpfile tests "$TMP/tests.json" --slurpfile final_d "$TMP/final.json" --slurpfile hist "$TMP/history.json" \
  --slurpfile appr "$TMP/approvals.json" --slurpfile ds "$TMP/datasets.json" --slurpfile load "$TMP/load.json" \
  --slurpfile pipe "$TMP/pipeline.json" --slurpfile prompts "$TMP/prompts.json" --slurpfile models "$TMP/models.json" \
  --slurpfile ev "$TMP/evidence.json" --slurpfile deliv "$TMP/deliv.json" --slurpfile plan "$TMP/plan.json" '
  {schema_version: $schema, generator: "scripts/release-manifest.sh", generated_utc: $utc,
   commit: $commit, environment: $env, tests: $tests[0],
   deployments: {final_label: $final, final: $final_d[0], history: $hist[0]},
   approvals: $appr[0], datasets: $ds[0],
   runs: {load_run_id: $load_run, load: $load[0], pipeline: $pipe[0]},
   prompts: $prompts[0], models: $models[0], evidence: $ev[0], documents: $deliv[0],
   terraform_plan_summary: $plan[0]}' >"$TMP/release-manifest.json"

read -r -d '' MD_PROGRAM <<'JQ' || true
def v: if . == null then "NOT RECORDED" elif type == "string" then . else tojson end;
def row(cells): "| " + (cells | map(v | gsub("\\|"; "\\|")) | join(" | ")) + " |";
def sep(n): "|" + ([range(n)] | map("---") | join("|")) + "|";
[
  "# ScholarChain release manifest",
  "",
  "Rendering of `release-manifest.json` (schema_version \(.schema_version)), written by `\(.generator)` from committed files. Values that a source record does not hold are shown as NOT RECORDED.",
  "",
  "- Commit: `\(.commit)`",
  "- Generated (UTC): \(.generated_utc)",
  "- Environment: \(.environment.env | v), account \(.environment.account | v), Region \(.environment.region | v) (source: `\(.environment.source)`)",
  "",
  "## Test counts (final clean-clone check)",
  "",
  row(["check log", "sha256", "total", "passed", "failed", "errors", "skipped", "ignored", "canceled", "pending", "summary lines"]),
  sep(11),
  (.tests | row([.check_log, .check_log_sha256, .total, .passed, .failed, .errors, .skipped, .ignored, .canceled, .pending, (.summary_lines | length)])),
  "",
  "## Deployments (final: \(.deployments.final_label))",
  "",
  row(["deploy", "record", "source commit", "image tag", "pushed digest", "running digest", "plan sha256", "normalized digest", "approval record", "approval sha256", "approval matches plan"]),
  sep(11),
  (.deployments.final[] | row([.label, .record, .source_git_sha, .image.tag, .image.pushed_digest, .image.running_digest_verified, .plan.file_sha256, .plan.normalized_digest, .approval.record, .approval.record_sha256, .approval_matches_plan])),
  "",
  "Per-service running digests of the final deployment:",
  "",
  row(["service", "image tag", "running digest", "task definition revision"]),
  sep(4),
  (.deployments.final[] | select(.label == $final) | .services[] | row([.service, .image_tag, .running_digest_verified, .task_definition_revision])),
  "",
  "### Deployment history",
  "",
  row(["record", "sha256", "kind", "source commit", "pushed digest", "plan sha256", "approval record"]),
  sep(7),
  (.deployments.history[] | row([.record, .record_sha256, .kind, .source_git_sha, .image.pushed_digest, .plan.file_sha256, .approval.record])),
  "",
  "## Approval records",
  "",
  row(["record", "kind", "sha256"]),
  sep(3),
  (.approvals[] | row([.path, .kind, .sha256])),
  "",
  "## Dataset snapshots",
  "",
  "Manifest `\(.datasets.manifest)` version \(.datasets.manifest_version | v), sha256 `\(.datasets.manifest_sha256)`.",
  "",
  row(["source", "name", "snapshot date", "sha256", "published checksum", "algorithm", "samples"]),
  sep(7),
  (.datasets.sources[] | row([.key, .name, .snapshot_date, .sha256, .published_checksum, .published_checksum_algorithm, (.samples | map(.path + " " + (.sha256 | v)) | join("; "))])),
  "",
  "## Run IDs",
  "",
  "Load run: `\(.runs.load_run_id)`.",
  "",
  row(["load record", "run id", "status", "start", "end", "stores"]),
  sep(6),
  (.runs.load[] | row([.record, .run_id, .status, .start_utc, .end_utc, (.stores | map((.store | v) + " " + (.status | v) + " " + (.loaded | v) + "/" + (.expected | v)) | join("; "))])),
  "",
  row(["pipeline record", "stage", "run", "status", "git sha", "dataset snapshot"]),
  sep(6),
  (.runs.pipeline[] | row([.record, .stage, .run, .status, .git_sha, .dataset_snapshot])),
  "",
  "## Prompt and schema versions",
  "",
  row(["file", "version field", "name version", "sha256"]),
  sep(4),
  (.prompts[] | row([.path, .version_field, .name_version, .sha256])),
  "",
  "## Models",
  "",
  row(["item", "value", "sources"]),
  sep(3),
  (.models | to_entries[] | select(.key != "source_files") | row([.key, .value.value, (.value.sources | join("; "))])),
  "",
  "## Evidence directories",
  "",
  row(["directory", "SHA256SUMS sha256", "entries", "verifies"]),
  sep(4),
  (.evidence[] | row([.directory, .sha256sums_sha256, .entries, .verified])),
  "",
  "## Terraform plan summary",
  "",
  (if .terraform_plan_summary == null then "No plan summary given (the deployment plans above carry the plan sha256s)."
   else (.terraform_plan_summary | "`\(.summary)` (sha256 `\(.summary_sha256)`): plan sha256 \(.plan_file_sha256 | v), normalized digest \(.plan_normalized_digest | v), counts \(.counts | v).") end),
  "",
  "## Documents",
  "",
  row(["file", "class", "sha256"]),
  sep(3),
  (.documents[] | row([.path, .class, .sha256]))
] | join("\n")
JQ
jq -r --arg final "$FINAL_LABEL" "$MD_PROGRAM" "$TMP/release-manifest.json" >"$TMP/release-manifest.md"
cp -- "$TMP/release-manifest.json" "$OUT_JSON"
cp -- "$TMP/release-manifest.md" "$OUT_MD"
step_ok
printf 'RESULT release_manifest_json=%s sha256=%s\n' "$(display "$OUT_JSON")" "$(sha256 "$OUT_JSON")"
printf 'RESULT release_manifest_md=%s sha256=%s\n' "$(display "$OUT_MD")" "$(sha256 "$OUT_MD")"
printf 'RESULT commit=%s tests_total=%s tests_failed=%s evidence_not_verified=%s\n' "$COMMIT" "$T_TOTAL" "$T_FAILED" "$EV_FAIL"
