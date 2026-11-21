#!/usr/bin/env bash
# scripts/deploy.sh: apply one human-approved saved plan and verify the deployed revision.
#
# Owner (author): infra-engineer. Executor: the human only, outside Claude Code, with --env,
# after approving the exact commit SHA, plan checksum, and environment (human-rulings-02 item 1).
# It changes AWS state and spends money, so it refuses to run when CLAUDECODE is set (P12-R7).
# Agents (deploy-engineer) prepare the exact command line and read and verify the output.
#
# One-time account step (human-rulings-02 item 2): before the apply, the step
# emr-service-linked-role creates the EMR cleanup service-linked role
# (aws iam create-service-linked-role --aws-service-name elasticmapreduce.amazonaws.com). It is
# idempotent: the InvalidInput "has been taken in this account" error counts as success, after a
# read-only confirmation (aws iam get-role --role-name AWSServiceRoleForEMRCleanup). Any other
# error stops the deploy with evidence. The Step Functions role is deliberately not granted
# iam:CreateServiceLinkedRole.
#
# Normal deploy (the ECR repository exists):
#   1. guards: approved environment, us-east-2 only, exported temporary credentials (AKIA refused),
#      caller account == --expect-account;
#   2. the plan file's sha256 equals --plan-sha256; the plan records its configuration commit
#      (source_git_sha, made with source_git_clean = true) and its image_tag equals that commit;
#      its environment, region, allowed_account_ids, and deployment_trusted_role_arns (B08-1) are
#      checked; no stateful resource is deleted or replaced unless --allow-stateful-destroy is
#      given. Nothing is planned again;
#   3. Git (B08-3, human-rulings-03 orchestrator default): HEAD is the planned commit, or a
#      descendant in which every commit and the net diff touch only docs/agent-runs/ (the committed
#      plan evidence); modified and untracked files are tolerated only under docs/agent-runs/;
#      anything else is refused;
#   4. the image is built from a detached git worktree of the planned commit (never from HEAD or
#      uncommitted files): sbt services/assembly, then docker build --platform linux/arm64
#      -f docker/services/Dockerfile, tagged <ecr repository uri>:<planned commit>;
#   5. push to the immutable ECR repository; skipped when the tag already exists;
#   6. terraform apply of exactly that saved plan file (never a fresh plan);
#   7. ecs wait services-stable on the query service, then verify the revision: the task
#      definition image tag equals the SHA, at least 1 running task, every running task on that
#      task definition and image, and /healthz answers 200 through the API endpoint.
#
# First deploy (bootstrap order). The ECR repository does not exist before the first apply, and
# the query service cannot start without an image. Chosen order (--bootstrap-ecr):
#   a. the human runs scripts/plan.sh --env dev --phase <NN> --target ecr-bootstrap, reviews and approves that
#      plan (it creates only the ECR repository and its lifecycle policy);
#   b. deploy.sh --bootstrap-ecr ... verifies that the approved plan contains nothing but creates
#      of aws_ecr_repository and aws_ecr_lifecycle_policy, applies exactly that plan file, then
#      builds (from the planned commit) and pushes the image tagged with that commit's SHA, and
#      stops (no service exists yet);
#   c. the human commits the bootstrap evidence under docs/agent-runs/ (runbook step 3 in
#      infra/terraform/README.md), so HEAD becomes a new commit; the human then runs
#      scripts/plan.sh --env dev --phase <NN> (full plan) at that HEAD, reviews and approves it.
#      The full plan's source_git_sha and its image_tag (default: HEAD) are the new SHA;
#   d. deploy.sh (normal mode) builds the image again from a worktree of the new SHA, pushes it
#      tagged with the new SHA (the application code is unchanged, because the commits in between
#      touch only docs/agent-runs/), applies the full plan, and the query service starts on that
#      image. The bootstrap image is reused (its push skipped) only when no commit happened
#      between the bootstrap plan and the full plan, so that both record the same SHA.
# Every apply is tied to a human-approved plan file and its checksum. The alternative (a first
# full plan with query_desired_count = 0) was not chosen: the service ignores desired_count
# changes after creation (lifecycle ignore_changes), so a later scale-up would bypass the plan.
#
# Exit codes: 0 success, 1 failure, 2 usage error, 4 refused (CLAUDECODE).

