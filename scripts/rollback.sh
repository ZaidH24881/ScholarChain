#!/usr/bin/env bash
# scripts/rollback.sh: roll the query, graph, and evidence services back to an earlier image by
# applying one human-approved saved plan, then verify the deployed revision of each.
#
# Owner (author): infra-engineer. Executor: the human only, outside Claude Code, with --env
# (script-authority table: none). It changes AWS state, so it refuses to run when CLAUDECODE is set,
# in every mode including --dry-run and --help (exit 4). Agents prepare the command line: an
# incident-responder may recommend a rollback, the orchestrator routes it through /rollback, and
# deploy-engineer runs scripts/verify-release-tree.sh, prepares the exact command, and verifies the
# result.
#
# How a rollback plan is made: the human runs
#   scripts/plan.sh --env dev --phase <NN> --image-tag <earlier 40-hex sha> --expect-account <id>
# at the current HEAD from a clean tree, reviews that plan, and writes and commits the approval
# record releases/approvals/<env>-<plan-sha12>.md (the same mechanism as deploy.sh, P13-R3).
#
# Steps (markers STEP <name> START | OK | FAIL <reason> | DRY-RUN <action>):
#   guard, args, tools, region, credentials, git-tree, target-services, plan-checksum,
#   plan-verify  the plan's image_tag equals --to-sha; source_git_clean = true; environment,
#                Region, allowed_account_ids, and deployment_trusted_role_arns match; the plan
#                changes only the ECS task definition and service: aws_ecs_service may only be
#                updated in place; aws_ecs_task_definition may be created or replaced (a new
#                revision; the replaced revision is deregistered, which is how Terraform changes a
#                task definition). Any other change, and any delete of any other resource, is
#                refused. Nothing is planned again;
#   release-tree the same sc_verify_release_tree as deploy.sh (approval record committed and
#                unmodified; HEAD is the plan's source_git_sha or a descendant whose commits touch
#                only docs/agent-runs/ and that record; changes only under docs/agent-runs/);
#   account, image-check (the image <ecr repository uri>:<to-sha> exists in ECR; nothing is built
#   or pushed), apply (then the state backup), outputs, verify (the same revision verification as
#   deploy.sh), record.
#
# Plan file (P13-1-B08-5): copied ONCE at step plan-checksum into the mode-700 temporary
# directory of this run; the checksum, terraform show, and terraform apply use only that copy.
#
# Outputs file (P13-1-B08-4): after a successful apply, step outputs writes the non-sensitive
# Terraform outputs (entries with "sensitive": false) to target/deploy/<env>-terraform-outputs.json,
# replacing the previous copy; sensitive outputs are dropped, only their names are printed. It is
# the --terraform-outputs input of smoke-test.sh, run-experiment.sh, archive-evidence.sh, and
# run-bounded-pipeline.sh. If terraform output -json fails after a successful apply, any previous
# copy is renamed to <file>.stale-<utc> with a WARN, so it cannot be mistaken for current. The
# same happens when the apply itself fails, times out, or is interrupted (sc_tf_apply, P13-3-1).
# Interrupt with Terraform exit 0 (a TERM to the script is not forwarded, so Terraform may finish
# the apply): chosen behaviour is exit 1 with a WARN that the apply completed but the outputs file
# and the rollback record were NOT written, and how to review the outputs and re-run verification
# (a new no-change plan, approved and applied). The post-apply steps are not run, because the
# signal asked the script to stop and those steps call AWS for up to 20 minutes.
#
# State (human ruling Q3; orchestrator default): after the apply, whether it succeeded, failed,
# timed out (terraform apply gets SIGTERM only on expiry, never SIGKILL, and the backup runs after
# it stops), or was interrupted by INT or TERM (the signal is not forwarded; the script waits until
# Terraform has exited, backs up the state, then exits 1; P13-3-3), the local state is copied to
# ~/scholarchain-tfstate-backups/<env>-<utc>-<sha12>-rollback.tfstate (mode 600, directory 700);
# RESULT state_backup=<path> sha256=<hex>.
#
# Baked data (Phase 14): rollback.sh builds and pushes nothing; it returns the service to an image
# already in ECR, which deploy.sh pushed after checking that image's package manifest against its
# load approval record. So rollback.sh has no package manifest and no load-approval check of its
# own. Revision check (step verify): every container of every RUNNING task must run the tag
# --to-sha AND report the ECR digest of that tag read at step image-check
# (containers[].imageDigest), not only a matching tag suffix.
#
# Reader services (Phase 15). An image rollback keeps the current configuration, in which graph and
# evidence are separate services. So the script refuses (exit 4):
#   - step target-services (local, dry run included): a --to-sha whose commit is not in this
#     repository, or whose tree has no infra/terraform/modules/runtime/readers.tf: an image from
#     before the reader services does not serve their roles with this configuration. Going back
#     that far needs a deploy of a commit that also restores the configuration (scripts/deploy.sh
#     of that commit), not an image rollback;
#   - step plan-verify: a plan that does not keep both reader services (a state or configuration
#     without them, or a plan that creates or deletes one; use scripts/deploy.sh).
# Step verify runs the revision check and the same rollout check as deploy.sh (verify_service) for
# query, graph, and evidence; a failed or incomplete rollout of any of them exits 1.
#
# Record: releases/deployments/<env>-<utc>-<to-sha12>.json, kind "rollback", schema
# scholarchain.deployment-record/3 (with credential_mode: "profile:<name>" or "env"; Phase 15 adds
# only ecs.services, as in deploy.sh; the older ecs.* fields describe the query service). The human
# commits it before the next plan.
#
# --dry-run: every local check (arguments, tools, Region variables, dirty tree, plan sha256,
# approval record, release tree) runs; terraform show, AWS calls, the apply, and HTTP requests are
# printed as DRY-RUN. The planned commit comes from the approval record. Exit 0, or 4 on refusal.
#
# Rollback behaviour of rollback.sh itself: a failed apply leaves Terraform's partial state (backed
# up); the human re-plans from the current HEAD and approves a new plan. Nothing is retried.
#
# Exit codes: 0 success; 1 failure; 2 usage; 3 missing prerequisite; 4 refused by policy.
# Environment variables (names only): SC_AWS_PROFILE (profile mode, human ruling C1: a
# credential_process profile name, ^[A-Za-z0-9_.-]{1,64}$; AWS_PROFILE is exported for every aws
# and terraform call and any exported AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY,
# AWS_SESSION_TOKEN, and AWS_CREDENTIAL_EXPIRATION are cleared for the run), or, without it (env
# mode), AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY, AWS_SESSION_TOKEN (not needed for --dry-run);
# AWS_REGION and AWS_DEFAULT_REGION, if set, must be us-east-2. Both modes: temporary credentials
# only (AKIA refused, exit 4; in profile mode a missing session token exits 4; a malformed
# SC_AWS_PROFILE exits 2), the caller account must equal --expect-account (exit 4), and the log
# prints "[rollback] credential mode: profile (<name>)" or "[rollback] credential mode: env".

