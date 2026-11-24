#!/usr/bin/env bash
# scripts/deploy.sh: apply one human-approved saved plan, push the packaged image, and verify the
# deployed revision.
#
# Owner (author): infra-engineer. Executor: the human only, outside Claude Code, with --env
# (script-authority table: none). It changes AWS state and spends money, so it refuses to run when
# CLAUDECODE is set, in every mode including --dry-run and --help (exit 4). Agents
# (deploy-engineer) prepare the exact command line, run scripts/verify-release-tree.sh (the same
# release-tree function), and read and verify the output.
#
# Approval mechanism (P13-R3, human ruling Q1). deploy.sh applies only when ALL of these hold;
# any mismatch is refused with exit 4:
#   - the plan file's sha256 equals --approved-plan-sha256;
#   - the approval record releases/approvals/<env>-<plan-sha12>.md (written and committed by the
#     human; agents never write it) is committed at HEAD and unmodified, and holds the lines
#     plan_sha256, env, account, region (us-east-2), source_git_sha, approved_by, approved_utc,
#     each matching the plan and this run;
#   - the plan was made by scripts/plan.sh from a clean tree (source_git_clean = true), its
#     image_tag is its source_git_sha, and its environment, Region, allowed_account_ids, and
#     deployment_trusted_role_arns match;
#   - the release-tree rule: HEAD is the plan's source_git_sha, or a descendant whose every later
#     commit and net diff touch only docs/agent-runs/ and exactly that approval record; modified
#     or untracked files only under docs/agent-runs/ (sc_verify_release_tree, shared with
#     rollback.sh and verify-release-tree.sh);
#   - the caller account equals --expect-account and the record's account; the Region is
#     us-east-2 (any other AWS_REGION or AWS_DEFAULT_REGION is refused); static AKIA keys refused;
#   - the package manifest (P13-1-B08-3) is exactly target/package/<sha12>/package-manifest.json
#     of this repository, where <sha12> is the first 12 characters of the plan's source_git_sha
#     (the Git commit package.sh built; not the plan file's sha256); any other path, including a
#     -dirty directory, is refused; it is
#     releasable, not dirty, and its git_sha is the plan's source_git_sha; and the image itself,
#     not only the manifest, is checked in the local Docker daemon (sc_verify_packaged_image): the
#     manifest's image_id carries the labels org.scholarchain.releasable=true,
#     org.scholarchain.dirty=false, and org.scholarchain.git-sha=<plan source_git_sha> (set by
#     scripts/package.sh), and the local tag scholarchain-<env>-services:<sha> (no -dirty)
#     resolves to that same image ID. These checks are local, so they run in --dry-run too;
#   - the baked data (Phase 14, E1 ruling 1b; prep-interfaces.md sections 6 and 7): the manifest
#     (schema scholarchain.package-manifest/2) has a non-null "data" object with run_id
#     (run-<32 hex>), load_manifest_sha256, and data_index_sha256 (64 hex); the load approval
#     record releases/approvals/<env>-load-<run_id>.md (human-owned) is committed at HEAD and
#     unmodified and holds run_id, load_manifest_sha256, data_index_sha256, env, approved_by, and
#     approved_utc, the first four equal to the manifest's values (sc_check_load_approval); and
#     the image's own labels org.scholarchain.data-run-id, org.scholarchain.data-load-manifest-
#     sha256, and org.scholarchain.data-index-sha256 equal them too. A package without data, a
#     missing, uncommitted, or modified record, or any differing value is refused with exit 4, in
#     --dry-run too, and in --bootstrap-ecr mode too (the same package mechanism);
#   - no stateful resource is deleted or replaced unless --allow-stateful-destroy is given.
#
# Plan file (P13-1-B08-5): the --plan-file is copied ONCE, at step plan-checksum, into the
# mode-700 temporary directory of this run (SC_TMP); the checksum, terraform show, and terraform
# apply all use that private copy, so a change to the original during the run (for example during
# the image push) has no effect. The deployment record names the original path.
#
# Image: the packaged local image (package-manifest.json images[0].image_id) is tagged
# <ecr repository uri>:<source sha> and pushed (no rebuild), so what was packaged is what is
# deployed. An existing immutable tag is not pushed again, but only when its digest is the
# packaged image (P13-1-B08-6: the local RepoDigests entry, the manifest digest, or the manifest's
# config digest must match the local image ID); a different image under the tag is refused with
# exit 4. The digest actually in ECR is recorded.
#
# Outputs file (P13-1-B08-4): after a successful apply, step outputs writes the non-sensitive
# Terraform outputs (terraform output -json entries with "sensitive": false) to
# target/deploy/<env>-terraform-outputs.json, replacing the previous copy; sensitive outputs are
# dropped and only their names are printed. This file is the --terraform-outputs input of
# smoke-test.sh, run-experiment.sh, archive-evidence.sh, and run-bounded-pipeline.sh, so no
# agent-run script reads the local state. (No root output in infra/terraform/outputs.tf is
# sensitive today.) In bootstrap mode the file is written when the targeted apply left outputs.
# If terraform output -json fails after a successful apply (or a bootstrap apply leaves no
# outputs), any previous copy is renamed to <file>.stale-<utc> with a WARN, so it cannot be
# mistaken for the current outputs. The same happens when the apply itself fails, times out, or
# is interrupted (sc_tf_apply, P13-3-1). Interrupt with Terraform exit 0 (a TERM to the script is
# not forwarded, so Terraform may finish the apply): chosen behaviour is exit 1 with a WARN that
# the apply completed but the outputs file and the deployment record were NOT written, and how to
# review the outputs and re-run verification (a new no-change plan, approved and deployed). The
# post-apply steps are not run, because the signal asked the script to stop and those steps call
# AWS for up to 20 minutes.
#
# Normal deploy, steps (markers STEP <name> START | OK | FAIL <reason>):
#   guard, args, tools, region, credentials, git-tree, plan-checksum, plan-verify, release-tree,
#   package-manifest, data-approval, account, image-push, emr-service-linked-role, apply,
#   outputs, verify, record.
# Bootstrap (--bootstrap-ecr; first deploy, human ruling Q3 (d)):
#   guard, args, tools, region, credentials, git-tree, plan-checksum, plan-verify, release-tree,
#   package-manifest, data-approval, account, emr-service-linked-role, apply, outputs,
#   image-push, record.
#   The bootstrap plan (scripts/plan.sh --target ecr-bootstrap) may contain only creates of the
#   ECR repository, its lifecycle policy, and the 3 aws_secretsmanager_secret containers (no
#   secret version, no value). The same package manifest mechanism applies.
#
# First-deploy order (Q3 (d), B16-3): (1) plan.sh --target ecr-bootstrap from a clean tree;
# (2) package.sh at that commit; (3) the human writes and commits the approval record;
# (4) deploy.sh --bootstrap-ecr (creates the EMR service-linked role, applies, pushes the image,
# backs up the state); (5) the human puts the 3 secret values outside Claude Code; (6) the human
# commits the bootstrap evidence and the deployment record, runs the full plan.sh from the clean
# tree and package.sh at that commit, and writes and commits the approval record; (7) deploy.sh
# (normal mode). There is no remote-state step: dev uses local state (Q3).
#
# One-time account step (human-rulings-02 item 2): emr-service-linked-role runs
# aws iam create-service-linked-role --aws-service-name elasticmapreduce.amazonaws.com; the
# InvalidInput "has been taken in this account" error counts as success after the read-only
# confirmation aws iam get-role --role-name AWSServiceRoleForEMRCleanup. Not retried.
#
# State (human ruling Q3): the dev state is local (infra/terraform/terraform.tfstate, gitignored;
# no agent reads it). After every apply, whether it succeeded, failed, timed out (SIGTERM only, the
# backup runs after Terraform stopped by itself), or was interrupted by INT or TERM (the script
# does not forward the signal, waits until Terraform has exited, backs up the state, then exits 1;
# P13-3-3), the state is copied to ~/scholarchain-tfstate-backups/<env>-<utc>-<sha12>-deploy.tfstate
# (directory 700, file 600) and RESULT state_backup=<path> sha256=<hex> is printed; the content is
# never printed.
#
# Revision check (step verify, Phase 14): every container of every RUNNING task of the query
# service must run the image tag <sha> AND report the image digest that step image-push pushed or
# found in ECR for the packaged image (containers[].imageDigest), not only a matching tag suffix.
# Phase 15: the same check runs for the query, graph, and evidence services, in that order, followed
# for each by a rollout check (verify_service): exactly one deployment, rolloutState COMPLETED,
# running >= desired >= 1, nothing pending, and the service's task definition is the latest ACTIVE
# revision of its family, so a circuit-breaker rollback to the previous revision is not mistaken for
# success. A FAILED rollout fails at once; otherwise the check polls every 10 s for at most 300 s
# (after ecs wait services-stable, itself bounded by 1200 s). Any failure exits 1 and no deployment
# record is written, as for query before. A plan without all three services is refused (exit 4).
#
# Deployment record: releases/deployments/<env>-<utc>-<sha12>.json (kind deploy or
# bootstrap-ecr): plan file sha256, normalized plan digest, approval record, package manifest
# sha256, the baked data (run ID, load manifest sha256, data index sha256, load approval record,
# its approved_by and approved_utc), ECR repository, tag, and pushed image digest, the digest
# verified on the running tasks, task definition ARN and revision, ECS
# service and running task count, state backup path and sha256, the credential mode
# (credential_mode), start and end UTC. Schema scholarchain.deployment-record/3; Phase 15 adds only
# ecs.services (one entry per verified service: key, service, task definition ARN and revision,
# desired and running count, rollout state, image tag and digest); the older ecs.* fields still
# describe the query service. The human
# commits this record before the next plan and deploy: an untracked file outside docs/agent-runs/
# makes the next plan source_git_clean=false and the release-tree rule refuses it.
#
# --dry-run (P13-R2): every local check runs (arguments, tools, Region variables, the dirty tree,
# the plan sha256, the approval record and the release tree, the package manifest and its local
# image); every AWS call, terraform command (including terraform show -json of the plan, so the
# plan's contents are checked only in the real run), Docker push and login, apply, and HTTP
# request is printed as STEP <name> DRY-RUN and not run. The planned commit is taken from the
# approval record's source_git_sha. Exit 0, or 4 on a refusal.
#
# Timeouts: terraform apply 3600 s (on expiry SIGTERM only, never SIGKILL, so Terraform can write
# its state; the state backup runs after it stops), ecs wait 1200 s, docker push 1800 s, every
# other aws call 120 s (scripts/lib/common.sh). Retries: idempotent reads only, and the push of
# an immutable tag.
#
# Exit codes: 0 success (or a clean dry run); 1 failure; 2 usage; 3 missing prerequisite;
# 4 refused by policy.
#
# Environment variables (names only): SC_AWS_PROFILE (profile mode, human ruling C1: the name of
# a credential_process profile, ^[A-Za-z0-9_.-]{1,64}$; AWS_PROFILE is exported for every aws and
# terraform call and any exported AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY, AWS_SESSION_TOKEN, and
# AWS_CREDENTIAL_EXPIRATION are cleared for the run; the CLI and the Terraform AWS provider renew
# the credentials on expiry, which the full apply needs because Neptune takes 15-25 minutes and an
# exported set lasts about 15), or, without it (env mode), AWS_ACCESS_KEY_ID,
# AWS_SECRET_ACCESS_KEY, AWS_SESSION_TOKEN (exported temporary credentials; not needed for
# --dry-run); optional AWS_REGION and AWS_DEFAULT_REGION (only us-east-2); JAVA_HOME is not
# needed. Both modes: temporary credentials only (AKIA refused, exit 4; in profile mode a missing
# session token exits 4; a malformed SC_AWS_PROFILE exits 2), the caller account must equal
# --expect-account (exit 4), and the log prints "[deploy] credential mode: profile (<name>)" or
# "[deploy] credential mode: env". The record's credential_mode is "profile:<name>" or "env".