set -Eeuo pipefail
IFS=$'\n\t'

if [[ -n "${CLAUDECODE+x}" ]]; then
  printf 'STEP guard START\n'
  printf 'STEP guard FAIL CLAUDECODE is set: deploy.sh refuses agent-invoked runs (P12-R7); the human runs it outside Claude Code\n' >&2
  exit 4
fi

SC_SCRIPT=deploy
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"

usage() {
  cat <<'EOF'
Usage: scripts/deploy.sh --env <name> --plan-file <path> --plan-sha256 <hex> --expect-account <id> [options]

Required:
  --env <name>              approved environment (dev)
  --plan-file <path>        the human-approved saved plan (from scripts/plan.sh)
  --plan-sha256 <hex>       its approved sha256 (plan-summary-NN.txt)
  --expect-account <id>     the 12-digit account the caller must be in

Options:
  --bootstrap-ecr           first deploy: apply an approved ecr-bootstrap plan, then build and
                            push the image; no service verification
  --allow-stateful-destroy  allow a plan that deletes or replaces a stateful resource (the human
                            must have approved that replacement explicitly)
  -h, --help                this help

Markers: STEP <name> START | STEP <name> OK | STEP <name> FAIL <reason>; CMD, EVIDENCE, RESULT.
Human-run only: refuses to run when CLAUDECODE is set (P12-R7). Creates the EMR service-linked
role once if it is missing (idempotent). HEAD must be the plan's commit (source_git_sha) or a
descendant that differs only under docs/agent-runs/; the image is built from that commit.
EOF
}

ENV_NAME=""
PLAN_FILE=""
PLAN_SHA=""
EXPECT_ACCOUNT=""
BOOTSTRAP=false
ALLOW_STATEFUL=false
# Set by sc_checkout_commit (printf -v).
SRC_DIR=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)            [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_NAME="$2"; shift 2 ;;
    --plan-file)      [[ $# -ge 2 ]] || { usage >&2; exit 2; }; PLAN_FILE="$2"; shift 2 ;;
    --plan-sha256)    [[ $# -ge 2 ]] || { usage >&2; exit 2; }; PLAN_SHA="$2"; shift 2 ;;
    --expect-account) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; EXPECT_ACCOUNT="$2"; shift 2 ;;
    --bootstrap-ecr)  BOOTSTRAP=true; shift ;;
    --allow-stateful-destroy) ALLOW_STATEFUL=true; shift ;;
    -h|--help)        usage; exit 0 ;;
    *)                usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init

sc_step args
sc_check_env "$ENV_NAME"
if [[ -z "$PLAN_FILE" || -z "$PLAN_SHA" || -z "$EXPECT_ACCOUNT" ]]; then
  usage >&2
  sc_fail "--plan-file, --plan-sha256, and --expect-account are required" 2
fi
if [[ ! -f "$PLAN_FILE" ]]; then
  sc_fail "plan file not found: $PLAN_FILE" 2
fi
PLAN_FILE="$(sc_abs_path "$PLAN_FILE")"
sc_log "mode=$(if [[ "$BOOTSTRAP" == true ]]; then printf bootstrap-ecr; else printf deploy; fi) env=$ENV_NAME plan=$PLAN_FILE"

sc_step tools
sc_require_tools git terraform jq aws docker sbt curl awk

sc_step region
sc_guard_region

sc_step credentials
sc_guard_credentials

sc_step account
sc_expect_account "$EXPECT_ACCOUNT"