set -Eeuo pipefail
IFS=$'\n\t'

if [[ -n "${CLAUDECODE+x}" ]]; then
  printf 'STEP guard START\n'
  printf 'STEP guard FAIL CLAUDECODE is set: rollback.sh is human-only and refuses agent-invoked runs in every mode, including --dry-run and --help; the human runs it outside Claude Code\n' >&2
  exit 4
fi

SC_SCRIPT=rollback
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"

# /2 (Phase 14, P14-1-6): the same schema as deploy.sh's records; adds "data" (null here:
# rollback.sh packages nothing) and image.running_digest_verified to /1.
# /3 (Phase 14, human ruling C1): adds credential_mode ("profile:<name>" or "env").
readonly RECORD_SCHEMA=scholarchain.deployment-record/3
# Rollout check of each service after ecs wait services-stable (seconds).
readonly ROLLOUT_WAIT=300
readonly ROLLOUT_POLL=10
# Present in every commit whose configuration and image have the graph and evidence services.
readonly READERS_FILE=infra/terraform/modules/runtime/readers.tf

usage() {
  cat <<'EOF'
Usage: scripts/rollback.sh --env <name> --to-sha <40-hex> --plan-file <path>
                           --approved-plan-sha256 <hex> --expect-account <id> [--dry-run]

Required:
  --env <name>                   approved environment (dev)
  --to-sha <40-hex>              the earlier Git SHA whose image the service returns to
  --plan-file <path>             the approved rollback plan (scripts/plan.sh --image-tag <to-sha>)
  --approved-plan-sha256 <hex>   its approved sha256 (plan_file_sha256=)
  --expect-account <id>          the 12-digit account the caller must be in

Options:
  --dry-run                      local checks only; every AWS and apply step printed as DRY-RUN
  -h, --help                     this help

Human-run only: refuses to run when CLAUDECODE is set (every mode). Needs the committed approval
record releases/approvals/<env>-<plan-sha12>.md.
Credentials: SC_AWS_PROFILE=<profile> (profile mode: a credential_process profile; exported keys
are cleared for the run) or exported temporary credentials (env mode). Temporary credentials only,
AKIA refused. Log line: credential mode: profile (<name>) | env.
Exit codes: 0 OK, 1 failure, 2 usage, 3 missing prerequisite, 4 refused.
EOF
}