set -Eeuo pipefail
IFS=$'\n\t'

if [[ -n "${CLAUDECODE+x}" ]]; then
  printf 'STEP guard START\n'
  printf 'STEP guard FAIL CLAUDECODE is set: deploy.sh is human-only and refuses agent-invoked runs in every mode, including --dry-run and --help; the human runs it outside Claude Code\n' >&2
  exit 4
fi

SC_SCRIPT=deploy
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"

# /2 (Phase 14, P14-1-6): adds the "data" block and image.running_digest_verified to /1.
# /3 (Phase 14, human ruling C1): adds credential_mode ("profile:<name>" or "env").
readonly RECORD_SCHEMA=scholarchain.deployment-record/3
readonly PACKAGE_SCHEMA=scholarchain.package-manifest/2
# Rollout check of each service after ecs wait services-stable (seconds).
readonly ROLLOUT_WAIT=300
readonly ROLLOUT_POLL=10

usage() {
  cat <<'EOF'
Usage: scripts/deploy.sh --env <name> --plan-file <path> --approved-plan-sha256 <hex>
                         --package-manifest <path> --expect-account <id> [options]

Required:
  --env <name>                   approved environment (dev)
  --plan-file <path>             the human-approved saved plan (from scripts/plan.sh)
  --approved-plan-sha256 <hex>   its approved sha256 (plan-summary-NN.txt: plan_file_sha256=)
  --package-manifest <path>      target/package/<sha12>/package-manifest.json (scripts/package.sh)
  --expect-account <id>          the 12-digit account the caller must be in

Options:
  --bootstrap-ecr                first deploy: apply an approved ecr-bootstrap plan (ECR
                                 repository, lifecycle policy, 3 secret containers), then push
                                 the packaged image; no service verification
  --allow-stateful-destroy       allow a plan that deletes or replaces a stateful resource (the
                                 human must have approved that replacement explicitly)
  --dry-run                      run every local check; print every AWS, Docker push, and apply
                                 step as DRY-RUN; send nothing
  -h, --help                     this help

Human-run only: refuses to run when CLAUDECODE is set (every mode). Needs the committed approval
record releases/approvals/<env>-<plan-sha12>.md and the committed load approval record
releases/approvals/<env>-load-<run-id>.md matching the package manifest's data values.
Credentials: SC_AWS_PROFILE=<profile> (profile mode: a credential_process profile, renewed during
long applies; exported keys are cleared for the run) or exported temporary credentials (env
mode). Temporary credentials only, AKIA refused. Log line: credential mode: profile (<name>) | env.
Markers: STEP <name> START | OK | FAIL <reason> | DRY-RUN <action>; CMD, EVIDENCE, RESULT, RETRY.
Exit codes: 0 OK, 1 failure, 2 usage, 3 missing prerequisite, 4 refused.
EOF
}

