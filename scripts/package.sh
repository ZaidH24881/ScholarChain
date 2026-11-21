#!/usr/bin/env bash
# scripts/package.sh: build the EMR job jars and the local services image for one Git SHA.
#
# Owner (author): infra-engineer. Executors (docs/agents.md): infra-engineer, deploy-engineer.
# Local build only: no AWS call, no credentials, no ECR login, no push (pushing to ECR is in
# deploy.sh, which the human runs). So it has no CLAUDECODE refusal (P12-R7 as clarified by
# human-rulings-02 item 1). It runs sbt in the foreground with -batch from the repository root,
# one sbt process at a time (two sequential sbt runs, never in parallel).
#
# Steps:
#   1. refuse a dirty tree or untracked files (the artifacts must match one commit);
#   2. sbt -batch packageJobs (hadoop and sparkAnalytics assembly jars);
#   3. sbt services/assembly, then docker build --platform linux/arm64 -f docker/services/Dockerfile
#      tagged scholarchain-<env>-services:<full git sha> (local only);
#   4. print the jar paths and sha256 values and the image ID.

set -Eeuo pipefail
IFS=$'\n\t'

SC_SCRIPT=package
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"

usage() {
  cat <<'EOF'
Usage: scripts/package.sh --env <name>

Required:
  --env <name>   approved environment (dev)

Options:
  -h, --help     this help

Builds the EMR job jars (sbt packageJobs) and the linux/arm64 services image tagged with the Git
SHA, locally. No push, no AWS call. Refuses a dirty tree.
Markers: STEP <name> START | STEP <name> OK | STEP <name> FAIL <reason>; RESULT lines.
EOF
}

ENV_NAME=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)     [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_NAME="$2"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *)         usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init

sc_step args
sc_check_env "$ENV_NAME"

sc_step tools
sc_require_tools git sbt docker awk

sc_step git
sc_require_clean_tree
sc_git_sha GIT_SHA
sc_log "git sha=$GIT_SHA"

sc_step jobs
sc_run sbt -batch packageJobs
shopt -s nullglob
JARS=(modules/hadoop/target/scala-*/scholarchain-hadoop-assembly-*.jar modules/spark/target/scala-*/scholarchain-spark-assembly-*.jar)
shopt -u nullglob
if [[ "${#JARS[@]}" -lt 2 ]]; then
  sc_fail "expected the hadoop and spark assembly jars, found ${#JARS[@]}"
fi
for j in "${JARS[@]}"; do
  sc_result "job jar $j sha256 $(sc_sha256 "$j")"
done

sc_step image
IMAGE="scholarchain-${ENV_NAME}-services:${GIT_SHA}"
sc_build_image "$IMAGE" "$GIT_SHA"
sc_capture IMAGE_ID docker image inspect --format '{{.Id}}' "$IMAGE"
sc_result "image $IMAGE id $IMAGE_ID (local only; not pushed)"

sc_step_done
