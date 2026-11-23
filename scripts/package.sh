#!/usr/bin/env bash
# scripts/package.sh: build the EMR job jars and the local services image for one Git SHA, bake
# the approved run's data into the image, and write a package manifest (P13-R5; Phase 14, E1
# ruling 1a and 1b, prep-interfaces.md sections 2, 3, 6, and 7).
#
# Owner (author): infra-engineer. Executors (docs/agents.md): infra-engineer, deploy-engineer,
# with --env. Local build only: no AWS call, no credentials, no ECR login, no push (pushing the
# packaged image is deploy.sh, which the human runs). So it has no CLAUDECODE refusal.
#
# Steps (markers STEP <name> START | OK | FAIL <reason>):
#   args       --env (approved environments only); the four data flags together or not at all
#   tools      git, jq, awk, find, sort, xargs, cmp, and a sha256 tool; without --data-index-only
#              also sbt and docker and JDK 17 through JAVA_HOME (exit 3 otherwise); the Docker
#              daemon must answer "docker info" within 20 s, else exit 3 with
#              "STEP tools FAIL docker daemon not running"
#   git        the Git SHA and the dirty flag. "Dirty" means a modified or untracked file outside
#              docs/agent-runs/: the same rule as plan.sh's source_git_clean, so the plan evidence
#              that plan.sh writes under docs/agent-runs/ does not make a release build dirty.
#              Clean: tag <git-sha>. Dirty: tag <git-sha>-dirty, never releasable
#   manifest-dir  target/package/<sha12>[-dirty]/package-manifest.json must not exist (refused,
#              exit 4): a manifest is never overwritten. To rebuild the same commit, remove that
#              directory (build scratch under the ignored target/) first. The directory is created
#              only at step manifest, so a failed build leaves nothing behind
#   data-select  (with the data flags) the run ID check and the file selection, before anything
#              is copied:
#              - --data-run <run-id> is run-<32 lower-case hex> (exit 2 otherwise);
#              - --data-run-root is the approved v3.1 run root, named run_id=<run-id>; it, --data-
#                store, and --data-er are existing directories that are not symbolic links (exit 3
#                when a path or a required file is missing);
#              - the run ID must equal the run manifests (exit 4 otherwise): the directory name
#                run_id=<run-id>, provenance.runId (and runId, when present) of every
#                export/manifests/*.json, and the top-level runId of _run-manifest.json when it has
#                one;
#              - the selection (prep-interfaces.md section 2), with the data-root-relative path:
#                  run/_run-manifest.json, run/_run-summary.json           (required)
#                  run/export/manifests/*.json (no dot-names; neptune.json, dynamodb.json, and
#                    s3-vectors.json required)
#                  run/export/neptune/**, run/export/load/dynamodb/**, run/export/load/s3-vectors/**
#                    (directories required; every regular file, Spark .crc and _SUCCESS files
#                    included)
#                  store/STANDIN.txt (required), store/kv/** and store/vectors/** (required),
#                    store/objects/** (when present) without any embedding-cache/ or
#                    embedding-work/ directory
#                  er/_decision-manifest.json (required), er/researcher-decisions/** (required)
#                Not baked: export/parquet/** and everything else of the run root, the embedding
#                cache, embedding-work, store/rag-reports/, and er/work-decisions/;
#              - every selected path matches [A-Za-z0-9._=+@%,-] segments separated by "/", no
#                segment is "." or ".." or starts with "-", and the selection holds no symbolic
#                link or other non-regular file; at most 200000 files and 4 GiB (exit 4 otherwise)
#   data-stage  copies exactly the selected files into a fresh staging directory, checks that the
#              tree holds exactly the selection, computes the data index, then replaces
#              target/package-data/<run-id>/ with it:
#                data-index.json  UTF-8 JSON, one line, one final newline, keys in the order
#                  {"schemaVersion":"scholarchain-data-index-v1","runId":...,
#                   "loadManifestSha256":...,"files":[{"path":...,"size":N,"sha256":...},...]},
#                  files sorted by path in byte order (LC_ALL=C), data-index.json itself not listed
#                loadManifestSha256 = sha256 of the text of one line per file
#                  run/export/manifests/*.json, sorted by path, each "<sha256 hex>  <path>\n"
#                  (the shasum -a 256 line format; <path> is the data-root-relative path)
#                dataIndexSha256 = sha256 of the exact bytes of data-index.json
#              Prints RESULT data run_id=... load_manifest_sha256=... data_index_sha256=...
#              file_count=... total_bytes=... staging=target/package-data/<run-id>
#   data-approval  releases/approvals/<env>-load-<run-id>.md (human-owned, D10) must be committed
#              at HEAD, unmodified, and hold run_id, load_manifest_sha256, data_index_sha256, env,
#              approved_by, approved_utc, the first four equal to this package's values
#              (sc_check_load_approval). When it is absent or differs, the package is NOT
#              releasable, a WARN names the reason, and the values to pin are printed as
#              RESULT data_run_id=<id> load_manifest_sha256=<hex> data_index_sha256=<hex>
#              (I3: the human writes and commits the record, then packages again at the new HEAD)
#   jobs       sbt -batch packageJobs (hadoop and spark assembly jars)
#   image      sbt -batch services/assembly, then docker build --platform linux/arm64
#              -f docker/services/Dockerfile from a private context with app.jar and a copy of
#              prompts/, plus --build-context scholarchain-data=target/package-data/<run-id> with
#              the data flags (without them the data root of the image is empty), tagged
#              scholarchain-<env>-services:<tag> (local only), with the labels (P13-1-B08-3)
#              org.scholarchain.git-sha=<sha>, org.scholarchain.dirty=<true|false>,
#              org.scholarchain.releasable=<true|false>, org.opencontainers.image.revision=<sha>,
#              and the data labels org.scholarchain.data-run-id, org.scholarchain.data-load-
#              manifest-sha256, org.scholarchain.data-index-sha256 ("none" without data).
#              deploy.sh checks these labels on the image itself, so a hand-edited manifest cannot
#              make an image releasable or change its data identity. After the build (P14-1-2),
#              with data: data-index.json in target/package-data/<run-id>/ is re-hashed and must
#              still equal data_index_sha256, the staged file list must still equal the
#              selection, and the built image's data labels must equal the values; otherwise
#              STEP image FAIL, exit 1, and no manifest is written
#   manifest   target/package/<sha12>[-dirty]/package-manifest.json: schema_version
#              (scholarchain.package-manifest/2), git_sha, dirty, releasable, created_utc, env,
#              jars (path, bytes, sha256), images (name:tag, image_id, platform linux/arm64,
#              repo_digest null: not pushed, labels), data (null without the data flags, else
#              run_id, load_manifest_sha256, data_index_sha256, file_count, total_bytes,
#              approval_record, approval_match), versions (java, sbt, docker). Prints
#              RESULT manifest=<path> sha256=<hex>.
# "releasable": true only when the tree is clean AND the data flags were given AND the load
# approval record matches (prep-interfaces.md section 6). deploy.sh refuses anything else.
# The builds run sequentially, never in parallel (one heavy job at a time; 8 GB RAM).
#
# --data-index-only: runs args, tools, git, data-select, data-stage, and data-approval, prints the
# RESULT lines, and stops (exit 0) without sbt, Docker, or a manifest: the quick way to learn the
# values for the load approval record. Requires the data flags.
#
# Exit codes: 0 OK; 1 build failure (including a staged tree that differs from the selection);
# 2 usage (including an incomplete set of data flags or a malformed run ID); 3 missing prerequisite
# (tool, JDK, Docker daemon, prompts/, a data path or a required data file); 4 refused
# (environment not approved, manifest exists, run ID differs from the run manifests, unsafe path,
# symbolic link or special file in the data, data bounds exceeded).