ENV_NAME=""
PLAN_FILE=""
PLAN_SHA=""
PKG_MANIFEST=""
EXPECT_ACCOUNT=""
BOOTSTRAP=false
ALLOW_STATEFUL=false

while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)                  [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_NAME="$2"; shift 2 ;;
    --plan-file)            [[ $# -ge 2 ]] || { usage >&2; exit 2; }; PLAN_FILE="$2"; shift 2 ;;
    --approved-plan-sha256) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; PLAN_SHA="$2"; shift 2 ;;
    --package-manifest)     [[ $# -ge 2 ]] || { usage >&2; exit 2; }; PKG_MANIFEST="$2"; shift 2 ;;
    --expect-account)       [[ $# -ge 2 ]] || { usage >&2; exit 2; }; EXPECT_ACCOUNT="$2"; shift 2 ;;
    --bootstrap-ecr)        BOOTSTRAP=true; shift ;;
    --allow-stateful-destroy) ALLOW_STATEFUL=true; shift ;;
    --dry-run)              SC_DRY_RUN=true; shift ;;
    -h|--help)              usage; exit 0 ;;
    *)                      usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init
START_UTC="$(sc_utc)"
MODE="$(if [[ "$BOOTSTRAP" == true ]]; then printf bootstrap-ecr; else printf deploy; fi)"

sc_step args
sc_check_env "$ENV_NAME"
if [[ -z "$PLAN_FILE" || -z "$PLAN_SHA" || -z "$PKG_MANIFEST" || -z "$EXPECT_ACCOUNT" ]]; then
  usage >&2
  sc_fail "--plan-file, --approved-plan-sha256, --package-manifest, and --expect-account are required" 2
fi
if [[ ! "$PLAN_SHA" =~ $SC_HEX256_RE ]]; then
  sc_fail "--approved-plan-sha256 must be 64 lower-case hex characters" 2