ENV_NAME=""
TO_SHA=""
PLAN_FILE=""
PLAN_SHA=""
EXPECT_ACCOUNT=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)                  [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_NAME="$2"; shift 2 ;;
    --to-sha)               [[ $# -ge 2 ]] || { usage >&2; exit 2; }; TO_SHA="$2"; shift 2 ;;
    --plan-file)            [[ $# -ge 2 ]] || { usage >&2; exit 2; }; PLAN_FILE="$2"; shift 2 ;;
    --approved-plan-sha256) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; PLAN_SHA="$2"; shift 2 ;;
    --expect-account)       [[ $# -ge 2 ]] || { usage >&2; exit 2; }; EXPECT_ACCOUNT="$2"; shift 2 ;;
    --dry-run)              SC_DRY_RUN=true; shift ;;
    -h|--help)              usage; exit 0 ;;
    *)                      usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init
START_UTC="$(sc_utc)"

sc_step args
sc_check_env "$ENV_NAME"
if [[ -z "$TO_SHA" || -z "$PLAN_FILE" || -z "$PLAN_SHA" || -z "$EXPECT_ACCOUNT" ]]; then
  usage >&2
  sc_fail "--to-sha, --plan-file, --approved-plan-sha256, and --expect-account are required" 2
fi
if [[ ! "$TO_SHA" =~ $SC_SHA_RE ]]; then
  sc_fail "--to-sha must be a full 40-character lower-case Git SHA" 2
fi
if [[ ! "$PLAN_SHA" =~ $SC_HEX256_RE ]]; then
  sc_fail "--approved-plan-sha256 must be 64 lower-case hex characters" 2
fi
if [[ ! "$EXPECT_ACCOUNT" =~ $SC_ACCOUNT_RE ]]; then
  sc_fail "--expect-account must be 12 digits" 2
fi
sc_log "dry_run=$SC_DRY_RUN env=$ENV_NAME to-sha=$TO_SHA plan=$PLAN_FILE"

sc_step tools
sc_require_tools git jq awk
if [[ "$SC_DRY_RUN" != true ]]; then
  sc_require_tools terraform aws curl
fi

sc_step region
sc_guard_region

sc_step credentials
if [[ "$SC_DRY_RUN" == true ]]; then
  sc_guard_credentials dry-run
else
  sc_guard_credentials
fi

sc_step git-tree
sc_require_tree_clean_outside_evidence

sc_step target-services
if ! git cat-file -e "${TO_SHA}^{commit}" 2>/dev/null; then
  sc_fail "--to-sha $TO_SHA is not a commit of this repository, so it cannot be checked for the graph and evidence services" 4
fi
if ! git cat-file -e "${TO_SHA}:${READERS_FILE}" 2>/dev/null; then
  sc_fail "--to-sha $TO_SHA is from before the graph and evidence services (no $READERS_FILE in it): an image rollback keeps the current configuration, which that image does not serve; restore the configuration in a new commit and deploy that commit instead" 4
fi
sc_log "rollback target $TO_SHA has the graph and evidence services"