sc_step plan-verify
sc_tf_init
PLAN_JSON="$(sc_tmpfile plan-json)"
# Empty image tag: the plan's image_tag must equal its own source_git_sha.
sc_verify_plan_common "$PLAN_FILE" "$PLAN_SHA" "" "$ENV_NAME" "$EXPECT_ACCOUNT" "$PLAN_JSON"
GIT_SHA="$(sc_plan_var "$PLAN_JSON" source_git_sha)"
sc_log "planned commit (source_git_sha = image_tag)=$GIT_SHA"
DELETES="$(jq -r --arg re "$SC_STATEFUL_TYPES_RE" "$SC_JQ_DELETES" "$PLAN_JSON")"
if [[ -n "$DELETES" ]]; then
  printf 'RESULT plan deletes or replaces:\n%s\n' "$DELETES"
fi
STATEFUL_N="$(jq -r --arg re "$SC_STATEFUL_TYPES_RE" '[.resource_changes[]? | select((.change.actions | index("delete")) and (.type | test($re)))] | length' "$PLAN_JSON")"
if [[ "$STATEFUL_N" != 0 && "$ALLOW_STATEFUL" != true ]]; then
  sc_fail "the plan deletes or replaces $STATEFUL_N stateful resource(s); pass --allow-stateful-destroy only with explicit human approval of each"
fi
if [[ "$BOOTSTRAP" == true ]]; then
  OTHER="$(jq -r '[.resource_changes[]? | select(.change.actions != ["no-op"] and .change.actions != ["read"])
    | select(((.type == "aws_ecr_repository" or .type == "aws_ecr_lifecycle_policy") and .change.actions == ["create"]) | not)
    | "\(.address) \(.change.actions | join(","))"] | join("; ")' "$PLAN_JSON")"
  if [[ -n "$OTHER" ]]; then
    sc_fail "a bootstrap plan may only create the ECR repository and its lifecycle policy; it also has: $OTHER"
  fi
fi
REPO_NAME="$(jq -r '[.resource_changes[]? | select(.address == "module.runtime.aws_ecr_repository.services") | (.change.after.name // .change.before.name)][0] // empty' "$PLAN_JSON")"
if [[ -z "$REPO_NAME" ]]; then
  sc_fail "the plan does not contain module.runtime.aws_ecr_repository.services"
fi
sc_log "ECR repository=$REPO_NAME"

sc_step git
sc_require_plan_commit "$GIT_SHA"

if [[ "$BOOTSTRAP" != true ]]; then
  CLUSTER="$(jq -r '[.resource_changes[]? | select(.address == "module.runtime.aws_ecs_cluster.this") | (.change.after.name // .change.before.name)][0] // empty' "$PLAN_JSON")"
  SERVICE="$(jq -r '[.resource_changes[]? | select(.address == "module.runtime.aws_ecs_service.query") | (.change.after.name // .change.before.name)][0] // empty' "$PLAN_JSON")"
  if [[ -z "$CLUSTER" || -z "$SERVICE" ]]; then
    sc_fail "the plan does not name the ECS cluster and query service"
  fi
  sc_log "ECS cluster=$CLUSTER service=$SERVICE"

  sc_step image-build
  sc_ecr_repository_uri REPO_URI "$REPO_NAME"
  sc_ecr_image_digest EXISTING "$REPO_NAME" "$GIT_SHA"
  if [[ -n "$EXISTING" && "$EXISTING" != None ]]; then
    sc_result "image $REPO_URI:$GIT_SHA already in ECR (digest $EXISTING); build skipped"
  else
    sc_checkout_commit SRC_DIR "$GIT_SHA"
    sc_build_image "$REPO_URI:$GIT_SHA" "$GIT_SHA" "$SRC_DIR"
  fi

  sc_step image-push
  if [[ -n "$EXISTING" && "$EXISTING" != None ]]; then
    sc_result "push skipped: the immutable tag $GIT_SHA exists"
  else
    sc_ecr_push "$REPO_NAME" "$REPO_URI" "$GIT_SHA"
  fi