fi
if [[ ! "$EXPECT_ACCOUNT" =~ $SC_ACCOUNT_RE ]]; then
  sc_fail "--expect-account must be 12 digits" 2
fi
sc_log "mode=$MODE dry_run=$SC_DRY_RUN env=$ENV_NAME plan=$PLAN_FILE package_manifest=$PKG_MANIFEST"

sc_step tools
sc_require_tools git jq docker awk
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

sc_step plan-checksum
if [[ ! -f "$PLAN_FILE" || -L "$PLAN_FILE" ]]; then
  sc_fail "plan file not found or a symbolic link: $PLAN_FILE" 2
fi
PLAN_SOURCE="$(sc_abs_path "$PLAN_FILE")"
# One copy into the mode-700 SC_TMP; every later step uses only the copy (B08-5).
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
  sc_dry_note "check: not errored; source_git_clean=true; image_tag = source_git_sha; environment=$ENV_NAME; region=$SC_REGION; allowed_account_ids=[$EXPECT_ACCOUNT]; deployment_trusted_role_arns are role ARNs of $EXPECT_ACCOUNT; no stateful delete or replace$(if [[ "$ALLOW_STATEFUL" == true ]]; then printf ' (allowed by --allow-stateful-destroy)'; fi)$(if [[ "$BOOTSTRAP" == true ]]; then printf '; only creates of aws_ecr_repository, aws_ecr_lifecycle_policy, and 3 aws_secretsmanager_secret'; fi)"
  sc_dry_note "compute the normalized plan digest (sc_plan_normalized) for the deployment record"
  sc_record_source_sha GIT_SHA "$ENV_NAME" "$PLAN_SHA"
  if [[ -z "$GIT_SHA" ]]; then
    sc_warn "dry run: the approval record holds no source_git_sha line; the release-tree step refuses"
    GIT_SHA="0000000000000000000000000000000000000000"
  fi
  sc_log "dry run: planned commit (from the approval record's source_git_sha)=$GIT_SHA"
else
  sc_tf_init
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
    sc_fail "the plan deletes or replaces $STATEFUL_N stateful resource(s); pass --allow-stateful-destroy only with explicit human approval of each" 4
  fi
  if [[ "$BOOTSTRAP" == true ]]; then
    OTHER="$(jq -r '[.resource_changes[]? | select(.change.actions != ["no-op"] and .change.actions != ["read"])
      | select(((.type == "aws_ecr_repository" or .type == "aws_ecr_lifecycle_policy" or .type == "aws_secretsmanager_secret") and .change.actions == ["create"]) | not)
      | "\(.address) \(.change.actions | join(","))"] | join("; ")' "$PLAN_JSON")"
    if [[ -n "$OTHER" ]]; then
      sc_fail "a bootstrap plan may only create the ECR repository, its lifecycle policy, and the 3 secret containers; it also has: $OTHER" 4
    fi
    COUNTS_BY_TYPE="$(jq -r '[.resource_changes[]? | select(.change.actions == ["create"]) | .type] | group_by(.) | map("\(.[0])=\(length)") | join(" ")' "$PLAN_JSON")"
    if jq -e '([.resource_changes[]? | select(.change.actions == ["create"]) | .type] | (map(select(. == "aws_ecr_repository")) | length) > 1
        or (map(select(. == "aws_ecr_lifecycle_policy")) | length) > 1
        or (map(select(. == "aws_secretsmanager_secret")) | length) > 3)' "$PLAN_JSON" >/dev/null; then
      sc_fail "the bootstrap plan creates more than 1 repository, 1 lifecycle policy, or 3 secret containers: $COUNTS_BY_TYPE" 4
    fi
    sc_log "bootstrap plan creates: $COUNTS_BY_TYPE"
  fi
  REPO_NAME="$(jq -r '[.resource_changes[]? | select(.address == "module.runtime.aws_ecr_repository.services") | (.change.after.name // .change.before.name)][0] // empty' "$PLAN_JSON")"
  if [[ -z "$REPO_NAME" ]]; then
    sc_fail "the plan does not contain module.runtime.aws_ecr_repository.services" 4
  fi
  if [[ "$BOOTSTRAP" != true ]]; then
    CLUSTER="$(jq -r '[.resource_changes[]? | select(.address == "module.runtime.aws_ecs_cluster.this") | (.change.after.name // .change.before.name)][0] // empty' "$PLAN_JSON")"
    SERVICE="$(jq -r '[.resource_changes[]? | select(.address == "module.runtime.aws_ecs_service.query") | (.change.after.name // .change.before.name)][0] // empty' "$PLAN_JSON")"
    if [[ -z "$CLUSTER" || -z "$SERVICE" ]]; then
      sc_fail "the plan does not name the ECS cluster and query service" 4
    fi
    # Only the planned value (after): a plan that deletes a reader has none and is refused.
    GRAPH_SERVICE="$(jq -r '[.resource_changes[]? | select(.address == "module.runtime.aws_ecs_service.reader[\"graph\"]") | .change.after.name][0] // empty' "$PLAN_JSON")"
    EVIDENCE_SERVICE="$(jq -r '[.resource_changes[]? | select(.address == "module.runtime.aws_ecs_service.reader[\"evidence\"]") | .change.after.name][0] // empty' "$PLAN_JSON")"
    if [[ -z "$GRAPH_SERVICE" || -z "$EVIDENCE_SERVICE" ]]; then
      sc_fail "the plan does not keep or create both reader services (graph='$GRAPH_SERVICE' evidence='$EVIDENCE_SERVICE'); this script deploys and verifies query, graph, and evidence" 4
    fi
  fi
  NORMALIZED_DIGEST="$(sc_plan_normalized "$PLAN_JSON" "$(sc_tmpfile plan-normalized)")"
  sc_log "ECR repository=$REPO_NAME cluster=${CLUSTER:-n/a} service=${SERVICE:-n/a} graph=${GRAPH_SERVICE:-n/a} evidence=${EVIDENCE_SERVICE:-n/a} plan_normalized_digest=$NORMALIZED_DIGEST"
