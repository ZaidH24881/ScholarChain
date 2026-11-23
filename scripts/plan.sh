#!/usr/bin/env bash
# scripts/plan.sh: non-destructive Terraform plan of one approved environment.
#
# Owner: infra-engineer. Executors (docs/agents.md): infra-engineer, with --env. In Phases 12 and
# 13 the human runs it in a separate terminal (P12-R1, P13-R1); no agent runs it. plan.sh is
# read-only on AWS (provider refresh reads, sts get-caller-identity, and iam get-role only; no
# apply, no write), so it has no CLAUDECODE refusal. It never applies.
#
# Steps:
#   1. guards: approved environment (dev), Region us-east-2 only, temporary credentials (static
#      AKIA keys refused) in one of two modes (scripts/lib/common.sh, sc_guard_credentials; human
#      ruling C1): profile mode with SC_AWS_PROFILE=<credential_process profile> (AWS_PROFILE is
#      exported for aws and terraform, exported keys are cleared, a session token is required)
#      or env mode with exported AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY, AWS_SESSION_TOKEN; the
#      log prints "[plan] credential mode: profile (<name>)" or "[plan] credential mode: env";
#      caller account (optionally checked against --expect-account);
#   2. deployment trust (B08-1): the human's role ARN, resolved read-only: the role name from
#      sts get-caller-identity (assumed-role/<name>/<session>), then iam get-role --role-name
#      <name> --query Role.Arn (the ARN with its path); printed. --deployment-trust-role-arn
#      overrides the lookup. The account root and wildcards are refused;
#   3. terraform -chdir=infra/terraform init -input=false -lockfile=readonly (local state, Q3);
#   4. terraform plan -input=false -var-file=environments/<env>.tfvars -var image_tag=<sha>
#      -var allowed_account_ids=["<caller account>"]
#      -var deployment_trusted_role_arns=["<role arn>"]
#      -var source_git_sha=<HEAD> -var source_git_clean=<true|false> -out=<plan file>.
#      source_git_sha and source_git_clean (no change or untracked file outside docs/agent-runs/)
#      are recorded in the saved plan, so deploy.sh and rollback.sh can tie the plan to one commit
#      (B08-3). With --target ecr-bootstrap the plan is limited to the ECR repository, its
#      lifecycle policy, and the 3 Secrets Manager secret containers
#      (module.identity.aws_secretsmanager_secret.this, every instance; never a secret version or
#      value): the first-deploy bootstrap of human ruling Q3 (d), see scripts/deploy.sh;
#   5. the complete, unfiltered stdout and stderr of init and plan go to the terminal and to
#      <out-dir>/plan-output-NN.txt. NN is --plan-number <NN>, refused (exit 4) when any
#      plan-output-NN, plan-summary-NN, or plan-normalized-NN file or the plan file already
#      exists; without --plan-number, the next free two-digit number. -no-color only drops ANSI
#      colour codes; no line is filtered;
#   6. <out-dir>/plan-summary-NN.txt: add/change/destroy counts from terraform show -json via jq,
#      the resources deleted or replaced (stateful types flagged), IAM changes, the plan file
#      sha256 (plan_file_sha256=), the normalized digest (plan_normalized_digest=), Git SHA, dirty
#      flags, the deployment trust ARNs, account, Region, and Terraform and provider versions;
#   7. <out-dir>/plan-normalized-NN.txt: one line per resource_changes[] entry,
#      "<address><TAB><actions joined by ,><TAB><sha256 of the canonical change.after>", sorted by
#      address (LC_ALL=C). The canonical value is jq -S -c of change.after with every path that
#      change.after_unknown marks true removed. Only hashes are written, never values. The
#      normalized digest is the sha256 of this file (P13-R4).
#
# Why two plans of the same commit, env, and account give the same digest: the plan file embeds a
# timestamp and other run data (so plan_file_sha256 differs between runs), but the digest covers
# only addresses, actions, and the planned values known at plan time. Every input of those values
# is fixed by the commit (configuration and lock file), the var file, and the command-line
# variables, which plan.sh derives from the commit (image_tag and source_git_sha = HEAD,
# source_git_clean), the account (allowed_account_ids), and the caller's role
# (deployment_trusted_role_arns). Values computed at apply time are unknown at plan time and are
# removed. With the same state (for example the empty dev state before the first apply), the
# refreshed values of existing resources are the same too. Timestamp-like values known at plan
# time: none in this configuration (no timestamp(), plantimestamp(), or time_* resource), so the
# only exclusions are the unknown paths. The summary records the inputs, so a different digest
# can be traced to a different input.
#
# Output directory: --out-dir <dir>, or --phase <NN> for docs/agent-runs/phase-<NN>. One of the
# two is required; there is no phase default (B08-3). The evidence files are untracked until the
# human commits them; deploy.sh tolerates that (only docs/agent-runs/ may differ).
#
# The binary plan file is written to infra/terraform/plans/<env>-NN-<sha12>.tfplan (ignored by
# .gitignore: *.tfplan) and its path is printed. A failed plan exits non-zero and the summary says
# so. Every terraform and aws call is timed (scripts/lib/common.sh); none is retried except the
# read-only AWS calls (sts, iam get-role).
#
# Exit codes: 0 OK; 1 failure (including a failed plan); 2 usage (including a malformed
# SC_AWS_PROFILE); 3 missing prerequisite; 4 refused (environment, Region, static key, no session
# token in profile mode, account mismatch, plan number taken).
#
# Environment variables (names only): SC_AWS_PROFILE (profile mode), or AWS_ACCESS_KEY_ID,
# AWS_SECRET_ACCESS_KEY, AWS_SESSION_TOKEN (env mode); optional AWS_REGION and AWS_DEFAULT_REGION
# (only us-east-2).