set -Eeuo pipefail
IFS=$'\n\t'

SC_SCRIPT=package
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"

readonly MANIFEST_SCHEMA=scholarchain.package-manifest/2
readonly DATA_INDEX_SCHEMA=scholarchain-data-index-v1
readonly DATA_STAGE_ROOT=target/package-data
readonly DATA_MAX_FILES=200000
readonly DATA_MAX_BYTES=4294967296
readonly DATA_SEGMENT='[A-Za-z0-9._=+@%,][A-Za-z0-9._=+@%,-]*'
readonly DATA_PATH_RE="^${DATA_SEGMENT}(/${DATA_SEGMENT})*\$"
readonly -a REQUIRED_MANIFESTS=(neptune.json dynamodb.json s3-vectors.json)

usage() {
  cat <<'EOF'
Usage: scripts/package.sh --env <name> [--data-run <run-id> --data-run-root <dir>
                          --data-store <dir> --data-er <dir>] [--data-index-only]

Required:
  --env <name>             approved environment (dev)

Data (all four together; without them the image has an empty data root and is not releasable):
  --data-run <run-id>      the approved run ID, run-<32 hex>
  --data-run-root <dir>    the approved v3.1 run root, .../run_id=<run-id>
  --data-store <dir>       the rebuilt vector stand-in (for example target/rag-store-p14)
  --data-er <dir>          the ER decision output (for example target/er-decisions/slice-er-v3-adjv2)

Options:
  --data-index-only        stage the data, compute and print the data index values and the load
                           approval check, then stop (no sbt, no Docker, no manifest)
  -h, --help               this help

Builds the EMR job jars (sbt packageJobs) and the linux/arm64 services image tagged with the Git
SHA (<sha>-dirty on a dirty tree), locally, bakes the data staged in
target/package-data/<run-id>/ (with data-index.json), and writes
target/package/<sha12>[-dirty]/package-manifest.json. No push, no AWS call.
Releasable only with a clean tree, the data flags, and a committed, matching
releases/approvals/<env>-load-<run-id>.md.
Markers: STEP <name> START | STEP <name> OK | STEP <name> FAIL <reason>; RESULT and WARN lines.
Exit codes: 0 OK, 1 failure, 2 usage, 3 missing prerequisite, 4 refused.
EOF
}