fi

sc_step release-tree
sc_verify_release_tree "$ENV_NAME" "$GIT_SHA" "$PLAN_SHA"
if [[ "$SC_APPROVAL_ACCOUNT" != "$EXPECT_ACCOUNT" ]]; then
  sc_fail "approval record account $SC_APPROVAL_ACCOUNT does not match --expect-account $EXPECT_ACCOUNT" 4
fi

sc_step package-manifest
if [[ ! -f "$PKG_MANIFEST" || -L "$PKG_MANIFEST" ]]; then
  sc_fail "package manifest not found or a symbolic link: $PKG_MANIFEST" 2
fi
# The manifest must be the one package.sh wrote for the planned commit (B08-3): exactly
# target/package/<sha12>/package-manifest.json of this repository (physical path; no -dirty
# directory, no copy elsewhere, no symbolic link in the path).
PKG_EXPECTED="target/package/${GIT_SHA:0:12}/package-manifest.json"
PKG_ABS="$(sc_abs_path "$PKG_MANIFEST")"
if [[ "$PKG_ABS" != "$SC_ROOT/$PKG_EXPECTED" ]]; then
  sc_fail "package manifest $PKG_MANIFEST is not $PKG_EXPECTED of this repository (resolved: $PKG_ABS)" 4
fi
PKG_MANIFEST="$PKG_EXPECTED"
if ! jq -e 'type == "object"' "$PKG_MANIFEST" >/dev/null 2>&1; then
  sc_fail "package manifest $PKG_MANIFEST is not a JSON object" 4
fi
PKG_SHA256="$(sc_sha256 "$PKG_MANIFEST")"
if [[ "$(jq -r '.schema_version // empty' "$PKG_MANIFEST")" != "$PACKAGE_SCHEMA" ]]; then
  sc_fail "package manifest schema_version is not $PACKAGE_SCHEMA" 4
fi
if [[ "$(jq -r '.releasable' "$PKG_MANIFEST")" != true || "$(jq -r '.dirty' "$PKG_MANIFEST")" != false ]]; then
  sc_fail "package manifest $PKG_MANIFEST is not releasable (built from a dirty tree)" 4
fi
PKG_SHA="$(jq -r '.git_sha // empty' "$PKG_MANIFEST")"
if [[ "$PKG_SHA" != "$GIT_SHA" ]]; then
  sc_fail "package manifest git_sha $PKG_SHA differs from the plan's source_git_sha $GIT_SHA; run scripts/package.sh at that commit" 4
fi
if [[ "$(jq -r '.env // empty' "$PKG_MANIFEST")" != "$ENV_NAME" ]]; then
  sc_fail "package manifest env is not $ENV_NAME" 4
fi
IMAGE_ID="$(jq -r '.images[0].image_id // empty' "$PKG_MANIFEST")"
IMAGE_NAME_TAG="$(jq -r '.images[0].name_tag // empty' "$PKG_MANIFEST")"
if [[ "$IMAGE_NAME_TAG" != "scholarchain-${ENV_NAME}-services:${GIT_SHA}" || ! "$IMAGE_ID" =~ ^sha256:[0-9a-f]{64}$ ]]; then
  sc_fail "package manifest image is '$IMAGE_NAME_TAG' ($IMAGE_ID), expected scholarchain-${ENV_NAME}-services:${GIT_SHA} with a sha256 image ID" 4
fi
sc_require_docker_daemon
LOCAL_ID=""
if ! sc_try LOCAL_ID LOCAL_ERR docker image inspect --format '{{.Id}}' "$IMAGE_ID"; then
  sc_fail "the packaged image $IMAGE_ID is not present in the local Docker daemon; run scripts/package.sh again at $GIT_SHA" 4
fi
if [[ "$LOCAL_ID" != "$IMAGE_ID" ]]; then
  sc_fail "local image ID $LOCAL_ID differs from the manifest's $IMAGE_ID" 4
fi
# The image itself, not the manifest's JSON fields: labels and the clean local tag (B08-3).
sc_verify_packaged_image "$IMAGE_ID" "$ENV_NAME" "$GIT_SHA"
sc_log "package manifest $PKG_MANIFEST sha256=$PKG_SHA256 image=$IMAGE_NAME_TAG id=$IMAGE_ID releasable=true (manifest and image labels)"

# The baked data and its load approval record (E1 ruling 1b): local checks, dry run included.
sc_step data-approval
if ! jq -e '.data | type == "object"' "$PKG_MANIFEST" >/dev/null 2>&1; then
  sc_fail "package manifest $PKG_MANIFEST has no data object: the image has no baked data; run scripts/package.sh with --data-run, --data-run-root, --data-store, and --data-er" 4
fi
DATA_RUN="$(jq -r '.data.run_id // empty' "$PKG_MANIFEST")"
DATA_LMS="$(jq -r '.data.load_manifest_sha256 // empty' "$PKG_MANIFEST")"
DATA_DIS="$(jq -r '.data.data_index_sha256 // empty' "$PKG_MANIFEST")"
if [[ ! "$DATA_RUN" =~ $SC_RUN_ID_RE || ! "$DATA_LMS" =~ $SC_HEX256_RE || ! "$DATA_DIS" =~ $SC_HEX256_RE ]]; then
  sc_fail "package manifest data values are malformed: run_id='$DATA_RUN' load_manifest_sha256='$DATA_LMS' data_index_sha256='$DATA_DIS'" 4
