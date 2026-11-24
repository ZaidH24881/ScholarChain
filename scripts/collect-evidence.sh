#!/usr/bin/env bash
# scripts/collect-evidence.sh: gather the local evidence of the project into one versioned,
# checksummed directory (P13-R8 (a), the local half of the archive-evidence split).
#
# Owner (author): infra-engineer. Executors (docs/agents.md): * (every agent and the
# orchestrator). Local only: no AWS call, no network call, no credentials, no terraform; no
# CLAUDECODE refusal. The upload half is scripts/archive-evidence.sh (human-only).
#
# Output: evidence/<utc YYYYmmddTHHMMSSZ>-<git sha12>/ (an existing directory is refused, exit 4).
# The source tree is copied below it with the same relative paths, except that every path
# segment named "target" is renamed "_target" in the DESTINATION (P13-1-B08-1): .gitignore has
# "target/", which matches at any depth, so evidence/<dir>/modules/x/target/... would be hidden
# from git and missing from a clean clone. The source path is unchanged. Plus:
#   index.json   {schema_version, git_sha, dirty, created_utc, phase, path_mapping, files:
#                [{source, destination, remapped, bytes, sha256, gzip?}], excluded: [{source,
#                reason, bytes, sha256}]}
#
# .gitignore audit (every pattern against a destination path evidence/<dir>/<mapped source>):
#   target/, project/target/, project/project/target/   -> the target -> _target mapping
#   project/project/project/, .bsp/, .bloop/, .metals/, .scala-build/, .idea/, .vscode/,
#   .terraform/                                         -> sources under them are never gathered
#                                                          (pruned in discover)
#   .env, .env*, *.pem, *.key, *.tfstate, *.tfstate*, *.tfplan -> excluded as sources by name
#   *.dev.conf, crash.log, metals.sbt, .DS_Store        -> excluded by the extension allowlist
#   .claude/.last-test-run, .claude/settings.local.json -> never a candidate
# Self-check (both before and after writing): git check-ignore --no-index on every destination
# path, index.json and SHA256SUMS included; any ignored path fails the run with exit 1 (before
# writing: nothing is written; after writing: the directory is left for inspection, not
# committed).
#   SHA256SUMS   "shasum -a 256" format ("<hex>  <relative path>"), one line per file of the
#                directory, index.json included
#
# Gathered (the files that already exist; nothing is generated):
#   - JUnit XML test reports: **/target/test-reports/*.xml
#   - docs/agent-runs/phase-*/plan-summary-*.txt and plan-normalized-*.txt
#   - docs/agent-runs/phase-*/check-*evidence*.txt
#   - target/package/*/package-manifest.json
#   - experiments/manifests/*.json and every file of an experiment run directory
#     (experiments/*/raw/<run>/**; P15-1-3), through the same screen; .jsonl, .log, and .tsv are
#     allowed there too. A raw file over 5 MB (at most 256 MB) is stored as <file>.gz (gzip of a
#     screened text file; index.json "gzip" has the original's bytes and sha256; "sha256" is the
#     stored gzip's). An excluded raw file is never dropped silently: it is in index.json "excluded"
#     with bytes and sha256 (null for a file excluded by name, location, or as token-like)
#   - releases/pipeline-runs/*.json (run-bounded-pipeline.sh run records)
#   - releases/approvals/*.md, releases/deployments/*.json and *.md (the deployment reports of
#     deploy-engineer, D9), and releases/load-runs/*.json (D10)
#   - the human's run logs (Phase 14 carry-forward): every file below the runs directory, by
#     default ~/scholarchain-runs/phase-<NN>/ when --phase <NN> is given (skipped with a log line
#     when that directory does not exist), or --runs-dir <dir> (must exist, exit 2 otherwise; it
#     must lie outside the repository, exit 4 otherwise). These files are outside the repository,
#     so they are copied to runs/<runs-dir name>/<relative path> below the evidence directory and
#     recorded in index.json with the source written as <runs-dir with $HOME shown as ~>/<path>
#     (no user name in the index). They pass through the same screen: the extension allowlist,
#     the 5 MB and NUL checks, and the secret patterns (a match refuses the whole run, exit 4).
#     Run logs are expected as .txt (the tee files of docs/reproduce.md); other extensions are
#     EXCLUDED. Symbolic links below the runs directory are not followed. At most 6 levels deep.
# --phase <NN> limits the docs/agent-runs part to docs/agent-runs/phase-<NN>/.
#
# Hard exclusions, checked by name and by content, before anything is written:
#   - names: .env*, *.pem, *.key, *.tfstate*, *.tfplan, anything under .terraform/, *.jar, image
#     tarballs (*.tar, *.tar.gz, *.tgz, *.oci); and every extension outside the allowlist .txt,
#     .md, .json, .xml, .csv; a file with a NUL byte (non-text) is excluded;
#   - size: a file over 5 MB is excluded (a raw experiment file: gzipped, see above); a total over 50 MB is refused (exit 4);
#   - secrets: a file that matches a secret pattern (aws-access-key-id: AKIA or ASIA followed by
#     16 upper-case letters or digits; aws-secret-access-key-name: aws_secret_access_key;
#     pem-header: -----BEGIN; anthropic-key: sk-ant-) is refused: the script prints the file
#     path and the pattern name only (never the match) and exits 4 with nothing written. No
#     Voyage key prefix is checked: no documented prefix is known to this project.
#   - token-like files (Phase 14 carry-forward 34): any path in ~/scholarchain-secrets/ (as written,
#     through a symbolic link, or physically; a runs directory there is refused, exit 4), any path
#     with a segment that holds key, token, secret, or credential in any case (exceptions only in
#     SC_EVIDENCE_NAME_ALLOWLIST of scripts/lib/common.sh, exact repository paths, empty today),
#     and a file whose content is one line of exactly 64 hex characters. A checksum listing with
#     file names stays allowed. Tests: scripts/lib/test-evidence-screen.sh.
# Excluded files are listed as "EXCLUDED <path> <reason>" (names only, never content).
#
# Decision (P13-R8): evidence/ is COMMITTED (small text evidence only; never binaries, which the
# allowlist and the NUL check keep out). It is not gitignored. Ownership: generated, by exactly
# two writers (P13-2-3): this script writes evidence/<utc>-<sha12>/, and the human-run
# scripts/archive-evidence.sh writes evidence/<name>-cloudwatch/. No agent writes evidence/ with a
# file tool; the human commits it.
#
# Exit codes: 0 OK; 1 failure (including a destination path that .gitignore would hide); 2 usage
# (including a --runs-dir that does not exist); 3 missing prerequisite; 4 refused (secret pattern
# found, total over 50 MB, output directory exists, two sources map to one destination, nothing to
# collect, a runs directory inside the repository, a runs-directory path with a tab or newline).