sc_step plan-checksum
if [[ ! -f "$PLAN_FILE" || -L "$PLAN_FILE" ]]; then
  sc_fail "plan file not found or a symbolic link: $PLAN_FILE" 2
fi
PLAN_SOURCE="$(sc_abs_path "$PLAN_FILE")"
# One copy into the mode-700 SC_TMP; the checksum, show, and apply use only the copy (B08-5).
sc_private_plan_copy "$PLAN_SOURCE" PLAN_FILE
sc_verify_plan_checksum "$PLAN_FILE" "$PLAN_SHA"

sc_step plan-verify
PLAN_JSON="$(sc_tmpfile plan-json)"
NORMALIZED_DIGEST=""
REPO_NAME=""
CLUSTER=""
SERVICE=""
GRAPH_SERVICE=""
EVIDENCE_SERVICE=""
if [[ "$SC_DRY_RUN" == true ]]; then
  sc_dry_cmd terraform -chdir="$SC_TF_DIR" init -input=false -lockfile=readonly
  sc_dry_cmd terraform -chdir="$SC_TF_DIR" show -json "$PLAN_FILE"
  sc_dry_note "check: image_tag=$TO_SHA; source_git_clean=true; environment=$ENV_NAME; region=$SC_REGION; allowed_account_ids=[$EXPECT_ACCOUNT]; only an in-place update of aws_ecs_service and a create or replace of aws_ecs_task_definition"
  sc_record_source_sha CONFIG_SHA "$ENV_NAME" "$PLAN_SHA"
  if [[ -z "$CONFIG_SHA" ]]; then
    sc_warn "dry run: the approval record holds no source_git_sha line; the release-tree step refuses"
    CONFIG_SHA="0000000000000000000000000000000000000000"
  fi
  sc_log "dry run: planned configuration commit (from the approval record)=$CONFIG_SHA"
else
  sc_tf_init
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
    sc_fail "a rollback plan may change only the ECS task definition and service; refused changes: $REFUSED" 4
  fi
  CHANGED="$(jq -r '[.resource_changes[]? | select(.change.actions != ["no-op"] and .change.actions != ["read"])] | length' "$PLAN_JSON")"
  if [[ "$CHANGED" == 0 ]]; then
    sc_warn "the plan changes nothing: the service may already run $TO_SHA"
  fi
  REPO_NAME="$(jq -r '[.resource_changes[]? | select(.address == "module.runtime.aws_ecr_repository.services") | (.change.after.name // .change.before.name)][0] // empty' "$PLAN_JSON")"
  CLUSTER="$(jq -r '[.resource_changes[]? | select(.address == "module.runtime.aws_ecs_cluster.this") | (.change.after.name // .change.before.name)][0] // empty' "$PLAN_JSON")"
  SERVICE="$(jq -r '[.resource_changes[]? | select(.address == "module.runtime.aws_ecs_service.query") | (.change.after.name // .change.before.name)][0] // empty' "$PLAN_JSON")"
  if [[ -z "$REPO_NAME" || -z "$CLUSTER" || -z "$SERVICE" ]]; then
    sc_fail "the plan does not name the ECR repository, ECS cluster, and query service" 4
  fi
  # Both readers must exist before and after (an in-place update or no change).
  GRAPH_SERVICE="$(jq -r '[.resource_changes[]? | select(.address == "module.runtime.aws_ecs_service.reader[\"graph\"]" and .change.before != null) | .change.after.name][0] // empty' "$PLAN_JSON")"
  EVIDENCE_SERVICE="$(jq -r '[.resource_changes[]? | select(.address == "module.runtime.aws_ecs_service.reader[\"evidence\"]" and .change.before != null) | .change.after.name][0] // empty' "$PLAN_JSON")"
  if [[ -z "$GRAPH_SERVICE" || -z "$EVIDENCE_SERVICE" ]]; then
    sc_fail "the plan does not keep both existing reader services (graph='$GRAPH_SERVICE' evidence='$EVIDENCE_SERVICE'): the state or configuration has no such service, so this is not an image rollback; use scripts/deploy.sh" 4
  fi
  sc_log "reader services: graph=$GRAPH_SERVICE evidence=$EVIDENCE_SERVICE"
  NORMALIZED_DIGEST="$(sc_plan_normalized "$PLAN_JSON" "$(sc_tmpfile plan-normalized)")"
  sc_log "ECR repository=$REPO_NAME ECS cluster=$CLUSTER service=$SERVICE plan_normalized_digest=$NORMALIZED_DIGEST"