set -Eeuo pipefail
IFS=$'\n\t'

SC_SCRIPT=plan
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"

usage() {
  cat <<'EOF'
Usage: scripts/plan.sh --env <name> (--phase <NN> | --out-dir <dir>) [options]

Required:
  --env <name>              approved environment (dev)
  --phase <NN> | --out-dir <dir>
                            where plan-output-NN.txt, plan-summary-NN.txt, and
                            plan-normalized-NN.txt go: --phase 14 means docs/agent-runs/phase-14;
                            exactly one of the two

Options:
  --plan-number <NN>        use the two-digit number NN; refused if any NN file exists
  --image-tag <40-hex sha>  image_tag variable (default: git rev-parse HEAD)
  --expect-account <id>     fail unless the caller account is this 12-digit account
  --deployment-trust-role-arn <arn>
                            the role the reserved deployment role trusts (default: the caller's
                            role, resolved read-only through sts get-caller-identity and
                            iam get-role); never :root, never *
  --target ecr-bootstrap    plan only the ECR repository, its lifecycle policy, and the 3 secret
                            containers (first deploy; no secret versions or values)
  -h, --help                this help

Markers: STEP <name> START | STEP <name> OK | STEP <name> FAIL <reason>; RESULT lines.
Read-only on AWS. Never applies. Credentials: SC_AWS_PROFILE=<profile> (profile mode: a
credential_process profile; exported keys are cleared for the run) or exported temporary
credentials (env mode). Temporary credentials only, AKIA refused.
Exit codes: 0 OK, 1 failure (including a failed plan), 2 usage, 3 missing prerequisite, 4 refused.
EOF
}

ENV_NAME=""
OUT_DIR=""
PHASE=""
IMAGE_TAG=""
EXPECT_ACCOUNT=""
TRUST_ARN=""
TARGET=""
PLAN_NUMBER=""
# Set by sc_caller_account, sc_caller_role_arn, sc_git_sha, sc_git_dirty, and
# sc_git_clean_outside_evidence (printf -v).
ACCOUNT=""
GIT_SHA=""
GIT_DIRTY=""
GIT_CLEAN=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)            [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_NAME="$2"; shift 2 ;;
    --out-dir)        [[ $# -ge 2 ]] || { usage >&2; exit 2; }; OUT_DIR="$2"; shift 2 ;;
    --phase)          [[ $# -ge 2 ]] || { usage >&2; exit 2; }; PHASE="$2"; shift 2 ;;
    --plan-number)    [[ $# -ge 2 ]] || { usage >&2; exit 2; }; PLAN_NUMBER="$2"; shift 2 ;;
    --deployment-trust-role-arn) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; TRUST_ARN="$2"; shift 2 ;;
    --image-tag)      [[ $# -ge 2 ]] || { usage >&2; exit 2; }; IMAGE_TAG="$2"; shift 2 ;;
    --expect-account) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; EXPECT_ACCOUNT="$2"; shift 2 ;;
    --target)         [[ $# -ge 2 ]] || { usage >&2; exit 2; }; TARGET="$2"; shift 2 ;;
    -h|--help)        usage; exit 0 ;;
    *)                usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init

sc_step args
sc_check_env "$ENV_NAME"
VAR_FILE="environments/${ENV_NAME}.tfvars"
if [[ ! -f "$SC_TF_DIR/$VAR_FILE" ]]; then
  sc_fail "variable file $SC_TF_DIR/$VAR_FILE not found" 2
fi
case "$TARGET" in
  "") TARGET_ARGS=() ;;
  ecr-bootstrap)
    # The 3 secret containers are every instance of module.identity.aws_secretsmanager_secret.this
    # (anthropic_api_key, voyage_api_key, api_auth_token). The configuration has no
    # aws_secretsmanager_secret_version, and the containers reference only module variables
    # (name_prefix, secret_recovery_window_days, which come from locals of var.environment and
    # var.cleanup_mode), so the target adds no other resource. deploy.sh --bootstrap-ecr refuses a
    # bootstrap plan with any other change.
    TARGET_ARGS=(-target=module.runtime.aws_ecr_repository.services
      -target=module.runtime.aws_ecr_lifecycle_policy.services
      -target=module.identity.aws_secretsmanager_secret.this) ;;
  *) sc_fail "unknown --target '$TARGET' (allowed: ecr-bootstrap)" 2 ;;
