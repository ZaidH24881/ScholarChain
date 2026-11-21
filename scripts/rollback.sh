#!/usr/bin/env bash
# scripts/rollback.sh: roll the query service back to an earlier image by applying one
# human-approved saved plan, then verify the deployed revision.
#
# Owner (author): infra-engineer. Executor: the human only, outside Claude Code, with --env
# (human-rulings-02 item 1). It changes AWS state, so it refuses to run when CLAUDECODE is set
# (P12-R7). Agents prepare the command line and read and verify the output: an
# incident-responder may recommend a rollback, the orchestrator routes it through /rollback, and
# deploy-engineer prepares the exact command and verifies the result.
#
# How a rollback plan is made: the human runs
#   scripts/plan.sh --env dev --phase <NN> --image-tag <earlier 40-hex sha>
# at the current HEAD, reviews that plan, and approves its checksum.
#
# Steps:
#   1. guards: approved environment, us-east-2 only, exported temporary credentials (AKIA refused),
#      caller account == --expect-account;
#   2. the plan file's sha256 equals --plan-sha256; the plan's image_tag equals --to-sha; its
#      environment, region, allowed_account_ids, and deployment_trusted_role_arns are checked; it
#      records its configuration commit (source_git_sha, made with source_git_clean = true).
#      Nothing is planned again;
#   2b. Git (B08-3): HEAD is that configuration commit, or a descendant that differs from it only
#      under docs/agent-runs/; modified and untracked files only under docs/agent-runs/;
#   3. the plan changes only the ECS task definition and service: aws_ecs_service may only be
#      updated in place; aws_ecs_task_definition may be created or replaced (a new revision; the
#      replaced revision is deregistered, which is how Terraform changes a task definition). Any
#      other change, and any delete of any other resource, is refused;
#   4. the image <ecr repository uri>:<to-sha> exists in ECR (nothing is built or pushed);
#   5. terraform apply of exactly that saved plan file;
#   6. the same revision verification as scripts/deploy.sh.
#
# Exit codes: 0 success, 1 failure, 2 usage error, 4 refused (CLAUDECODE).

set -Eeuo pipefail
IFS=$'\n\t'

if [[ -n "${CLAUDECODE+x}" ]]; then
  printf 'STEP guard START\n'
  printf 'STEP guard FAIL CLAUDECODE is set: rollback.sh refuses agent-invoked runs (P12-R7); the human runs it outside Claude Code\n' >&2
  exit 4
fi

SC_SCRIPT=rollback
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"

usage() {
  cat <<'EOF'
Usage: scripts/rollback.sh --env <name> --to-sha <40-hex> --plan-file <path> --plan-sha256 <hex> --expect-account <id>

Required:
  --env <name>            approved environment (dev)
  --to-sha <40-hex>       the earlier Git SHA whose image the service returns to
  --plan-file <path>      the human-approved saved plan (scripts/plan.sh --phase <NN> --image-tag <to-sha>)
  --plan-sha256 <hex>     its approved sha256
  --expect-account <id>   the 12-digit account the caller must be in

Options:
  -h, --help              this help

Markers: STEP <name> START | STEP <name> OK | STEP <name> FAIL <reason>; CMD, EVIDENCE, RESULT.
Human-run only: refuses to run when CLAUDECODE is set (P12-R7).
EOF
}