fi
if ! sc_check_load_approval "$ENV_NAME" "$DATA_RUN" "$DATA_LMS" "$DATA_DIS"; then
  sc_fail "$SC_LOAD_APPROVAL_ERR; the package's data values are run_id=$DATA_RUN load_manifest_sha256=$DATA_LMS data_index_sha256=$DATA_DIS" 4
fi
if [[ "$(jq -r '.data.approval_match' "$PKG_MANIFEST")" != true ]]; then
  sc_fail "package manifest data.approval_match is not true; package again after the load approval record is committed" 4
fi
sc_verify_image_data_labels "$IMAGE_ID" "$DATA_RUN" "$DATA_LMS" "$DATA_DIS"
sc_log "load approval record $SC_LOAD_APPROVAL_RECORD matches the package: run_id=$DATA_RUN load_manifest_sha256=$DATA_LMS data_index_sha256=$DATA_DIS approved_by=$SC_LOAD_APPROVAL_BY approved_utc=$SC_LOAD_APPROVAL_UTC"

sc_step account
if [[ "$SC_DRY_RUN" == true ]]; then
  sc_dry_cmd aws sts get-caller-identity --region "$SC_REGION" --query Account --output text
  sc_dry_note "check: the caller account equals --expect-account $EXPECT_ACCOUNT"
else
  sc_expect_account "$EXPECT_ACCOUNT"
fi

REPO_URI=""
image_push() {
  sc_step image-push
  if [[ "$SC_DRY_RUN" == true ]]; then
    sc_dry_cmd aws ecr describe-repositories --region "$SC_REGION" --repository-names "<plan: module.runtime.aws_ecr_repository.services name>" --query 'repositories[0].repositoryUri' --output text
    sc_dry_cmd aws ecr describe-images --region "$SC_REGION" --repository-name "<repository>" --image-ids "imageTag=$GIT_SHA"
    sc_dry_cmd docker tag "$IMAGE_ID" "<repository uri>:$GIT_SHA"
    sc_dry_note "aws ecr get-login-password --region $SC_REGION | docker --config <temporary dir> login --username AWS --password-stdin <registry> (password never printed)"
    sc_dry_cmd docker --config "<temporary dir>" push "<repository uri>:$GIT_SHA"
    sc_dry_note "skipped when the immutable tag $GIT_SHA exists AND its digest is the packaged image $IMAGE_ID (RepoDigests, manifest digest, or aws ecr batch-get-image config digest); a different image under the tag is refused (exit 4); after a push the digest in ECR is compared again and recorded"
    return 0
  fi
  sc_ecr_repository_uri REPO_URI "$REPO_NAME"
  sc_ecr_push_local "$REPO_NAME" "$REPO_URI" "$GIT_SHA" "$IMAGE_ID"
}

emr_service_linked_role() {
  sc_step emr-service-linked-role
  # Idempotent one-time step (human-rulings-02 item 2). IAM is global; the call is made once and
  # not retried (a create).
  local svc=elasticmapreduce.amazonaws.com name=AWSServiceRoleForEMRCleanup out="" err="" role path
  if [[ "$SC_DRY_RUN" == true ]]; then
    sc_dry_cmd aws iam create-service-linked-role --aws-service-name "$svc" --output json
    sc_dry_note "InvalidInput 'has been taken in this account' counts as success"
    sc_dry_cmd aws iam get-role --role-name "$name" --query '[Role.Arn,Role.Path]' --output json
    return 0
  fi
  if sc_try out err aws iam create-service-linked-role --aws-service-name "$svc" --output json; then
    sc_log "created the service-linked role: $(jq -r '.Role.Arn // "unknown"' <<<"$out")"
  elif [[ "$err" == *InvalidInput* && "$err" == *"has been taken in this account"* ]]; then
    sc_log "the service-linked role for $svc already exists (InvalidInput: has been taken in this account); confirming read-only"
  else
    printf 'EVIDENCE command: aws iam create-service-linked-role --aws-service-name %s\n' "$svc" >&2
    printf 'EVIDENCE stderr: %s\n' "$err" >&2
    printf 'EVIDENCE stdout: %s\n' "$out" >&2
    sc_fail "create-service-linked-role failed with an error other than 'has been taken in this account'"
  fi
  sc_capture role aws iam get-role --role-name "$name" --query '[Role.Arn,Role.Path]' --output json
  path="$(jq -r '.[1] // empty' <<<"$role")"
  if [[ "$path" != "/aws-service-role/$svc/" ]]; then
    printf 'EVIDENCE get-role: %s\n' "$role" >&2
    sc_fail "role $name has path '$path', expected /aws-service-role/$svc/"
  fi
  sc_result "EMR service-linked role present: $(jq -r '.[0]' <<<"$role")"
}

apply() {
  sc_step apply
  if [[ "$SC_DRY_RUN" == true ]]; then
    sc_dry_cmd terraform -chdir="$SC_TF_DIR" apply -input=false "$PLAN_FILE"
    sc_dry_note "then copy $SC_STATE_FILE to ~/$SC_STATE_BACKUP_DIR_NAME/${ENV_NAME}-<utc>-${GIT_SHA:0:12}-deploy.tfstate (mode 600, directory 700) and print RESULT state_backup=<path> sha256=<hex>, after a successful, failed, timed-out, or interrupted (INT or TERM, not forwarded; exit 1) apply"
    return 0
  fi
  # Exactly the approved saved plan (the private copy); Terraform refuses it if the state changed
  # since the plan.
  sc_tf_apply "$PLAN_FILE" "$ENV_NAME" "$GIT_SHA" deploy
}