fi

sc_step release-tree
sc_verify_release_tree "$ENV_NAME" "$CONFIG_SHA" "$PLAN_SHA"
if [[ "$SC_APPROVAL_ACCOUNT" != "$EXPECT_ACCOUNT" ]]; then
  sc_fail "approval record account $SC_APPROVAL_ACCOUNT does not match --expect-account $EXPECT_ACCOUNT" 4
fi

sc_step account
if [[ "$SC_DRY_RUN" == true ]]; then
  sc_dry_cmd aws sts get-caller-identity --region "$SC_REGION" --query Account --output text
else
  sc_expect_account "$EXPECT_ACCOUNT"
fi

sc_step image-check
DIGEST=""
REPO_URI=""
if [[ "$SC_DRY_RUN" == true ]]; then
  sc_dry_cmd aws ecr describe-repositories --region "$SC_REGION" --repository-names "<plan repository>" --query 'repositories[0].repositoryUri' --output text
  sc_dry_cmd aws ecr describe-images --region "$SC_REGION" --repository-name "<plan repository>" --image-ids "imageTag=$TO_SHA" --query 'imageDetails[0].imageDigest' --output text
else
  sc_ecr_repository_uri REPO_URI "$REPO_NAME"
  sc_ecr_image_digest DIGEST "$REPO_NAME" "$TO_SHA"
  if [[ -z "$DIGEST" ]]; then
    sc_fail "image $REPO_URI:$TO_SHA does not exist in ECR; a rollback target must have been pushed" 4
  fi
  sc_log "rollback image $REPO_URI:$TO_SHA digest $DIGEST"
fi

sc_step apply
if [[ "$SC_DRY_RUN" == true ]]; then
  sc_dry_cmd terraform -chdir="$SC_TF_DIR" apply -input=false "$PLAN_FILE"
  sc_dry_note "then back up $SC_STATE_FILE to ~/$SC_STATE_BACKUP_DIR_NAME/${ENV_NAME}-<utc>-${TO_SHA:0:12}-rollback.tfstate and print RESULT state_backup=<path> sha256=<hex>, after a successful, failed, timed-out, or interrupted (INT or TERM, not forwarded; exit 1) apply"
else
  sc_tf_apply "$PLAN_FILE" "$ENV_NAME" "$TO_SHA" rollback
fi

sc_step outputs
OUTPUTS=""
if [[ "$SC_DRY_RUN" == true ]]; then
  sc_dry_cmd terraform -chdir="$SC_TF_DIR" output -json
  sc_dry_note "write the outputs with sensitive=false to $(sc_outputs_file_path "$ENV_NAME") (replacing the previous copy); print only the names of dropped sensitive outputs"
else
  OUTPUTS="$(sc_tmpfile outputs)"
  # The env argument retires a previous outputs file if terraform output fails (stale-file risk).
  sc_tf_outputs "$OUTPUTS" "" "$ENV_NAME"
  sc_save_outputs "$OUTPUTS" "$ENV_NAME"
fi