set -Eeuo pipefail
IFS=$'\n\t'

SC_SCRIPT=collect-evidence
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"
# shellcheck source-path=SCRIPTDIR source=lib/evidence-files.sh
source "$SCRIPT_DIR/lib/evidence-files.sh"

readonly MAX_TOTAL_BYTES=52428800
readonly INDEX_SCHEMA=scholarchain.evidence-index/1
readonly PATH_MAPPING='every path segment "target" of the source is "_target" in the destination'

# dest_rel <source path>: the destination path below the evidence directory (target -> _target
# for every segment; nothing else changes).
dest_rel() {
  local p="$1" seg out=""
  local -a parts=()
  IFS=/ read -r -a parts <<<"$p"
  for seg in "${parts[@]}"; do
    if [[ "$seg" == target ]]; then seg=_target; fi
    out+="${out:+/}$seg"
  done
  printf '%s' "$out"
}

# runs_display <absolute path>: the path with $HOME shown as ~ (no user name in logs or the index).
runs_display() {
  local p="$1"
  if [[ -n "${HOME:-}" && ( "$p" == "$HOME" || "$p" == "$HOME"/* ) ]]; then
    printf '~%s' "${p#"$HOME"}"
  else
    printf '%s' "$p"
  fi
}

# dest_of <source>: the destination below the evidence directory. A run log (a source below the
# runs directory) goes to runs/<runs-dir name>/<relative path>; a repository path keeps its path.
# Both get the target -> _target mapping.
dest_of() {
  local f="$1"
  if [[ -n "$RUNS_ABS" && "$f" == "$RUNS_ABS"/* ]]; then
    printf 'runs/%s/%s' "$(dest_rel "$RUNS_NAME")" "$(dest_rel "${f#"$RUNS_ABS"/}")"
  else
    dest_rel "$f"
  fi
}

# source_of <source>: the source as recorded in index.json (run logs with ~ for $HOME).
source_of() {
  if [[ -n "$RUNS_ABS" && "$1" == "$RUNS_ABS"/* ]]; then
    runs_display "$1"
  else
    printf '%s' "$1"
  fi
}

# ignored_paths <var> <file of NUL-separated repository-relative paths>: store in <var> the paths
# git would ignore (git check-ignore --no-index, so tracked state does not matter), one per line.
# Fails the run when git itself fails (exit 128). P13-2-1: git check-ignore exits 1 when nothing
# is ignored (the normal case), so it is NOT run inside a command substitution, where set -E
# would run the ERR trap (sc_on_err) on that expected exit and print a false STEP ... FAIL. It is
# a plain command guarded by "|| rc=$?" that writes a temporary file, and only exit codes other
# than 0 and 1 fail the step. The caller does not use a command substitution either.
ignored_paths() {
  local __var="$1" list="$2" raw rc=0
  raw="$(sc_tmpfile check-ignore)"
  git -C "$SC_ROOT" check-ignore --no-index --stdin -z <"$list" >"$raw" || rc=$?
  if [[ "$rc" -ne 0 && "$rc" -ne 1 ]]; then
    sc_fail "git check-ignore failed (exit $rc)"
  fi
  printf -v "$__var" '%s' "$(tr '\000' '\n' <"$raw")"
}
# name|extended regular expression (grep -E). Names only are ever printed.
readonly -a SECRET_PATTERNS=(
  'aws-access-key-id|(AKIA|ASIA)[A-Z0-9]{16}'
  'aws-secret-access-key-name|aws_secret_access_key'
  'pem-header|-----BEGIN'
  'anthropic-key|sk-ant-'
)

usage() {
  cat <<'EOF'
Usage: scripts/collect-evidence.sh [--env <name>] [--phase <NN>] [--runs-dir <dir>]

Options:
  --env <name>      approved environment (dev); accepted for uniformity
  --phase <NN>      collect only docs/agent-runs/phase-<NN>/ from docs/agent-runs, and the run
                    logs of ~/scholarchain-runs/phase-<NN>/ when that directory exists
  --runs-dir <dir>  the human's run-log directory outside the repository (overrides the default)
  -h, --help        this help

Local only. Writes evidence/<utc>-<git sha12>/ with index.json and SHA256SUMS; refuses secrets,
binaries, state, plans, keys, and jars.
Exit codes: 0 OK, 1 failure, 2 usage, 3 missing prerequisite, 4 refused.
EOF
}

ENV_NAME=""
PHASE=""
RUNS_DIR_ARG=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)      [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_NAME="$2"; shift 2 ;;
    --phase)    [[ $# -ge 2 ]] || { usage >&2; exit 2; }; PHASE="$2"; shift 2 ;;
    --runs-dir) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; RUNS_DIR_ARG="$2"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *)         usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init

sc_step args
if [[ -n "$ENV_NAME" ]]; then sc_check_env "$ENV_NAME"; fi
if [[ -n "$PHASE" && ! "$PHASE" =~ ^[0-9]{2}$ ]]; then
  sc_fail "--phase must be two digits (for example 13)" 2
fi
# The runs directory (the human's run logs, outside the repository).
RUNS_ABS=""
RUNS_NAME=""
if [[ -n "$RUNS_DIR_ARG" ]]; then
  if [[ -L "$RUNS_DIR_ARG" || ! -d "$RUNS_DIR_ARG" ]]; then
    sc_fail "--runs-dir $RUNS_DIR_ARG is not an existing directory (or is a symbolic link)" 2
  fi
  RUNS_ABS="$(cd "$RUNS_DIR_ARG" && pwd -P)"
elif [[ -n "$PHASE" && -n "${HOME:-}" ]]; then
  if [[ -d "$HOME/scholarchain-runs/phase-$PHASE" && ! -L "$HOME/scholarchain-runs/phase-$PHASE" ]]; then
    RUNS_ABS="$(cd "$HOME/scholarchain-runs/phase-$PHASE" && pwd -P)"
  else
    sc_log "no run-log directory ~/scholarchain-runs/phase-$PHASE: run logs are not collected"
  fi
fi
if [[ -n "$RUNS_ABS" ]]; then
  if [[ "$RUNS_ABS" == "$SC_ROOT" || "$RUNS_ABS" == "$SC_ROOT"/* ]]; then
    sc_fail "the runs directory $RUNS_ABS is inside the repository; run logs live outside it (~/scholarchain-runs/phase-<NN>)" 4
  fi
  if [[ "$RUNS_ABS" == *$'\t'* || "$RUNS_ABS" == *$'\n'* ]]; then
    sc_fail "the runs directory path contains a tab or newline" 4
  fi
  if sc_in_secrets_dir "$RUNS_ABS"; then
    sc_fail "the runs directory is in ~/scholarchain-secrets; nothing there is ever collected" 4
  fi
  RUNS_NAME="${RUNS_ABS##*/}"
  sc_log "run logs from $(runs_display "$RUNS_ABS") (copied to runs/$RUNS_NAME/)"
fi

sc_step tools
sc_require_tools git jq find grep awk wc tr cut sort uniq sed gzip

sc_step discover
RUNS_GLOB="docs/agent-runs/phase-*"
if [[ -n "$PHASE" ]]; then RUNS_GLOB="docs/agent-runs/phase-$PHASE"; fi
CANDIDATES="$(sc_tmpfile candidates)"
{
  find . -path ./.git -prune -o -path ./evidence -prune -o -path '*/.terraform' -prune -o \
    -path '*/.bsp' -prune -o -path '*/.bloop' -prune -o -path '*/.metals' -prune -o \
    -path '*/.scala-build' -prune -o -path '*/.idea' -prune -o -path '*/.vscode' -prune -o \
    -path '*/project/project/project' -prune -o \
    -type f -path '*/target/test-reports/*.xml' -print
  # shellcheck disable=SC2086 # the glob is expanded on purpose
  for d in $RUNS_GLOB; do
    if [[ -d "$d" ]]; then
      find "$d" -maxdepth 1 -type f \( -name 'plan-summary-*.txt' -o -name 'plan-normalized-*.txt' -o -name 'check-*evidence*.txt' \) -print
    fi
  done
  if [[ -d target/package ]]; then find target/package -mindepth 2 -maxdepth 2 -type f -name package-manifest.json -print; fi
  if [[ -d experiments/manifests ]]; then find experiments/manifests -maxdepth 1 -type f -name '*.json' -print; fi
  ev_list_raw
  if [[ -d releases/pipeline-runs ]]; then find releases/pipeline-runs -maxdepth 1 -type f -name '*.json' -print; fi
  if [[ -d releases/approvals ]]; then find releases/approvals -maxdepth 1 -type f -name '*.md' -print; fi
  if [[ -d releases/deployments ]]; then find releases/deployments -maxdepth 1 -type f \( -name '*.json' -o -name '*.md' \) -print; fi
  if [[ -d releases/load-runs ]]; then find releases/load-runs -maxdepth 1 -type f -name '*.json' -print; fi
} | sed 's#^\./##' | LC_ALL=C sort -u >"$CANDIDATES"
if [[ -n "$RUNS_ABS" ]]; then
  # Absolute paths of the run logs (find -type f does not follow symbolic links).
  RUNS_LIST="$(sc_tmpfile runs-candidates)"
  find "$RUNS_ABS" -maxdepth 6 -type f -print | LC_ALL=C sort -u >"$RUNS_LIST"
  if LC_ALL=C grep -q "$(printf '\t')" "$RUNS_LIST"; then
    sc_fail "a run-log path under $(runs_display "$RUNS_ABS") contains a tab" 4
  fi
  sc_log "run-log candidates: $(wc -l <"$RUNS_LIST" | tr -d ' ')"
  cat -- "$RUNS_LIST" >>"$CANDIDATES"
fi
if LC_ALL=C grep -q "$(printf '\t')" "$CANDIDATES"; then
  sc_fail "a candidate path contains a tab" 4
fi
sc_log "candidates: $(wc -l <"$CANDIDATES" | tr -d ' ')"

sc_step screen
# INCLUDE holds <source><TAB><gzip file or nothing>; EXCLUDED_JSON the excluded raw experiment files.
INCLUDE="$(sc_tmpfile include)"
: >"$INCLUDE"
EXCLUDED_JSON="$(sc_tmpfile excluded-json)"
: >"$EXCLUDED_JSON"
GZ_DIR="$(mktemp -d "$SC_TMP/gz.XXXXXX")"
GZ_N=0
TOTAL=0
SECRET_HITS=0
while IFS= read -r f; do
  if [[ -z "$f" ]]; then continue; fi
  # Carry-forward 34: location and name first (the content of such a file is never read), then the
  # one-line 64-hex content check (files of at most 4096 bytes). All in ev_screen.
  name_path="$f"
  if [[ -n "$RUNS_ABS" && "$f" == "$RUNS_ABS"/* ]]; then name_path="$RUNS_NAME/${f#"$RUNS_ABS"/}"; fi
  GZ_N=$((GZ_N + 1))
  gz="$GZ_DIR/$GZ_N.gz"
  ev_screen "$f" "$name_path" "$gz"
  if [[ "$EV_MODE" == exclude ]]; then
    printf 'EXCLUDED %s %s%s\n' "$(source_of "$f")" "$EV_REASON" "${EV_ORIG_SHA:+ bytes=$EV_ORIG_BYTES sha256=$EV_ORIG_SHA}"
    if ev_is_raw "$f"; then ev_excluded_json "$f" "$EV_REASON" "$EV_ORIG_BYTES" "$EV_ORIG_SHA" >>"$EXCLUDED_JSON"; fi
    continue
  fi
  if [[ "$EV_MODE" == gzip ]]; then
    printf 'GZIP %s bytes=%s sha256=%s stored=%s\n' "$f" "$EV_ORIG_BYTES" "$EV_ORIG_SHA" "$EV_BYTES"
  else
    gz=""
  fi
  for entry in "${SECRET_PATTERNS[@]}"; do
    pname="${entry%%|*}"
    pre="${entry#*|}"
    if LC_ALL=C grep -E -q -e "$pre" -- "$f"; then
      printf 'SECRET-PATTERN %s %s\n' "$(source_of "$f")" "$pname" >&2
      SECRET_HITS=$((SECRET_HITS + 1))
    fi
  done
  TOTAL=$((TOTAL + EV_BYTES))
  printf '%s\t%s\n' "$f" "$gz" >>"$INCLUDE"
done <"$CANDIDATES"
if (( SECRET_HITS > 0 )); then
  sc_fail "$SECRET_HITS secret-pattern match(es) in files that would be included (paths and pattern names above; no match is printed); nothing was written" 4
fi
if (( TOTAL > MAX_TOTAL_BYTES )); then
  sc_fail "the evidence would total $TOTAL bytes, over the 50 MB limit; nothing was written" 4
fi
N_INCLUDE="$(wc -l <"$INCLUDE" | tr -d ' ')"
if [[ "$N_INCLUDE" == 0 ]]; then
  sc_fail "nothing to collect" 4
fi
sc_log "files to collect: $N_INCLUDE ($TOTAL bytes)"

sc_step name
GIT_SHA=""
GIT_DIRTY=""
sc_git_sha GIT_SHA
sc_git_dirty GIT_DIRTY
CREATED_UTC="$(sc_utc)"
OUT="evidence/$(sc_utc_compact)-${GIT_SHA:0:12}"
if [[ -e "$OUT" ]]; then
  sc_fail "$OUT already exists; an evidence directory is never overwritten" 4
fi

# Destination paths (target -> _target), checked BEFORE anything is written: unique, and not
# hidden by .gitignore (B08-1).
sc_step destinations
PAIRS="$(sc_tmpfile pairs)"
DESTS="$(sc_tmpfile dests)"
: >"$PAIRS"
: >"$DESTS"
REMAPPED=0
while IFS=$'\t' read -r f gz; do
  d="$(dest_of "$f")"
  if [[ "$d" != "$f" ]]; then REMAPPED=$((REMAPPED + 1)); fi
  if [[ -n "$gz" ]]; then d="$d.gz"; fi
  printf '%s\t%s\t%s\n' "$f" "$d" "$gz" >>"$PAIRS"
  printf '%s\0' "$OUT/$d" >>"$DESTS"
done <"$INCLUDE"
printf '%s\0' "$OUT/index.json" "$OUT/SHA256SUMS" >>"$DESTS"
DUPS="$(cut -f2 "$PAIRS" | LC_ALL=C sort | uniq -d)"
if [[ -n "$DUPS" ]]; then
  printf 'EVIDENCE destination paths with more than one source:\n%s\n' "$DUPS" >&2
  sc_fail "two sources map to the same destination path; nothing was written" 4
fi
IGNORED=""
ignored_paths IGNORED "$DESTS"
if [[ -n "$IGNORED" ]]; then
  printf 'EVIDENCE destination paths that .gitignore would hide:\n%s\n' "$IGNORED" >&2
  sc_fail "$(grep -c . <<<"$IGNORED") destination path(s) would be ignored by git; nothing was written" 1
fi
sc_log "destinations: $N_INCLUDE file(s), $REMAPPED remapped (target -> _target), none ignored by git"

sc_step write
mkdir -p evidence
mkdir "$OUT"
FILES_JSON="$(sc_tmpfile files-json)"
: >"$FILES_JSON"
while IFS=$'\t' read -r f d gz; do
  mkdir -p -- "$OUT/$(dirname "$d")"
  ev_store "$f" "$gz" "$OUT/$d"
  ev_file_json "$(source_of "$f")" "$OUT/$d" "$(if [[ "${d%"${gz:+.gz}"}" != "$f" ]]; then printf true; else printf false; fi)" \
    "$f" "$gz" >>"$FILES_JSON"
done <"$PAIRS"
jq -s -S --slurpfile excluded "$EXCLUDED_JSON" --arg schema "$INDEX_SCHEMA" --arg sha "$GIT_SHA" --argjson dirty "$GIT_DIRTY" \
  --arg utc "$CREATED_UTC" --arg phase "${PHASE:-all}" --arg mapping "$PATH_MAPPING" \
  '{schema_version: $schema, git_sha: $sha, dirty: $dirty, created_utc: $utc, phase: $phase,
    path_mapping: $mapping, excluded: $excluded, files: .}' \
  "$FILES_JSON" >"$OUT/index.json"

sc_step checksums
SUMS="$(sc_tmpfile sums)"
: >"$SUMS"
while IFS= read -r rel; do
  printf '%s  %s\n' "$(sc_sha256 "$OUT/$rel")" "$rel" >>"$SUMS"
done < <(cd "$OUT" && find . -type f ! -name SHA256SUMS | sed 's#^\./##' | LC_ALL=C sort)
cp -- "$SUMS" "$OUT/SHA256SUMS"

# Self-check after writing (B08-1): every file actually in the directory is visible to git.
sc_step ignore-check
WRITTEN="$(sc_tmpfile written)"
: >"$WRITTEN"
while IFS= read -r rel; do
  printf '%s\0' "$OUT/$rel" >>"$WRITTEN"
done < <(cd "$OUT" && find . -type f | sed 's#^\./##' | LC_ALL=C sort)
IGNORED=""
ignored_paths IGNORED "$WRITTEN"
if [[ -n "$IGNORED" ]]; then
  printf 'EVIDENCE written paths that .gitignore would hide:\n%s\n' "$IGNORED" >&2
  sc_fail "$(grep -c . <<<"$IGNORED") written path(s) under $OUT would be ignored by git; do not commit $OUT" 1
fi
sc_log "git check-ignore --no-index: no written path under $OUT is ignored"
sc_step_done
sc_result "evidence=$OUT files=$N_INCLUDE bytes=$TOTAL git_sha=$GIT_SHA dirty=$GIT_DIRTY"
sc_result "index=$OUT/index.json sha256=$(sc_sha256 "$OUT/index.json")"
sc_result "SHA256SUMS=$OUT/SHA256SUMS sha256=$(sc_sha256 "$OUT/SHA256SUMS")"