# Step outputs (B08-4): the non-sensitive outputs to target/deploy/<env>-terraform-outputs.json.
OUTPUTS_JSON=""
save_outputs() {
  sc_step outputs
  local dest
  dest="$(sc_outputs_file_path "$ENV_NAME")"
  if [[ "$SC_DRY_RUN" == true ]]; then
    sc_dry_cmd terraform -chdir="$SC_TF_DIR" output -json
    sc_dry_note "write the outputs with sensitive=false to $dest (replacing the previous copy); print only the names of dropped sensitive outputs"
    return 0
  fi
  OUTPUTS_JSON="$(sc_tmpfile outputs)"
  if [[ "$BOOTSTRAP" == true ]]; then
    sc_tf_outputs "$OUTPUTS_JSON" allow-empty "$ENV_NAME"
    if ! jq -e 'length > 0' "$OUTPUTS_JSON" >/dev/null; then
      sc_retire_outputs_file "$ENV_NAME" "terraform output -json is empty (bootstrap)"
      sc_warn "the bootstrap apply left no root outputs; $dest is not written (the full deploy writes it)"
      return 0
    fi
  else
    # The env argument retires a previous outputs file if terraform output fails (stale-file risk).
    sc_tf_outputs "$OUTPUTS_JSON" "" "$ENV_NAME"
  fi
  sc_save_outputs "$OUTPUTS_JSON" "$ENV_NAME"
}

# verify_service <key> <service> <git sha> <api endpoint> <image digest>: sc_verify_revision (wait
# services-stable, image tag, digest, task definition of every running task), then the bounded
# rollout check, then one entry in SERVICES_JSON. Read-only. Any failure ends the script (exit 1).
# The same function is in rollback.sh.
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

API=""
verify() {
  sc_step verify
  if [[ "$SC_DRY_RUN" == true ]]; then
    sc_dry_note "the checks below run for each service: query, graph, evidence (names from the plan)"
    sc_dry_cmd aws ecs wait services-stable --region "$SC_REGION" --cluster "<plan cluster>" --services "<plan service>"
    sc_dry_cmd aws ecs describe-services --region "$SC_REGION" --cluster "<plan cluster>" --services "<plan service>" --output json
    sc_dry_cmd aws ecs describe-task-definition --region "$SC_REGION" --task-definition "<service task definition>" --query 'taskDefinition.containerDefinitions[0].image' --output text
    sc_dry_cmd aws ecs list-tasks --region "$SC_REGION" --cluster "<plan cluster>" --service-name "<plan service>" --desired-status RUNNING --query taskArns --output json
    sc_dry_cmd aws ecs describe-tasks --region "$SC_REGION" --cluster "<plan cluster>" --tasks "<running task arns>" --output json
    sc_dry_note "check: every running container has image tag $GIT_SHA and imageDigest = the digest pushed or found in ECR at step image-push"
    sc_dry_cmd aws ecs describe-task-definition --region "$SC_REGION" --task-definition "<service task definition family>" --query 'taskDefinition.taskDefinitionArn' --output text
    sc_dry_note "check per service: task definition = latest ACTIVE revision; one deployment, rolloutState COMPLETED, running >= desired >= 1, pending 0 (poll every ${ROLLOUT_POLL}s, at most ${ROLLOUT_WAIT}s; FAILED fails at once)"
    sc_dry_cmd curl -sS --max-time 10 "<api_endpoint>/healthz"
    return 0
  fi
  local out_tag
  API="$(sc_out "$OUTPUTS_JSON" api_endpoint)"
  out_tag="$(sc_out "$OUTPUTS_JSON" image_tag)"
  if [[ "$out_tag" != "$GIT_SHA" ]]; then
    sc_fail "terraform output image_tag is $out_tag after the apply, expected $GIT_SHA"
  fi
  if [[ ! "$SC_PUSHED_DIGEST" =~ ^sha256:[0-9a-f]{64}$ ]]; then
    sc_fail "no pushed image digest was recorded at step image-push ('$SC_PUSHED_DIGEST')"
  fi
  # Query first (sc_verify_revision also checks /healthz, which query serves). The record's query
  # fields read the SC_VERIFY_* globals, so they are restored after the readers.
  local q_td q_running q_digest
  verify_service query "$SERVICE" "$GIT_SHA" "$API" "$SC_PUSHED_DIGEST"
  q_td="$SC_VERIFY_TASK_DEFINITION"
  q_running="$SC_VERIFY_RUNNING"
  q_digest="$SC_VERIFY_DIGEST"
  verify_service graph "$GRAPH_SERVICE" "$GIT_SHA" "$API" "$SC_PUSHED_DIGEST"
  verify_service evidence "$EVIDENCE_SERVICE" "$GIT_SHA" "$API" "$SC_PUSHED_DIGEST"
  SC_VERIFY_TASK_DEFINITION="$q_td"
  SC_VERIFY_RUNNING="$q_running"
  SC_VERIFY_DIGEST="$q_digest"
}