# A staging directory that was not moved into place is removed at exit (sc_on_exit calls this).
STAGE_TMP=""
# shellcheck disable=SC2329 # invoked by sc_on_exit in scripts/lib/common.sh
sc_exit_hook() {
  if [[ -n "$STAGE_TMP" && -d "$STAGE_TMP" ]]; then
    rm -rf -- "$STAGE_TMP"
  fi
}

ENV_NAME=""
DATA_RUN=""
DATA_RUN_ROOT=""
DATA_STORE=""
DATA_ER=""
INDEX_ONLY=false
while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)             [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_NAME="$2"; shift 2 ;;
    --data-run)        [[ $# -ge 2 ]] || { usage >&2; exit 2; }; DATA_RUN="$2"; shift 2 ;;
    --data-run-root)   [[ $# -ge 2 ]] || { usage >&2; exit 2; }; DATA_RUN_ROOT="$2"; shift 2 ;;
    --data-store)      [[ $# -ge 2 ]] || { usage >&2; exit 2; }; DATA_STORE="$2"; shift 2 ;;
    --data-er)         [[ $# -ge 2 ]] || { usage >&2; exit 2; }; DATA_ER="$2"; shift 2 ;;
    --data-index-only) INDEX_ONLY=true; shift ;;
    -h|--help)         usage; exit 0 ;;
    *)                 usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init

sc_step args
sc_check_env "$ENV_NAME"
HAVE_DATA=false
N_DATA_FLAGS=0
for v in "$DATA_RUN" "$DATA_RUN_ROOT" "$DATA_STORE" "$DATA_ER"; do
  if [[ -n "$v" ]]; then N_DATA_FLAGS=$((N_DATA_FLAGS + 1)); fi
done
if [[ "$N_DATA_FLAGS" -eq 4 ]]; then
  HAVE_DATA=true
elif [[ "$N_DATA_FLAGS" -ne 0 ]]; then
  sc_fail "--data-run, --data-run-root, --data-store, and --data-er are required together ($N_DATA_FLAGS of 4 given)" 2
fi
if [[ "$INDEX_ONLY" == true && "$HAVE_DATA" != true ]]; then
  sc_fail "--data-index-only needs --data-run, --data-run-root, --data-store, and --data-er" 2
fi
if [[ "$HAVE_DATA" == true && ! "$DATA_RUN" =~ $SC_RUN_ID_RE ]]; then
  sc_fail "--data-run must be run-<32 lower-case hex>, was '$DATA_RUN'" 2
fi
sc_log "env=$ENV_NAME data=$HAVE_DATA run_id=${DATA_RUN:-none} index_only=$INDEX_ONLY"

sc_step tools
sc_require_tools git jq awk find sort xargs cmp
if command -v sha256sum >/dev/null 2>&1; then
  SHA_CMD=(sha256sum)
elif command -v shasum >/dev/null 2>&1; then
  SHA_CMD=(shasum -a 256)
else
  sc_fail "required tool not found: sha256sum or shasum (missing prerequisite)" 3
fi
# File sizes in one batched call: GNU stat (-c) or BSD stat (-f).
if stat -c %s /dev/null >/dev/null 2>&1; then
  SIZE_CMD=(stat -c '%s %n')
else
  SIZE_CMD=(stat -f '%z %N')
fi
JAVA_VERSION=""
SBT_VERSION=""
DOCKER_VERSION=""
if [[ "$INDEX_ONLY" != true ]]; then
  sc_require_tools sbt docker
  sc_require_jdk17
  sc_require_docker_daemon
  JAVA_VERSION="$("${JAVA_HOME}/bin/java" -XshowSettings:properties -version 2>&1 | awk -F'= ' '/java.runtime.version/ { print $2; exit }')"
  SBT_VERSION="$(awk -F= '/^sbt.version/ { print $2 }' project/build.properties)"
  sc_capture DOCKER_VERSION docker version --format '{{.Server.Version}}'
  sc_log "java=$JAVA_VERSION sbt=$SBT_VERSION docker=$DOCKER_VERSION"
  if [[ ! -d prompts || -L prompts ]]; then
    sc_fail "the repository prompts/ directory is missing (the image copies it to /opt/scholarchain/prompts/)" 3
  fi
fi

sc_step git
sc_git_sha GIT_SHA
sc_tree_changes_outside_evidence CHANGES
if [[ -n "$CHANGES" ]]; then
  DIRTY=true
  TAG="${GIT_SHA}-dirty"
  DIR_NAME="${GIT_SHA:0:12}-dirty"
  printf 'EVIDENCE changes outside %s:\n%s' "$SC_EVIDENCE_PREFIX" "$CHANGES"
  sc_warn "dirty tree: the image is tagged $TAG and the manifest is not releasable (deploy.sh refuses it)"
else
  DIRTY=false
  TAG="$GIT_SHA"
  DIR_NAME="${GIT_SHA:0:12}"
fi
sc_log "git sha=$GIT_SHA dirty=$DIRTY tag=$TAG"

OUT_DIR="target/package/$DIR_NAME"
MANIFEST="$OUT_DIR/package-manifest.json"
if [[ "$INDEX_ONLY" != true ]]; then
  sc_step manifest-dir
  if [[ -e "$OUT_DIR" ]]; then
    sc_fail "$OUT_DIR already exists: a package manifest is never overwritten (remove the directory to rebuild this commit)" 4
  fi
fi

# ---------------------------------------------------------------------------------------------
# Data: selection, staging, index (prep-interfaces.md sections 2 and 3)
# ---------------------------------------------------------------------------------------------

# require_dir <path> <flag>: an existing directory that is not a symbolic link (exit 3).
require_dir() {
  if [[ -L "$1" || ! -d "$1" ]]; then
    sc_fail "$2 $1 is not an existing directory (or is a symbolic link)" 3
  fi
}
# require_file <path>: an existing regular file that is not a symbolic link (exit 3).
require_file() {
  if [[ -L "$1" || ! -f "$1" ]]; then
    sc_fail "required data file $1 is missing (or is not a regular file)" 3
  fi
}
# no_special <root> <relative dir> [prune names...]: refuse (exit 4) a symbolic link or any other
# non-regular, non-directory entry below <root>/<relative dir>.
no_special() {
  local root="$1" sub="$2" bad
  shift 2
  local -a prune=()
  local n
  for n in "$@"; do
    if [[ "${#prune[@]}" -gt 0 ]]; then prune+=(-o); fi
    prune+=(-name "$n")
  done
  if [[ "${#prune[@]}" -gt 0 ]]; then
    bad="$(cd "$root" && find "$sub" -type d \( "${prune[@]}" \) -prune -o ! -type f ! -type d -print)"
  else
    bad="$(cd "$root" && find "$sub" ! -type f ! -type d -print)"
  fi
  if [[ -n "$bad" ]]; then
    printf 'EVIDENCE symbolic links or special files under %s/%s:\n%s\n' "$root" "$sub" "$bad" >&2
    sc_fail "the data under $root/$sub holds symbolic links or special files; only regular files are baked" 4
  fi
}
# add_tree <root> <relative dir> <data prefix> <list file> [prune names...]: append
# "<source>\t<data-root-relative path>" for every regular file below <root>/<relative dir>.
add_tree() {
  local root="$1" sub="$2" prefix="$3" list="$4" raw rel
  shift 4
  local -a prune=()
  local n
  for n in "$@"; do
    if [[ "${#prune[@]}" -gt 0 ]]; then prune+=(-o); fi
    prune+=(-name "$n")
  done
  no_special "$root" "$sub" "$@"
  raw="$(sc_tmpfile data-tree)"
  if [[ "${#prune[@]}" -gt 0 ]]; then
    (cd "$root" && find "$sub" -type d \( "${prune[@]}" \) -prune -o -type f -print) >"$raw"
  else
    (cd "$root" && find "$sub" -type f -print) >"$raw"
  fi
  while IFS= read -r rel; do
    if [[ -n "$rel" ]]; then printf '%s\t%s\n' "$root/$rel" "$prefix/$rel" >>"$list"; fi
  done <"$raw"
}

DATA_RECORD=""
DATA_LMS=""
DATA_DIS=""
DATA_FILES=0
DATA_BYTES=0
DATA_DIR=""
APPROVAL_MATCH=false
if [[ "$HAVE_DATA" == true ]]; then
  sc_step data-select
  require_dir "$DATA_RUN_ROOT" --data-run-root
  require_dir "$DATA_STORE" --data-store
  require_dir "$DATA_ER" --data-er
  RUN_ABS="$(cd "$DATA_RUN_ROOT" && pwd -P)"
  STORE_ABS="$(cd "$DATA_STORE" && pwd -P)"
  ER_ABS="$(cd "$DATA_ER" && pwd -P)"
  STAGE_PARENT_ABS="$SC_ROOT/$DATA_STAGE_ROOT"
  for d in "$RUN_ABS" "$STORE_ABS" "$ER_ABS"; do
    if [[ "$d" == "$STAGE_PARENT_ABS" || "$d" == "$STAGE_PARENT_ABS"/* ]]; then
      sc_fail "data input $d is inside the staging root $DATA_STAGE_ROOT/" 4
    fi
  done
  if [[ "${RUN_ABS##*/}" != "run_id=$DATA_RUN" ]]; then
    sc_fail "the run root $RUN_ABS is not named run_id=$DATA_RUN (the run ID differs from --data-run)" 4
  fi
  sc_log "run root=$RUN_ABS store=$STORE_ABS er=$ER_ABS"

  # Required files and directories (exit 3 when missing).
  require_file "$RUN_ABS/_run-manifest.json"
  require_file "$RUN_ABS/_run-summary.json"
  require_dir "$RUN_ABS/export/manifests" "the run's"
  for m in "${REQUIRED_MANIFESTS[@]}"; do
    require_file "$RUN_ABS/export/manifests/$m"
  done
  for d in export/neptune export/load/dynamodb export/load/s3-vectors; do
    require_dir "$RUN_ABS/$d" "the run's"
  done
  require_file "$STORE_ABS/STANDIN.txt"
  require_dir "$STORE_ABS/kv" "the store's"
  require_dir "$STORE_ABS/vectors" "the store's"
  require_file "$ER_ABS/_decision-manifest.json"
  require_dir "$ER_ABS/researcher-decisions" "the ER output's"

  # The run ID of the run manifests (exit 4 on any difference).
  shopt -s nullglob
  MANIFEST_FILES=("$RUN_ABS"/export/manifests/*.json)
  shopt -u nullglob
  for f in "${MANIFEST_FILES[@]}"; do
    if [[ -L "$f" || ! -f "$f" ]]; then sc_fail "export manifest $f is not a regular file" 4; fi
    if ! jq -e 'type == "object"' "$f" >/dev/null 2>&1; then sc_fail "export manifest $f is not a JSON object" 4; fi
    v="$(jq -r '.provenance.runId // empty' "$f")"
    if [[ "$v" != "$DATA_RUN" ]]; then
      sc_fail "export manifest $f has provenance.runId '${v:-none}', not --data-run $DATA_RUN" 4
    fi
    v="$(jq -r '.runId // empty' "$f")"
    if [[ -n "$v" && "$v" != "$DATA_RUN" ]]; then
      sc_fail "export manifest $f has runId '$v', not --data-run $DATA_RUN" 4
    fi
  done
  if ! jq -e 'type == "object"' "$RUN_ABS/_run-manifest.json" >/dev/null 2>&1; then
    sc_fail "$RUN_ABS/_run-manifest.json is not a JSON object" 4
  fi
  v="$(jq -r 'if (.runId | type) == "string" then .runId else empty end' "$RUN_ABS/_run-manifest.json")"
  if [[ -n "$v" && "$v" != "$DATA_RUN" ]]; then
    sc_fail "_run-manifest.json has runId '$v', not --data-run $DATA_RUN" 4
  fi
  sc_log "run ID $DATA_RUN matches the run root name and ${#MANIFEST_FILES[@]} export manifest(s)"

  # The selection: "<absolute source>\t<data-root-relative path>" per file.
  SELECTION="$(sc_tmpfile data-selection)"
  : >"$SELECTION"
  printf '%s\t%s\n' "$RUN_ABS/_run-manifest.json" run/_run-manifest.json "$RUN_ABS/_run-summary.json" run/_run-summary.json >>"$SELECTION"
  for f in "${MANIFEST_FILES[@]}"; do
    printf '%s\t%s\n' "$f" "run/export/manifests/${f##*/}" >>"$SELECTION"
  done
  add_tree "$RUN_ABS" export/neptune run "$SELECTION"
  add_tree "$RUN_ABS" export/load/dynamodb run "$SELECTION"
  add_tree "$RUN_ABS" export/load/s3-vectors run "$SELECTION"
  printf '%s\t%s\n' "$STORE_ABS/STANDIN.txt" store/STANDIN.txt >>"$SELECTION"
  add_tree "$STORE_ABS" kv store "$SELECTION"
  add_tree "$STORE_ABS" vectors store "$SELECTION"
  if [[ -e "$STORE_ABS/objects" || -L "$STORE_ABS/objects" ]]; then
    require_dir "$STORE_ABS/objects" "the store's"
    add_tree "$STORE_ABS" objects store "$SELECTION" embedding-cache embedding-work
  fi
  printf '%s\t%s\n' "$ER_ABS/_decision-manifest.json" er/_decision-manifest.json >>"$SELECTION"
  add_tree "$ER_ABS" researcher-decisions er "$SELECTION"

  # Path rules and bounds.
  EXPECTED="$(sc_tmpfile data-expected)"
  cut -f2 "$SELECTION" | LC_ALL=C sort >"$EXPECTED"
  DUP="$(LC_ALL=C uniq -d "$EXPECTED")"
  if [[ -n "$DUP" ]]; then
    printf 'EVIDENCE duplicate data paths:\n%s\n' "$DUP" >&2
    sc_fail "the selection maps two sources to one data path" 4
  fi
  BAD_PATHS=""
  while IFS= read -r p; do
    if [[ ! "$p" =~ $DATA_PATH_RE || "/$p/" == */./* || "/$p/" == */../* || "$p" == data-index.json ]]; then
      BAD_PATHS+="$p"$'\n'
    fi
  done <"$EXPECTED"
  if [[ -n "$BAD_PATHS" ]]; then
    printf 'EVIDENCE data paths outside the allowed form:\n%s' "$BAD_PATHS" >&2
    sc_fail "data paths must be [A-Za-z0-9._=+@%,-] segments separated by /, with no . or .. segment and no segment starting with -" 4
  fi
  DATA_FILES="$(wc -l <"$EXPECTED" | tr -d ' ')"
  if (( DATA_FILES > DATA_MAX_FILES )); then
    sc_fail "the selection has $DATA_FILES files, more than $DATA_MAX_FILES" 4
  fi
  sc_log "selection: $DATA_FILES files"

  sc_step data-stage
  mkdir -p -- "$DATA_STAGE_ROOT"
  STAGE_TMP="$(mktemp -d "$DATA_STAGE_ROOT/.staging-${DATA_RUN}.XXXXXX")"
  LAST_DIR=""
  while IFS=$'\t' read -r src rel; do
    d="$STAGE_TMP/$(dirname "$rel")"
    if [[ "$d" != "$LAST_DIR" ]]; then
      mkdir -p -- "$d"
      LAST_DIR="$d"
    fi
    cp -- "$src" "$STAGE_TMP/$rel"
  done <"$SELECTION"
  # Readable by the image's non-root runtime user whatever the human's umask (files 644,
  # directories 755); modes are not part of the data index.
  chmod -R u=rwX,go=rX "$STAGE_TMP"
  # The staged tree must hold exactly the selection.
  WALKED="$(sc_tmpfile data-walked)"
  (cd "$STAGE_TMP" && find . ! -type d -print) | sed 's#^\./##' | LC_ALL=C sort >"$WALKED"
  if ! cmp -s "$EXPECTED" "$WALKED"; then
    printf 'EVIDENCE the staged tree %s differs from the selection (first differences):\n' "$STAGE_TMP" >&2
    diff "$EXPECTED" "$WALKED" | head -20 >&2 || true
    sc_fail "the staged data tree does not hold exactly the selected files" 1
  fi
  # Sizes and sha256 of the staged bytes, batched, from the staging root (paths have no spaces).
  HASHES="$(sc_tmpfile data-hashes)"
  SIZES="$(sc_tmpfile data-sizes)"
  (cd "$STAGE_TMP" && tr '\n' '\000' <"$WALKED" | xargs -0 "${SHA_CMD[@]}") >"$HASHES"
  (cd "$STAGE_TMP" && tr '\n' '\000' <"$WALKED" | xargs -0 "${SIZE_CMD[@]}") >"$SIZES"
  TSV="$(sc_tmpfile data-tsv)"
  awk 'FNR == NR { sz[$2] = $1; next }
       { h = $1; p = substr($0, 67); sub(/^\*/, "", p)
         if (h !~ /^[0-9a-f]+$/ || length(h) != 64 || !(p in sz) || sz[p] !~ /^[0-9]+$/) { bad = 1; exit 1 }
         printf "%s\t%s\t%s\n", p, sz[p], h }' "$SIZES" "$HASHES" | LC_ALL=C sort -t "$(printf '\t')" -k1,1 >"$TSV"
  if [[ "$(wc -l <"$TSV" | tr -d ' ')" != "$DATA_FILES" ]] || ! cmp -s "$EXPECTED" <(cut -f1 "$TSV"); then
    sc_fail "could not compute the size and sha256 of every staged file" 1
  fi
  DATA_BYTES="$(awk -F'\t' '{ s += $2 } END { printf "%.0f", s }' "$TSV")"
  if awk -v b="$DATA_BYTES" -v m="$DATA_MAX_BYTES" 'BEGIN { exit !(b > m) }'; then
    sc_fail "the selection totals $DATA_BYTES bytes, more than $DATA_MAX_BYTES" 4
  fi
  # loadManifestSha256 (I1, prep-interfaces.md section 3).
  LMS_TEXT="$(sc_tmpfile data-lms-text)"
  awk -F'\t' '$1 ~ /^run\/export\/manifests\/[^\/.][^\/]*\.json$/ { printf "%s  %s\n", $3, $1 }' "$TSV" >"$LMS_TEXT"
  N_LMS="$(wc -l <"$LMS_TEXT" | tr -d ' ')"
  if [[ "$N_LMS" -lt "${#REQUIRED_MANIFESTS[@]}" ]]; then
    sc_fail "only $N_LMS export manifest(s) under run/export/manifests/" 1
  fi
  DATA_LMS="$(sc_sha256_text <"$LMS_TEXT")"
  # data-index.json: jq -c keeps the key order of the constructor and ends with one newline.
  jq -R -s -c --arg schema "$DATA_INDEX_SCHEMA" --arg run "$DATA_RUN" --arg lms "$DATA_LMS" \
    '{schemaVersion: $schema, runId: $run, loadManifestSha256: $lms,
      files: [split("\n")[] | select(length > 0) | split("\t")
              | {path: .[0], size: (.[1] | tonumber), sha256: .[2]}]}' \
    "$TSV" >"$STAGE_TMP/data-index.json"
  DATA_DIS="$(sc_sha256 "$STAGE_TMP/data-index.json")"
  # Replace the previous staging of this run (build scratch under the ignored target/).
  DATA_DIR="$DATA_STAGE_ROOT/$DATA_RUN"
  if [[ -e "$DATA_DIR" || -L "$DATA_DIR" ]]; then
    sc_log "replacing the previous staging $DATA_DIR"
    rm -rf -- "${SC_ROOT:?}/$DATA_STAGE_ROOT/$DATA_RUN"
  fi
  mv -- "$STAGE_TMP" "$DATA_DIR"
  STAGE_TMP=""
  sc_log "load manifest text: $N_LMS line(s) (one per run/export/manifests/*.json)"
  sc_result "data run_id=$DATA_RUN load_manifest_sha256=$DATA_LMS data_index_sha256=$DATA_DIS file_count=$DATA_FILES total_bytes=$DATA_BYTES staging=$DATA_DIR"

  sc_step data-approval
  if sc_check_load_approval "$ENV_NAME" "$DATA_RUN" "$DATA_LMS" "$DATA_DIS"; then
    APPROVAL_MATCH=true
    sc_log "load approval record $SC_LOAD_APPROVAL_RECORD matches (approved_by=$SC_LOAD_APPROVAL_BY approved_utc=$SC_LOAD_APPROVAL_UTC)"
  else
    sc_warn "$SC_LOAD_APPROVAL_ERR; the package is not releasable"
    sc_result "data_run_id=$DATA_RUN load_manifest_sha256=$DATA_LMS data_index_sha256=$DATA_DIS"
    sc_log "pin these values in $SC_LOAD_APPROVAL_RECORD (with env: $ENV_NAME, approved_by, approved_utc), commit it, and package again at the new HEAD"
  fi
  DATA_RECORD="$SC_LOAD_APPROVAL_RECORD"
fi

RELEASABLE=false
if [[ "$DIRTY" == false && "$HAVE_DATA" == true && "$APPROVAL_MATCH" == true ]]; then
  RELEASABLE=true
fi
if [[ "$HAVE_DATA" != true ]]; then
  sc_warn "no data flags: the image has an empty data root and the package is not releasable (deploy.sh refuses it)"
fi

if [[ "$INDEX_ONLY" == true ]]; then
  sc_step_done
  sc_result "data-index-only: releasable_if_packaged_now=$RELEASABLE dirty=$DIRTY approval_match=$APPROVAL_MATCH (no sbt, Docker, or manifest)"
  exit 0
fi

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
if [[ "$HAVE_DATA" == true ]]; then
  sc_build_image "$IMAGE" "$GIT_SHA" "$DIRTY" "$RELEASABLE" "$DATA_DIR" "$DATA_RUN" "$DATA_LMS" "$DATA_DIS"
else
  sc_build_image "$IMAGE" "$GIT_SHA" "$DIRTY" "$RELEASABLE"
fi
SJ_SHA="$(sc_sha256 "$SC_SERVICES_JAR")"
SJ_BYTES="$(wc -c <"$SC_SERVICES_JAR" | tr -d ' ')"
JARS_JSON="$(jq -c --arg p "$SC_SERVICES_JAR" --argjson b "$SJ_BYTES" --arg h "$SJ_SHA" '. + [{path: $p, bytes: $b, sha256: $h}]' <<<"$JARS_JSON")"
IMAGE_ID=""
sc_capture IMAGE_ID docker image inspect --format '{{.Id}}' "$IMAGE"
if [[ "$HAVE_DATA" == true ]]; then
  # P14-1-2: the staged tree the build read must still be the one indexed at data-stage. The
  # index is re-hashed and the file list compared after the build; the image's own data labels
  # are confirmed. Any difference fails the step (exit 1) before a manifest is written.
  if [[ ! -f "$DATA_DIR/data-index.json" || -L "$DATA_DIR/data-index.json" ]]; then
    sc_fail "after docker build: $DATA_DIR/data-index.json is missing; the staged data changed during the build" 1
  fi
  POST_DIS="$(sc_sha256 "$DATA_DIR/data-index.json")"
  if [[ "$POST_DIS" != "$DATA_DIS" ]]; then
    sc_fail "after docker build: $DATA_DIR/data-index.json has sha256 $POST_DIS, not $DATA_DIS computed at data-stage; the staged data changed during the build" 1
  fi
  POST_WALKED="$(sc_tmpfile data-walked-post)"
  (cd "$DATA_DIR" && find . ! -type d ! -path ./data-index.json -print) | sed 's#^\./##' | LC_ALL=C sort >"$POST_WALKED"
  if ! cmp -s "$EXPECTED" "$POST_WALKED"; then
    sc_fail "after docker build: the file list of $DATA_DIR differs from the indexed selection; the staged data changed during the build" 1
  fi
  sc_verify_image_data_labels "$IMAGE_ID" "$DATA_RUN" "$DATA_LMS" "$DATA_DIS" 1
  sc_log "after docker build: data-index.json sha256 $POST_DIS equals data_index_sha256, the file list is unchanged, and the image's data labels match"
fi
sc_result "image $IMAGE id $IMAGE_ID (local only; not pushed)"

sc_step manifest
if [[ "$HAVE_DATA" == true ]]; then
  DATA_JSON="$(jq -n --arg run "$DATA_RUN" --arg lms "$DATA_LMS" --arg dis "$DATA_DIS" \
    --argjson n "$DATA_FILES" --argjson b "$DATA_BYTES" --arg rec "$DATA_RECORD" --argjson match "$APPROVAL_MATCH" \
    '{run_id: $run, load_manifest_sha256: $lms, data_index_sha256: $dis, file_count: $n,
      total_bytes: $b, approval_record: $rec, approval_match: $match}')"
  L_RUN="$DATA_RUN"; L_LMS="$DATA_LMS"; L_DIS="$DATA_DIS"
else
  DATA_JSON=null
  L_RUN=none; L_LMS=none; L_DIS=none
fi
DOC="$(jq -n \
  --arg schema "$MANIFEST_SCHEMA" --arg sha "$GIT_SHA" --argjson dirty "$DIRTY" \
  --argjson releasable "$RELEASABLE" --arg utc "$(sc_utc)" --arg env "$ENV_NAME" \
  --argjson jars "$JARS_JSON" --arg image "$IMAGE" --arg id "$IMAGE_ID" \
  --argjson data "$DATA_JSON" --arg lrun "$L_RUN" --arg llms "$L_LMS" --arg ldis "$L_DIS" \
  --arg krun "$SC_LABEL_DATA_RUN_ID" --arg klms "$SC_LABEL_DATA_LMS" --arg kdis "$SC_LABEL_DATA_INDEX" \
  --arg java "$JAVA_VERSION" --arg sbt "$SBT_VERSION" --arg docker "$DOCKER_VERSION" \
  '{schema_version: $schema, git_sha: $sha, dirty: $dirty, releasable: $releasable,
    created_utc: $utc, env: $env, jars: $jars,
    images: [{name_tag: $image, image_id: $id, platform: "linux/arm64", repo_digest: null,
              labels: ({"org.scholarchain.git-sha": $sha, "org.scholarchain.dirty": ($dirty | tostring),
                        "org.scholarchain.releasable": ($releasable | tostring)}
                       + {($krun): $lrun, ($klms): $llms, ($kdis): $ldis})}],
    data: $data,
    versions: {java: $java, sbt: $sbt, docker: $docker}}')"
sc_write_new_json "$MANIFEST" "$DOC"
sc_step_done
sc_result "manifest=$MANIFEST sha256=$(sc_sha256 "$MANIFEST")"
sc_result "releasable=$RELEASABLE image=$IMAGE dirty=$DIRTY data=$HAVE_DATA approval_match=$APPROVAL_MATCH"