esac
if [[ -n "$PHASE" && -n "$OUT_DIR" ]]; then
  sc_fail "give --phase or --out-dir, not both" 2
fi
if [[ -n "$PHASE" ]]; then
  if [[ ! "$PHASE" =~ ^[0-9]{2}$ ]]; then
    sc_fail "--phase must be two digits (for example 14), was '$PHASE'" 2
  fi
  OUT_DIR="docs/agent-runs/phase-$PHASE"
fi
if [[ -z "$OUT_DIR" ]]; then
  usage >&2
  sc_fail "--phase <NN> or --out-dir <dir> is required (no default output directory)" 2
fi
if [[ -n "$PLAN_NUMBER" && ( ! "$PLAN_NUMBER" =~ ^[0-9]{2}$ || "$PLAN_NUMBER" == 00 ) ]]; then
  sc_fail "--plan-number must be two digits from 01 to 99 (for example 03), was '$PLAN_NUMBER'" 2
fi
if [[ ! -d "$OUT_DIR" ]]; then
  sc_fail "output directory $OUT_DIR does not exist" 2
fi
OUT_DIR="$(cd "$OUT_DIR" && pwd -P)"

sc_step tools
sc_require_tools terraform jq git aws awk

sc_step region
sc_guard_region

sc_step credentials
sc_guard_credentials

sc_step account
if [[ -n "$EXPECT_ACCOUNT" ]]; then
  sc_expect_account "$EXPECT_ACCOUNT"
fi
sc_caller_account ACCOUNT
sc_log "account=$ACCOUNT"

sc_step deployment-trust
if [[ -n "$TRUST_ARN" ]]; then
  sc_check_role_arn "$TRUST_ARN" "$ACCOUNT"
  sc_log "deployment trust role ARN from --deployment-trust-role-arn"
else
  sc_caller_role_arn TRUST_ARN "$ACCOUNT"
  sc_log "deployment trust role ARN resolved from the caller session"
fi
sc_result "deployment_trusted_role_arns=[\"$TRUST_ARN\"]"

sc_step git
sc_git_sha GIT_SHA
sc_git_dirty GIT_DIRTY
sc_git_clean_outside_evidence GIT_CLEAN
if [[ -z "$IMAGE_TAG" ]]; then
  IMAGE_TAG="$GIT_SHA"
fi
if [[ ! "$IMAGE_TAG" =~ $SC_SHA_RE ]]; then
  sc_fail "--image-tag must be a full 40-character lower-case Git SHA" 2
fi
sc_log "git sha=$GIT_SHA dirty=$GIT_DIRTY clean_outside_evidence=$GIT_CLEAN image_tag=$IMAGE_TAG"
if [[ "$GIT_CLEAN" != true ]]; then
  sc_warn "the tree has changes outside $SC_EVIDENCE_PREFIX: deploy.sh and rollback.sh will refuse this plan (source_git_clean=false)"
fi