record() {
  sc_step record
  local path doc td_rev=""
  path="releases/deployments/${ENV_NAME}-$(sc_utc_compact)-${GIT_SHA:0:12}.json"
  if [[ "$SC_DRY_RUN" == true ]]; then
    sc_dry_note "write $path ($RECORD_SCHEMA, kind $MODE): credential_mode $SC_CREDENTIAL_MODE, plan sha256, normalized digest, approval record $SC_APPROVAL_RECORD, package manifest sha256 $PKG_SHA256, data run_id $DATA_RUN load_manifest_sha256 $DATA_LMS data_index_sha256 $DATA_DIS (load approval record $SC_LOAD_APPROVAL_RECORD), ECR repository, tag $GIT_SHA, pushed digest, verified running digest, task definition ARN and revision, ECS service and running count, ecs.services (query, graph, evidence:revision, counts, rollout state, digest), state backup path and sha256, start and end UTC"
    return 0
  fi
  if [[ -n "$SC_VERIFY_TASK_DEFINITION" ]]; then td_rev="${SC_VERIFY_TASK_DEFINITION##*:}"; fi
  doc="$(jq -n \
    --arg schema "$RECORD_SCHEMA" --arg kind "$MODE" --arg env "$ENV_NAME" --arg account "$EXPECT_ACCOUNT" \
    --arg region "$SC_REGION" --arg sha "$GIT_SHA" --arg plan "$PLAN_SOURCE" --arg psha "$PLAN_SHA" \
    --arg pdig "$NORMALIZED_DIGEST" --arg rec "$SC_APPROVAL_RECORD" --arg by "$SC_APPROVAL_BY" \
    --arg autc "$SC_APPROVAL_UTC" --arg pkg "$PKG_MANIFEST" --arg pkgsha "$PKG_SHA256" \
    --arg image_id "$IMAGE_ID" --arg repo "$REPO_NAME" --arg uri "$REPO_URI" --arg digest "$SC_PUSHED_DIGEST" \
    --arg td "$SC_VERIFY_TASK_DEFINITION" --arg tdrev "$td_rev" --arg cluster "$CLUSTER" \
    --arg service "$SERVICE" --arg running "$SC_VERIFY_RUNNING" --arg api "$API" \
    --arg backup "$SC_STATE_BACKUP_PATH" --arg backupsha "$SC_STATE_BACKUP_SHA256" \
    --arg outputs_file "$SC_OUTPUTS_FILE" --arg match "$SC_DIGEST_MATCH" \
    --arg drun "$DATA_RUN" --arg dlms "$DATA_LMS" --arg ddis "$DATA_DIS" \
    --arg drec "$SC_LOAD_APPROVAL_RECORD" --arg dby "$SC_LOAD_APPROVAL_BY" --arg dutc "$SC_LOAD_APPROVAL_UTC" \
    --arg vdigest "$SC_VERIFY_DIGEST" --arg credential_mode "$SC_CREDENTIAL_MODE" \
    --argjson services "$SERVICES_JSON" \
    --arg start "$START_UTC" --arg end "$(sc_utc)" \
    'def nz: if . == "" then null else . end;
     {schema_version: $schema, kind: $kind, script: "scripts/deploy.sh", env: $env, account: $account,
      region: $region, source_git_sha: $sha, credential_mode: $credential_mode,
      plan: {file: $plan, file_sha256: $psha, normalized_digest: ($pdig | nz)},
      approval: {record: $rec, approved_by: $by, approved_utc: $autc},
      package_manifest: {path: $pkg, sha256: $pkgsha, image_id: $image_id},
      data: {run_id: $drun, load_manifest_sha256: $dlms, data_index_sha256: $ddis,
             approval_record: $drec, approved_by: $dby, approved_utc: $dutc},
      image: {ecr_repository: $repo, repository_uri: ($uri | nz), tag: $sha, pushed_digest: ($digest | nz),
              digest_match_rule: ($match | nz), running_digest_verified: ($vdigest | nz)},
      terraform_outputs_file: ($outputs_file | nz),
      ecs: {cluster: ($cluster | nz), service: ($service | nz), task_definition_arn: ($td | nz),
            task_definition_revision: ($tdrev | nz), running_count: (if $running == "" then null else ($running | tonumber) end),
            services: $services},
      api_endpoint: ($api | nz),
      state_backup: {path: ($backup | nz), sha256: ($backupsha | nz)},
      start_utc: $start, end_utc: $end}')"
  sc_write_new_json "$path" "$doc"
  sc_result "deployment record $path sha256=$(sc_sha256 "$path") (commit it before the next plan and deploy)"
}

if [[ "$BOOTSTRAP" == true ]]; then
  emr_service_linked_role
  apply
  save_outputs
  image_push
  record
  sc_step_done
  if [[ "$SC_DRY_RUN" == true ]]; then
    sc_result "dry run complete (bootstrap-ecr): every local check passed; nothing was sent or applied"
  else
    sc_result "bootstrap complete: $REPO_URI:$GIT_SHA is in ECR; the 3 secret containers exist without values"
    sc_result "next (Q3 (d)): the human puts the 3 secret values outside Claude Code, commits the bootstrap evidence and the deployment record, runs scripts/plan.sh --env $ENV_NAME --phase <NN> (full plan) and scripts/package.sh --env $ENV_NAME --data-run <run-id> --data-run-root <run root> --data-store <store dir> --data-er <er dir> at that commit (the committed load approval record releases/approvals/$ENV_NAME-load-<run-id>.md must match), writes and commits the approval record, then runs scripts/deploy.sh without --bootstrap-ecr"
  fi
  exit 0
fi

image_push
emr_service_linked_role
apply
save_outputs
verify
record
sc_step_done
if [[ "$SC_DRY_RUN" == true ]]; then
  sc_result "dry run complete (deploy): every local check passed; nothing was sent or applied"
else
  sc_result "deploy complete: env=$ENV_NAME sha=$GIT_SHA plan_sha256=$PLAN_SHA image_digest=$SC_PUSHED_DIGEST api=$API"
fi