# verify_service <key> <service> <git sha> <api endpoint> <image digest>: sc_verify_revision (wait
# services-stable, image tag, digest, task definition of every running task), then the bounded
# rollout check, then one entry in SERVICES_JSON. Read-only. Any failure ends the script (exit 1).
# The same function is in deploy.sh.
SERVICES_JSON='[]'
verify_service() {
  local key="$1" name="$2" sha="$3" api="$4" digest="$5"
  local info td family latest rollout desired running pending count deadline now
  SC_VERIFY_TASK_DEFINITION=""
  SC_VERIFY_RUNNING=""
  SC_VERIFY_DIGEST=""
  sc_log "verifying service $key ($name)"
  sc_verify_revision "$CLUSTER" "$name" "$sha" "$api" "$digest"
  td="$SC_VERIFY_TASK_DEFINITION"
  family="${td##*/}"
  family="${family%:*}"
  sc_capture latest aws ecs describe-task-definition --region "$SC_REGION" --task-definition "$family" \
    --query 'taskDefinition.taskDefinitionArn' --output text
  if [[ "$td" != "$latest" ]]; then
    sc_fail "service $key ($name) runs $td, but the latest ACTIVE revision of $family is $latest (a circuit-breaker rollback, or a revision registered outside Terraform)"
  fi
  deadline=$(($(date +%s) + ROLLOUT_WAIT))
  while :; do
    sc_capture info aws ecs describe-services --region "$SC_REGION" --cluster "$CLUSTER" --services "$name" --output json
    rollout="$(jq -r '[.services[0].deployments[]? | select(.status == "PRIMARY") | .rolloutState][0] // "UNKNOWN"' <<<"$info")"
    count="$(jq -r '.services[0].deployments // [] | length' <<<"$info")"
    desired="$(jq -r '.services[0].desiredCount // 0' <<<"$info")"
    running="$(jq -r '.services[0].runningCount // 0' <<<"$info")"
    pending="$(jq -r '.services[0].pendingCount // 0' <<<"$info")"
    sc_log "service $key rollout=$rollout deployments=$count desired=$desired running=$running pending=$pending"
    if [[ "$(jq -r '.services[0].taskDefinition // empty' <<<"$info")" != "$td" ]]; then
      sc_fail "service $key ($name) changed its task definition during verification (was $td)"
    fi
    if [[ "$rollout" == COMPLETED && "$count" == 1 ]] && (( desired >= 1 && running >= desired && pending == 0 )); then
      break
    fi
    now="$(date +%s)"
    if [[ "$rollout" == FAILED ]] || (( now >= deadline )); then
      printf 'EVIDENCE %s\n' "$(jq -c '.services[0] | {serviceName, desiredCount, runningCount, pendingCount, deployments: [.deployments[]? | {id, status, rolloutState, rolloutStateReason, taskDefinition, failedTasks}], events: [.events[:5][]? | {createdAt, message}]}' <<<"$info")" >&2
      sc_fail "service $key ($name) rollout did not complete (rollout=$rollout deployments=$count desired=$desired running=$running pending=$pending; bound ${ROLLOUT_WAIT}s)"
    fi
    printf 'RETRY %s service %s rollout=%s desired=%s running=%s pending=%s\n' "$(sc_current_step)" "$key" "$rollout" "$desired" "$running" "$pending" >&2
    sleep "$ROLLOUT_POLL"
  done
  SERVICES_JSON="$(jq -c --arg key "$key" --arg service "$name" --arg td "$td" --arg rev "${td##*:}" \
    --argjson desired "$desired" --argjson running "$running" --arg rollout "$rollout" \
    --arg tag "$sha" --arg digest "$SC_VERIFY_DIGEST" \
    '. + [{key: $key, service: $service, task_definition_arn: $td, task_definition_revision: $rev,
           desired_count: $desired, running_count: $running, rollout_state: $rollout,
           image_tag: $tag, running_digest_verified: $digest}]' <<<"$SERVICES_JSON")"
  sc_result "service=$key name=$name rollout=$rollout task_definition=$td desired=$desired running=$running image_tag=$sha image_digest=$SC_VERIFY_DIGEST"
}

sc_step verify
API=""
if [[ "$SC_DRY_RUN" == true ]]; then
  sc_dry_cmd aws ecs wait services-stable --region "$SC_REGION" --cluster "<plan cluster>" --services "<plan service>"
  sc_dry_note "for each of query, graph, evidence:describe-services, describe-task-definition, list-tasks, describe-tasks: every running task on image tag $TO_SHA with imageDigest = the ECR digest of $TO_SHA (step image-check); task definition = latest ACTIVE revision; one deployment, rolloutState COMPLETED, running >= desired >= 1, pending 0 (poll every ${ROLLOUT_POLL}s, at most ${ROLLOUT_WAIT}s); GET <api_endpoint>/healthz answers 200"
