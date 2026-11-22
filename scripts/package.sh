#!/usr/bin/env bash
# scripts/package.sh: build the EMR job jars and the local services image for one Git SHA, and
# write a package manifest (P13-R5).
#
# Owner (author): infra-engineer. Executors (docs/agents.md): infra-engineer, deploy-engineer,
# with --env. Local build only: no AWS call, no credentials, no ECR login, no push (pushing the
# packaged image is deploy.sh, which the human runs). So it has no CLAUDECODE refusal.
#
# Steps (markers STEP <name> START | OK | FAIL <reason>):
#   args       --env (approved environments only)
#   tools      git, jq, sbt, docker, awk; JDK 17 through JAVA_HOME (exit 3 otherwise); the Docker
#              daemon must answer "docker info" within 20 s, else exit 3 with
#              "STEP tools FAIL docker daemon not running"
#   git        the Git SHA and the dirty flag. "Dirty" means a modified or untracked file outside
#              docs/agent-runs/: the same rule as plan.sh's source_git_clean, so the plan evidence
#              that plan.sh writes under docs/agent-runs/ does not make a release build dirty.
#              Clean: tag <git-sha>, "releasable": true. Dirty: tag <git-sha>-dirty,
#              "releasable": false (deploy.sh refuses a non-releasable manifest)
#   manifest-dir  target/package/<sha12>[-dirty]/ must not exist (refused, exit 4): a manifest is
#              never overwritten. To rebuild the same commit, remove that directory (build
#              scratch under the ignored target/) first
#   jobs       sbt -batch packageJobs (hadoop and spark assembly jars)
#   image      sbt -batch services/assembly, then docker build --platform linux/arm64
#              -f docker/services/Dockerfile, tagged scholarchain-<env>-services:<tag> (local only),
#              with the image labels (P13-1-B08-3) org.scholarchain.git-sha=<sha>,
#              org.scholarchain.dirty=<true|false>, and org.scholarchain.releasable=<true|false>
#              (and org.opencontainers.image.revision=<sha>). deploy.sh checks these labels on the
#              image itself, so a hand-edited manifest cannot make a dirty image releasable
#   manifest   target/package/<sha12>[-dirty]/package-manifest.json: schema_version, git_sha,
#              dirty, releasable, created_utc, env, jars (path, bytes, sha256), images (name:tag,
#              image_id, platform linux/arm64, repo_digest null: not pushed, labels), versions
#              (java, sbt, docker). Prints RESULT manifest=<path> sha256=<hex>.
# The three builds run sequentially, never in parallel (one heavy job at a time; 8 GB RAM).
#
# Exit codes: 0 OK; 1 build failure; 2 usage; 3 missing prerequisite (tool, JDK, Docker daemon);
# 4 refused (environment not approved, manifest directory exists).

set -Eeuo pipefail
IFS=$'\n\t'

SC_SCRIPT=package
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"

readonly MANIFEST_SCHEMA=scholarchain.package-manifest/1