ENV_NAME=""
TO_SHA=""
PLAN_FILE=""
PLAN_SHA=""
EXPECT_ACCOUNT=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)            [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_NAME="$2"; shift 2 ;;
    --to-sha)         [[ $# -ge 2 ]] || { usage >&2; exit 2; }; TO_SHA="$2"; shift 2 ;;
    --plan-file)      [[ $# -ge 2 ]] || { usage >&2; exit 2; }; PLAN_FILE="$2"; shift 2 ;;
    --plan-sha256)    [[ $# -ge 2 ]] || { usage >&2; exit 2; }; PLAN_SHA="$2"; shift 2 ;;
    --expect-account) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; EXPECT_ACCOUNT="$2"; shift 2 ;;
    -h|--help)        usage; exit 0 ;;
    *)                usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init

sc_step args
sc_check_env "$ENV_NAME"
if [[ -z "$TO_SHA" || -z "$PLAN_FILE" || -z "$PLAN_SHA" || -z "$EXPECT_ACCOUNT" ]]; then
  usage >&2
  sc_fail "--to-sha, --plan-file, --plan-sha256, and --expect-account are required" 2
fi
if [[ ! "$TO_SHA" =~ $SC_SHA_RE ]]; then
  sc_fail "--to-sha must be a full 40-character lower-case Git SHA" 2
fi
if [[ ! -f "$PLAN_FILE" ]]; then
  sc_fail "plan file not found: $PLAN_FILE" 2
fi
PLAN_FILE="$(sc_abs_path "$PLAN_FILE")"
sc_log "env=$ENV_NAME to-sha=$TO_SHA plan=$PLAN_FILE"

sc_step tools
sc_require_tools git terraform jq aws curl awk

sc_step region
sc_guard_region

sc_step credentials
sc_guard_credentials

sc_step account
sc_expect_account "$EXPECT_ACCOUNT"

sc_step plan-verify
sc_tf_init
PLAN_JSON="$(sc_tmpfile plan-json)"
sc_verify_plan_common "$PLAN_FILE" "$PLAN_SHA" "$TO_SHA" "$ENV_NAME" "$EXPECT_ACCOUNT" "$PLAN_JSON"
CONFIG_SHA="$(sc_plan_var "$PLAN_JSON" source_git_sha)"
sc_log "planned configuration commit=$CONFIG_SHA rollback image=$TO_SHA"
# Every change must be an in-place update of an ECS service or a create/replace of an ECS task
# definition. Anything else (including every other delete) is refused.
REFUSED="$(jq -r '[.resource_changes[]? | select(.change.actions != ["no-op"] and .change.actions != ["read"])
  | select(
      ((.type == "aws_ecs_service") and (.change.actions == ["update"]))
      or ((.type == "aws_ecs_task_definition")
          and ((.change.actions == ["create"]) or (.change.actions == ["delete","create"]) or (.change.actions == ["create","delete"])))
      | not)
  | "\(.address) \(.change.actions | join(","))"] | join("; ")' "$PLAN_JSON")"
if [[ -n "$REFUSED" ]]; then
  sc_fail "a rollback plan may change only the ECS task definition and service; refused changes: $REFUSED"
fi
CHANGED="$(jq -r '[.resource_changes[]? | select(.change.actions != ["no-op"] and .change.actions != ["read"])] | length' "$PLAN_JSON")"
if [[ "$CHANGED" == 0 ]]; then
  sc_warn "the plan changes nothing: the service may already run $TO_SHA"
fi
REPO_NAME="$(jq -r '[.resource_changes[]? | select(.address == "module.runtime.aws_ecr_repository.services") | (.change.after.name // .change.before.name)][0] // empty' "$PLAN_JSON")"
CLUSTER="$(jq -r '[.resource_changes[]? | select(.address == "module.runtime.aws_ecs_cluster.this") | (.change.after.name // .change.before.name)][0] // empty' "$PLAN_JSON")"
SERVICE="$(jq -r '[.resource_changes[]? | select(.address == "module.runtime.aws_ecs_service.query") | (.change.after.name // .change.before.name)][0] // empty' "$PLAN_JSON")"
if [[ -z "$REPO_NAME" || -z "$CLUSTER" || -z "$SERVICE" ]]; then
  sc_fail "the plan does not name the ECR repository, ECS cluster, and query service"
fi
sc_log "ECR repository=$REPO_NAME ECS cluster=$CLUSTER service=$SERVICE"

sc_step git
sc_require_plan_commit "$CONFIG_SHA"

sc_step image-check
sc_ecr_repository_uri REPO_URI "$REPO_NAME"
sc_ecr_image_digest DIGEST "$REPO_NAME" "$TO_SHA"
if [[ -z "$DIGEST" || "$DIGEST" == None ]]; then
  sc_fail "image $REPO_URI:$TO_SHA does not exist in ECR; a rollback target must have been pushed"
fi
sc_log "rollback image $REPO_URI:$TO_SHA digest $DIGEST"

sc_step apply
sc_run terraform -chdir="$SC_TF_DIR" apply -input=false "$PLAN_FILE"

sc_step verify
OUTPUTS="$(sc_tmpfile outputs)"
sc_tf_outputs "$OUTPUTS"
API="$(sc_out "$OUTPUTS" api_endpoint)"
sc_verify_revision "$CLUSTER" "$SERVICE" "$TO_SHA" "$API"

sc_step_done
sc_result "rollback complete: env=$ENV_NAME image=$TO_SHA plan_sha256=$PLAN_SHA api=$API"