else
  API="$(sc_out "$OUTPUTS" api_endpoint)"
  # Query first (sc_verify_revision also checks /healthz, which query serves). The record's query
  # fields read the SC_VERIFY_* globals, so they are restored after the readers.
  verify_service query "$SERVICE" "$TO_SHA" "$API" "$DIGEST"
  Q_TD="$SC_VERIFY_TASK_DEFINITION"
  Q_RUNNING="$SC_VERIFY_RUNNING"
  Q_DIGEST="$SC_VERIFY_DIGEST"
  verify_service graph "$GRAPH_SERVICE" "$TO_SHA" "$API" "$DIGEST"
  verify_service evidence "$EVIDENCE_SERVICE" "$TO_SHA" "$API" "$DIGEST"
  SC_VERIFY_TASK_DEFINITION="$Q_TD"
  SC_VERIFY_RUNNING="$Q_RUNNING"
  SC_VERIFY_DIGEST="$Q_DIGEST"
fi

sc_step record
RECORD="releases/deployments/${ENV_NAME}-$(sc_utc_compact)-${TO_SHA:0:12}.json"
if [[ "$SC_DRY_RUN" == true ]]; then
  sc_dry_note "write $RECORD ($RECORD_SCHEMA, kind rollback, credential_mode $SC_CREDENTIAL_MODE)"
  sc_step_done
  sc_result "dry run complete (rollback): every local check passed; nothing was sent or applied"
  exit 0
fi
TD_REV=""
if [[ -n "$SC_VERIFY_TASK_DEFINITION" ]]; then TD_REV="${SC_VERIFY_TASK_DEFINITION##*:}"; fi
DOC="$(jq -n \
  --arg schema "$RECORD_SCHEMA" --arg env "$ENV_NAME" --arg account "$EXPECT_ACCOUNT" \
  --arg region "$SC_REGION" --arg sha "$CONFIG_SHA" --arg to "$TO_SHA" --arg plan "$PLAN_SOURCE" \
  --arg psha "$PLAN_SHA" --arg pdig "$NORMALIZED_DIGEST" --arg rec "$SC_APPROVAL_RECORD" \
  --arg by "$SC_APPROVAL_BY" --arg autc "$SC_APPROVAL_UTC" --arg repo "$REPO_NAME" --arg uri "$REPO_URI" \
  --arg digest "$DIGEST" --arg td "$SC_VERIFY_TASK_DEFINITION" --arg tdrev "$TD_REV" \
  --arg cluster "$CLUSTER" --arg service "$SERVICE" --arg running "$SC_VERIFY_RUNNING" --arg api "$API" \
  --arg backup "$SC_STATE_BACKUP_PATH" --arg backupsha "$SC_STATE_BACKUP_SHA256" \
  --arg outputs_file "$SC_OUTPUTS_FILE" --arg vdigest "$SC_VERIFY_DIGEST" \
  --arg credential_mode "$SC_CREDENTIAL_MODE" \
  --argjson services "$SERVICES_JSON" \
  --arg start "$START_UTC" --arg end "$(sc_utc)" \
  'def nz: if . == "" then null else . end;
   {schema_version: $schema, kind: "rollback", script: "scripts/rollback.sh", env: $env, account: $account,
    region: $region, source_git_sha: $sha, credential_mode: $credential_mode,
    plan: {file: $plan, file_sha256: $psha, normalized_digest: ($pdig | nz)},
    approval: {record: $rec, approved_by: $by, approved_utc: $autc},
    package_manifest: null,
    data: null,
    image: {ecr_repository: $repo, repository_uri: ($uri | nz), tag: $to, pushed_digest: ($digest | nz),
            running_digest_verified: ($vdigest | nz)},
    terraform_outputs_file: ($outputs_file | nz),
    ecs: {cluster: $cluster, service: $service, task_definition_arn: ($td | nz),
          task_definition_revision: ($tdrev | nz), running_count: (if $running == "" then null else ($running | tonumber) end),
          services: $services},
    api_endpoint: ($api | nz),
    state_backup: {path: ($backup | nz), sha256: ($backupsha | nz)},
    start_utc: $start, end_utc: $end}')"
sc_write_new_json "$RECORD" "$DOC"
sc_step_done
sc_result "rollback record $RECORD sha256=$(sc_sha256 "$RECORD") (commit it before the next plan)"
sc_result "rollback complete: env=$ENV_NAME image=$TO_SHA plan_sha256=$PLAN_SHA api=$API"