fi

sc_step emr-service-linked-role
# Idempotent one-time step (human-rulings-02 item 2). IAM is global; the call is made once.
readonly EMR_SLR_SERVICE=elasticmapreduce.amazonaws.com
readonly EMR_SLR_NAME=AWSServiceRoleForEMRCleanup
SLR_OUT=""
SLR_ERR=""
if sc_try SLR_OUT SLR_ERR aws iam create-service-linked-role --aws-service-name "$EMR_SLR_SERVICE" --output json; then
  sc_log "created the service-linked role: $(jq -r '.Role.Arn // "unknown"' <<<"$SLR_OUT")"
elif [[ "$SLR_ERR" == *InvalidInput* && "$SLR_ERR" == *"has been taken in this account"* ]]; then
  sc_log "the service-linked role for $EMR_SLR_SERVICE already exists (InvalidInput: has been taken in this account); confirming read-only"
else
  printf 'EVIDENCE command: aws iam create-service-linked-role --aws-service-name %s\n' "$EMR_SLR_SERVICE" >&2
  printf 'EVIDENCE stderr: %s\n' "$SLR_ERR" >&2
  printf 'EVIDENCE stdout: %s\n' "$SLR_OUT" >&2
  sc_fail "create-service-linked-role failed with an error other than 'has been taken in this account'"
fi
sc_capture SLR_ROLE aws iam get-role --role-name "$EMR_SLR_NAME" --query '[Role.Arn,Role.Path]' --output json
SLR_PATH="$(jq -r '.[1] // empty' <<<"$SLR_ROLE")"
if [[ "$SLR_PATH" != "/aws-service-role/$EMR_SLR_SERVICE/" ]]; then
  printf 'EVIDENCE get-role: %s\n' "$SLR_ROLE" >&2
  sc_fail "role $EMR_SLR_NAME has path '$SLR_PATH', expected /aws-service-role/$EMR_SLR_SERVICE/"
fi
sc_result "EMR service-linked role present: $(jq -r '.[0]' <<<"$SLR_ROLE")"

sc_step apply
# Exactly the approved saved plan; Terraform refuses it if the state changed since the plan.
sc_run terraform -chdir="$SC_TF_DIR" apply -input=false "$PLAN_FILE"

if [[ "$BOOTSTRAP" == true ]]; then
  sc_step image-build
  sc_ecr_repository_uri REPO_URI "$REPO_NAME"
  sc_checkout_commit SRC_DIR "$GIT_SHA"
  sc_build_image "$REPO_URI:$GIT_SHA" "$GIT_SHA" "$SRC_DIR"
  sc_step image-push
  sc_ecr_push "$REPO_NAME" "$REPO_URI" "$GIT_SHA"
  sc_step_done
  sc_result "bootstrap complete: $REPO_URI:$GIT_SHA is in ECR"
  sc_result "next: the human runs scripts/plan.sh --env $ENV_NAME --phase <NN> (full plan), approves it, then scripts/deploy.sh without --bootstrap-ecr"
  exit 0
fi

sc_step verify
OUTPUTS="$(sc_tmpfile outputs)"
sc_tf_outputs "$OUTPUTS"
API="$(sc_out "$OUTPUTS" api_endpoint)"
OUT_TAG="$(sc_out "$OUTPUTS" image_tag)"
if [[ "$OUT_TAG" != "$GIT_SHA" ]]; then
  sc_fail "terraform output image_tag is $OUT_TAG after the apply, expected $GIT_SHA"
fi
sc_verify_revision "$CLUSTER" "$SERVICE" "$GIT_SHA" "$API"

sc_step_done
sc_result "deploy complete: env=$ENV_NAME sha=$GIT_SHA plan_sha256=$PLAN_SHA api=$API"