usage() {
  cat <<'EOF'
Usage: scripts/package.sh --env <name>

Required:
  --env <name>   approved environment (dev)

Options:
  -h, --help     this help

Builds the EMR job jars (sbt packageJobs) and the linux/arm64 services image tagged with the Git
SHA (<sha>-dirty on a dirty tree), locally, and writes
target/package/<sha12>[-dirty]/package-manifest.json. No push, no AWS call.
Markers: STEP <name> START | STEP <name> OK | STEP <name> FAIL <reason>; RESULT lines.
Exit codes: 0 OK, 1 failure, 2 usage, 3 missing prerequisite, 4 refused.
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
sc_require_tools git jq sbt docker awk
sc_require_jdk17
sc_require_docker_daemon
JAVA_VERSION="$("${JAVA_HOME}/bin/java" -XshowSettings:properties -version 2>&1 | awk -F'= ' '/java.runtime.version/ { print $2; exit }')"
SBT_VERSION="$(awk -F= '/^sbt.version/ { print $2 }' project/build.properties)"
DOCKER_VERSION=""
sc_capture DOCKER_VERSION docker version --format '{{.Server.Version}}'
sc_log "java=$JAVA_VERSION sbt=$SBT_VERSION docker=$DOCKER_VERSION"

sc_step git
sc_git_sha GIT_SHA
sc_tree_changes_outside_evidence CHANGES
if [[ -n "$CHANGES" ]]; then
  DIRTY=true
  RELEASABLE=false
  TAG="${GIT_SHA}-dirty"
  DIR_NAME="${GIT_SHA:0:12}-dirty"
  printf 'EVIDENCE changes outside %s:\n%s' "$SC_EVIDENCE_PREFIX" "$CHANGES"
  sc_warn "dirty tree: the image is tagged $TAG and the manifest is not releasable (deploy.sh refuses it)"
else
  DIRTY=false
  RELEASABLE=true
  TAG="$GIT_SHA"
  DIR_NAME="${GIT_SHA:0:12}"
fi
sc_log "git sha=$GIT_SHA dirty=$DIRTY releasable=$RELEASABLE tag=$TAG"

sc_step manifest-dir
OUT_DIR="target/package/$DIR_NAME"
if [[ -e "$OUT_DIR" ]]; then
  sc_fail "$OUT_DIR already exists: a package manifest is never overwritten (remove the directory to rebuild this commit)" 4
fi
mkdir -p -- "$OUT_DIR"
MANIFEST="$OUT_DIR/package-manifest.json"

sc_step jobs
sc_run sbt -batch packageJobs
shopt -s nullglob
JARS=(modules/hadoop/target/scala-*/scholarchain-hadoop-assembly-*.jar modules/spark/target/scala-*/scholarchain-spark-assembly-*.jar)
shopt -u nullglob
if [[ "${#JARS[@]}" -ne 2 ]]; then
  sc_fail "expected exactly one hadoop and one spark assembly jar, found ${#JARS[@]}: ${JARS[*]:-none}"
fi
JARS_JSON="[]"
for j in "${JARS[@]}"; do
  h="$(sc_sha256 "$j")"
  b="$(wc -c <"$j" | tr -d ' ')"
  sc_result "job jar $j bytes $b sha256 $h"
  JARS_JSON="$(jq -c --arg p "$j" --argjson b "$b" --arg h "$h" '. + [{path: $p, bytes: $b, sha256: $h}]' <<<"$JARS_JSON")"
done

sc_step image
IMAGE="scholarchain-${ENV_NAME}-services:${TAG}"
sc_build_image "$IMAGE" "$GIT_SHA" "$DIRTY"
SJ_SHA="$(sc_sha256 "$SC_SERVICES_JAR")"
SJ_BYTES="$(wc -c <"$SC_SERVICES_JAR" | tr -d ' ')"
JARS_JSON="$(jq -c --arg p "$SC_SERVICES_JAR" --argjson b "$SJ_BYTES" --arg h "$SJ_SHA" '. + [{path: $p, bytes: $b, sha256: $h}]' <<<"$JARS_JSON")"
IMAGE_ID=""
sc_capture IMAGE_ID docker image inspect --format '{{.Id}}' "$IMAGE"
sc_result "image $IMAGE id $IMAGE_ID (local only; not pushed)"

sc_step manifest
DOC="$(jq -n \
  --arg schema "$MANIFEST_SCHEMA" --arg sha "$GIT_SHA" --argjson dirty "$DIRTY" \
  --argjson releasable "$RELEASABLE" --arg utc "$(sc_utc)" --arg env "$ENV_NAME" \
  --argjson jars "$JARS_JSON" --arg image "$IMAGE" --arg id "$IMAGE_ID" \
  --arg java "$JAVA_VERSION" --arg sbt "$SBT_VERSION" --arg docker "$DOCKER_VERSION" \
  '{schema_version: $schema, git_sha: $sha, dirty: $dirty, releasable: $releasable,
    created_utc: $utc, env: $env, jars: $jars,
    images: [{name_tag: $image, image_id: $id, platform: "linux/arm64", repo_digest: null,
              labels: {"org.scholarchain.git-sha": $sha, "org.scholarchain.dirty": ($dirty | tostring),
                       "org.scholarchain.releasable": ($releasable | tostring)}}],
    versions: {java: $java, sbt: $sbt, docker: $docker}}')"
sc_write_new_json "$MANIFEST" "$DOC"
sc_step_done
sc_result "manifest=$MANIFEST sha256=$(sc_sha256 "$MANIFEST")"
sc_result "releasable=$RELEASABLE image=$IMAGE"