sc_step files
PLAN_DIR="$SC_ROOT/$SC_TF_DIR/plans"
mkdir -p "$PLAN_DIR"
number_taken() {
  [[ -e "$OUT_DIR/plan-output-$1.txt" || -e "$OUT_DIR/plan-summary-$1.txt" \
    || -e "$OUT_DIR/plan-normalized-$1.txt" || -e "$PLAN_DIR/${ENV_NAME}-$1-${IMAGE_TAG:0:12}.tfplan" ]]
}
NN=""
if [[ -n "$PLAN_NUMBER" ]]; then
  if number_taken "$PLAN_NUMBER"; then
    sc_fail "plan number $PLAN_NUMBER is taken in $OUT_DIR (or its plan file exists); choose another --plan-number" 4
  fi
  NN="$PLAN_NUMBER"
else
  for ((i = 1; i <= 99; i++)); do
    n="$(printf '%02d' "$i")"
    if ! number_taken "$n"; then
      NN="$n"
      break
    fi
  done
fi
if [[ -z "$NN" ]]; then
  sc_fail "no free plan number (01..99) in $OUT_DIR"
fi
OUT_FILE="$OUT_DIR/plan-output-$NN.txt"
SUMMARY_FILE="$OUT_DIR/plan-summary-$NN.txt"
NORMALIZED_FILE="$OUT_DIR/plan-normalized-$NN.txt"
PLAN_FILE="$PLAN_DIR/${ENV_NAME}-${NN}-${IMAGE_TAG:0:12}.tfplan"
# noclobber: creating any file fails if it appeared in the meantime; nothing is overwritten.
set -o noclobber
: >"$OUT_FILE"
: >"$SUMMARY_FILE"
: >"$NORMALIZED_FILE"
set +o noclobber
sc_log "plan output=$OUT_FILE"
sc_log "plan summary=$SUMMARY_FILE"
sc_log "plan normalized=$NORMALIZED_FILE"
sc_log "plan file=$PLAN_FILE"

# run_logged <command...>: the command line and its complete output go to the terminal and are
# appended to the plan-output file. Timed (sc_timed), never retried. Sets RC.
RC=0
run_logged() {
  local s
  s="$(printf '%q ' "$@")"
  printf 'CMD %s\n' "${s% }" | tee -a "$OUT_FILE"
  if sc_timed "$@" 2>&1 | tee -a "$OUT_FILE"; then RC=0; else RC=$?; fi
  printf '# exit status: %s\n' "$RC" | tee -a "$OUT_FILE"
}

{
  printf '# scripts/plan.sh output %s\n' "$NN"
  printf '# environment=%s account=%s region=%s git_sha=%s dirty=%s clean_outside_evidence=%s image_tag=%s target=%s\n' \
    "$ENV_NAME" "$ACCOUNT" "$SC_REGION" "$GIT_SHA" "$GIT_DIRTY" "$GIT_CLEAN" "$IMAGE_TAG" "${TARGET:-none}"
  printf '# deployment_trusted_role_arns=["%s"]\n' "$TRUST_ARN"
  printf '# utc=%s\n' "$(sc_utc)"
} >>"$OUT_FILE"

sc_step init
run_logged terraform -chdir="$SC_TF_DIR" init -input=false -lockfile=readonly -no-color
if [[ "$RC" -ne 0 ]]; then
  {
    printf 'plan-summary-%s (scripts/plan.sh)\n' "$NN"
    printf 'status: FAILED (terraform init exit %s; see %s)\n' "$RC" "$OUT_FILE"
  } >>"$SUMMARY_FILE"
  sc_fail "terraform init exited $RC (output in $OUT_FILE)"
fi

sc_step plan
run_logged terraform -chdir="$SC_TF_DIR" plan -input=false -no-color \
  "-var-file=$VAR_FILE" \
  -var "image_tag=$IMAGE_TAG" \
  -var "allowed_account_ids=[\"$ACCOUNT\"]" \
  -var "deployment_trusted_role_arns=[\"$TRUST_ARN\"]" \
  -var "source_git_sha=$GIT_SHA" \
  -var "source_git_clean=$GIT_CLEAN" \
  ${TARGET_ARGS[@]+"${TARGET_ARGS[@]}"} \
  "-out=$PLAN_FILE"
PLAN_RC="$RC"

sc_step summary
VERSION_JSON=""
sc_capture VERSION_JSON terraform -chdir="$SC_TF_DIR" version -json
TF_VERSION="$(jq -r '.terraform_version' <<<"$VERSION_JSON")"
PROVIDERS="$(jq -r '.provider_selections // {} | to_entries | map("\(.key)=\(.value)") | join(" ")' <<<"$VERSION_JSON")"

write_header() {
  printf 'plan-summary-%s (scripts/plan.sh)\n' "$NN"
  printf 'status: %s\n' "$1"
  printf 'environment: %s\n' "$ENV_NAME"
  printf 'account: %s\n' "$ACCOUNT"
  printf 'region: %s\n' "$SC_REGION"
  printf 'git sha: %s\n' "$GIT_SHA"
  printf 'git dirty: %s\n' "$GIT_DIRTY"
  printf 'git clean outside docs/agent-runs (source_git_clean): %s\n' "$GIT_CLEAN"
  printf 'image tag: %s\n' "$IMAGE_TAG"
  printf 'deployment trusted role arns: %s\n' "$TRUST_ARN"
  printf 'target: %s\n' "${TARGET:-none}"
  printf 'var file: %s/%s\n' "$SC_TF_DIR" "$VAR_FILE"
  printf 'terraform version: %s\n' "$TF_VERSION"
  printf 'provider versions: %s\n' "${PROVIDERS:-none}"
  printf 'plan output: %s\n' "$OUT_FILE"
  printf 'utc: %s\n' "$(sc_utc)"
}

if [[ "$PLAN_RC" -ne 0 || ! -f "$PLAN_FILE" ]]; then
  {
    write_header "FAILED (terraform plan exit $PLAN_RC; no plan file; see the plan output)"
    printf 'counts: none (the plan failed)\n'
  } >>"$SUMMARY_FILE"
  cat -- "$SUMMARY_FILE"
  sc_fail "terraform plan exited $PLAN_RC (output in $OUT_FILE, summary in $SUMMARY_FILE)"
fi

PLAN_JSON="$(sc_tmpfile plan-json)"
sc_plan_json "$PLAN_FILE" "$PLAN_JSON"
PLAN_SHA256="$(sc_sha256 "$PLAN_FILE")"
COUNTS="$(jq -r "$SC_JQ_COUNTS" "$PLAN_JSON")"
DELETES="$(jq -r --arg re "$SC_STATEFUL_TYPES_RE" "$SC_JQ_DELETES" "$PLAN_JSON")"
STATEFUL_N="$(jq -r --arg re "$SC_STATEFUL_TYPES_RE" '[.resource_changes[]? | select((.change.actions | index("delete")) and (.type | test($re)))] | length' "$PLAN_JSON")"
IAM_CHANGES="$(jq -r '.resource_changes[]? | select(.type | startswith("aws_iam_")) | select(.change.actions != ["no-op"]) | "\(.address) actions=\(.change.actions | join(","))"' "$PLAN_JSON")"
ERRORED="$(jq -r '.errored // false' "$PLAN_JSON")"

# Normalized digest (P13-R4): address, actions, and the sha256 of the canonical planned values
# with every unknown path removed; hashes only, sorted by address (sc_plan_normalized).
NORMALIZED_DIGEST="$(sc_plan_normalized "$PLAN_JSON" "$NORMALIZED_FILE")"
NORMALIZED_N="$(wc -l <"$NORMALIZED_FILE" | tr -d ' ')"

indent_lines() {
  local line
  if [[ -z "$1" ]]; then
    printf '  none\n'
    return 0
  fi
  while IFS= read -r line; do
    printf '  %s\n' "$line"
  done <<<"$1"
}

{
  write_header "OK (terraform plan exit 0; errored=$ERRORED)"
  printf 'plan file: %s\n' "$PLAN_FILE"
  printf 'plan sha256: %s\n' "$PLAN_SHA256"
  printf 'plan_file_sha256=%s\n' "$PLAN_SHA256"
  printf 'plan_normalized_digest=%s\n' "$NORMALIZED_DIGEST"
  printf 'plan normalized: %s (%s resource changes; address, actions, and value hashes; unknown values excluded; no other exclusion)\n' "$NORMALIZED_FILE" "$NORMALIZED_N"
  printf 'counts (terraform show -json, jq): %s\n' "$COUNTS"
  printf 'stateful deletes or replacements: %s\n' "$STATEFUL_N"
  printf 'deleted or replaced resources:\n'
  indent_lines "$DELETES"
  printf 'IAM resource changes:\n'
  indent_lines "$IAM_CHANGES"
} >>"$SUMMARY_FILE"

cat -- "$SUMMARY_FILE"
sc_step_done
sc_result "plan file $PLAN_FILE sha256 $PLAN_SHA256"
sc_result "plan_normalized_digest=$NORMALIZED_DIGEST ($NORMALIZED_FILE)"
sc_result "plan $COUNTS stateful_deletes_or_replacements=$STATEFUL_N"
sc_result "output $OUT_FILE summary $SUMMARY_FILE"
