#!/usr/bin/env bash
# Shared helpers for ScholarChain dataset scripts.
# Owner: dataset-engineer. Sourced by datasets/scripts/*.sh; never run directly.
#
# Guarantees every caller inherits:
#   - bash strict mode
#   - bounded network calls (HTTPS only, --max-time, --max-filesize, bounded retries)
#   - idempotent downloads (skip when the target exists and its checksum verifies)
#   - a refusal to write fetched data inside the repository
#   - a refusal to start a full-corpus download without both --full and
#     --i-have-human-approval, after printing the expected size; scripts with a full
#     mode call sc_full_preflight right after argument parsing, so the refusal
#     (exit 3) happens before any directory is created or any network call is made
#   - no S3 uploads and no AWS CLI or SDK calls
#
# Compatible with bash 3.2 (macOS) and bash 4+ (Linux).

set -euo pipefail

SC_USER_AGENT="ScholarChain-dataset-fetch/1.0"
SC_CURL_RETRIES=2
# Hard ceiling for any single non-full download (64 MiB).
SC_BOUNDED_MAX_BYTES=67108864
# Bounded per-request time limit in seconds (ceiling).
SC_BOUNDED_MAX_TIME=60
# Set to "yes" only by sc_full_gate after --full and --i-have-human-approval; never
# inherited from the environment.
SC_FULL_APPROVED="no"

sc_log() { printf '[%s] %s\n' "${SC_SCRIPT_NAME:-dataset}" "$*" >&2; }
sc_die() { printf '[%s] ERROR: %s\n' "${SC_SCRIPT_NAME:-dataset}" "$*" >&2; exit "${2:-1}"; }

# Per-request time limit. The environment variable SC_CURL_MAX_TIME may only lower it:
# an integer from 1 to SC_BOUNDED_MAX_TIME (60) is accepted; a higher value, zero
# (which curl treats as no limit), or a non-integer is refused with exit status 2.
# Raising the ceiling needs a change to this file and the manifest. Full-mode downloads,
# reachable only after sc_full_gate, use sc_curl_get_full with a named per-script
# constant (DBLP_FULL_MAX_TIME, ORCID_FULL_MAX_TIME) instead of this variable.
SC_CURL_MAX_TIME="${SC_CURL_MAX_TIME:-$SC_BOUNDED_MAX_TIME}"
case "$SC_CURL_MAX_TIME" in
  ''|*[!0-9]*) sc_die "SC_CURL_MAX_TIME must be an integer number of seconds from 1 to $SC_BOUNDED_MAX_TIME, got '$SC_CURL_MAX_TIME'" 2 ;;
  # Five or more digits is always above the ceiling; refusing it here also keeps
  # oversized numbers away from the integer comparison below.
  [0-9][0-9][0-9][0-9][0-9]*) sc_die "SC_CURL_MAX_TIME may only lower the bounded ceiling: allowed 1 to $SC_BOUNDED_MAX_TIME seconds, got $SC_CURL_MAX_TIME" 2 ;;
esac
if [ "$SC_CURL_MAX_TIME" -lt 1 ] || [ "$SC_CURL_MAX_TIME" -gt "$SC_BOUNDED_MAX_TIME" ]; then
  sc_die "SC_CURL_MAX_TIME may only lower the bounded ceiling: allowed 1 to $SC_BOUNDED_MAX_TIME seconds, got $SC_CURL_MAX_TIME" 2
fi

sc_require_cmd() {
  local c
  for c in "$@"; do
    command -v "$c" >/dev/null 2>&1 || sc_die "required command not found: $c"
  done
}

# Repository root, derived from this file's location (datasets/scripts/lib/common.sh).
sc_repo_root() {
  local here
  here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
  (cd "$here/../../.." && pwd -P)
}

# Default output directory under the system temporary directory, never the repository.
sc_default_out_dir() {
  local dataset="$1"
  local base="${TMPDIR:-/tmp}"
  base="${base%/}"
  printf '%s/scholarchain-datasets/%s\n' "$base" "$dataset"
}

# Create the output directory and refuse it if it resolves inside the repository.
sc_prepare_out_dir() {
  local dir="$1"
  local allow_repo="${2:-no}"
  mkdir -p "$dir"
  local phys root
  phys="$(cd "$dir" && pwd -P)"
  root="$(sc_repo_root)"
  if [ "$allow_repo" != "yes" ]; then
    case "$phys/" in
      "$root"/*) sc_die "output directory $phys is inside the repository; fetched data must stay outside it (use --out under \$TMPDIR)" ;;
    esac
  fi
  printf '%s\n' "$phys"
}

sc_sha256() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  else
    shasum -a 256 "$1" | awk '{print $1}'
  fi
}

sc_md5() {
  if command -v md5sum >/dev/null 2>&1; then
    md5sum "$1" | awk '{print $1}'
  else
    md5 -q "$1"
  fi
}

sc_file_size() {
  wc -c < "$1" | tr -d ' '
}

# Bounded HTTPS GET into a file.
# Usage: sc_curl_get URL DEST MAX_BYTES [extra curl args...]
sc_curl_get() {
  local url="$1" dest="$2" max="$3"
  shift 3
  case "$url" in
    https://*) ;;
    *) sc_die "refusing non-HTTPS URL: $url" ;;
  esac
  local tmp="$dest.partial"
  rm -f "$tmp"
  curl --fail --silent --show-error --location \
    --proto '=https' --proto-redir '=https' \
    --max-time "$SC_CURL_MAX_TIME" --max-filesize "$max" \
    --retry "$SC_CURL_RETRIES" --retry-delay 2 \
    --user-agent "$SC_USER_AGENT" \
    "$@" -o "$tmp" "$url"
  mv -f "$tmp" "$dest"
}

# Idempotent bounded fetch. Skips when DEST exists and either matches EXPECTED_SHA256
# or matches the SHA-256 recorded in DEST.sha256 by an earlier run.
# Usage: sc_fetch_once URL DEST MAX_BYTES [EXPECTED_SHA256] [extra curl args...]
sc_fetch_once() {
  local url="$1" dest="$2" max="$3" expected="${4:-}"
  shift 3
  [ "$#" -gt 0 ] && shift
  if [ -f "$dest" ]; then
    local have
    have="$(sc_sha256 "$dest")"
    if [ -n "$expected" ] && [ "$have" = "$expected" ]; then
      sc_log "skip (sha256 verified): $dest"
      return 0
    fi
    if [ -z "$expected" ] && [ -f "$dest.sha256" ] && [ "$(cat "$dest.sha256")" = "$have" ]; then
      sc_log "skip (matches recorded sha256): $dest"
      return 0
    fi
    sc_log "existing file does not verify, refetching: $dest"
  fi
  sc_log "GET $url (max $max bytes)"
  sc_curl_get "$url" "$dest" "$max" "$@"
  local got
  got="$(sc_sha256 "$dest")"
  if [ -n "$expected" ] && [ "$got" != "$expected" ]; then
    sc_die "sha256 mismatch for $dest: expected $expected, got $got"
  fi
  printf '%s\n' "$got" > "$dest.sha256"
  sc_log "ok $dest sha256=$got bytes=$(sc_file_size "$dest")"
}

# Bounded byte-range GET (first N bytes). Idempotent through the .sha256 sidecar.
# Usage: sc_fetch_range URL DEST NBYTES
sc_fetch_range() {
  local url="$1" dest="$2" n="$3"
  if [ "$n" -le 0 ] || [ "$n" -gt "$SC_BOUNDED_MAX_BYTES" ]; then
    sc_die "range size $n is outside 1..$SC_BOUNDED_MAX_BYTES"
  fi
  if [ -f "$dest" ] && [ -f "$dest.sha256" ] && [ "$(cat "$dest.sha256")" = "$(sc_sha256 "$dest")" ] \
     && [ "$(sc_file_size "$dest")" = "$n" ]; then
    sc_log "skip (range already fetched and verified): $dest"
    return 0
  fi
  sc_log "GET $url bytes 0-$((n - 1))"
  sc_curl_get "$url" "$dest" "$((n + 1024))" --range "0-$((n - 1))"
  sc_sha256 "$dest" > "$dest.sha256"
  sc_log "ok $dest bytes=$(sc_file_size "$dest")"
}

# HEAD request; prints the Content-Length (or "unknown").
sc_remote_size() {
  local url="$1" len
  len="$(curl --fail --silent --show-error --location --head \
    --proto '=https' --proto-redir '=https' \
    --max-time 30 --user-agent "$SC_USER_AGENT" "$url" \
    | tr -d '\r' | awk 'tolower($1)=="content-length:" {v=$2} END {print v}')" || true
  if [ -n "$len" ]; then printf '%s\n' "$len"; else printf 'unknown\n'; fi
}

# Offline early full-corpus gate. Call right after argument parsing, before
# sc_prepare_out_dir and before any network call. With --full but without
# --i-have-human-approval it prints the manifest-pinned expected size and exits 3.
# It makes no network call and creates nothing.
# Usage: sc_full_preflight FULL_FLAG APPROVAL_FLAG DESCRIPTION PINNED_SIZE_TEXT
sc_full_preflight() {
  local full="$1" approved="$2" what="$3" size="$4"
  [ "$full" = "yes" ] || return 0
  if [ "$approved" != "yes" ]; then
    sc_log "FULL download requested: $what"
    sc_log "expected size (manifest-pinned): $size"
    sc_die "full download refused before any network call: pass --i-have-human-approval only after a human approved this download, its size, and its cost" 3
  fi
  return 0
}

# Full-corpus gate. Prints the expected size, then refuses unless both flags were given.
# Returns 1 (bounded mode) when FULL_FLAG is not "yes". sc_full_preflight has already
# refused an unapproved --full before any network call; this check stays as defence in
# depth.
# Usage: sc_full_gate FULL_FLAG APPROVAL_FLAG DESCRIPTION EXPECTED_SIZE_TEXT
sc_full_gate() {
  local full="$1" approved="$2" what="$3" size="$4"
  [ "$full" = "yes" ] || return 1
  sc_log "FULL download requested: $what"
  sc_log "expected size: $size"
  if [ "$approved" != "yes" ]; then
    sc_die "full download refused: pass --i-have-human-approval only after a human approved this download, its size, and its cost" 3
  fi
  sc_log "human approval flag present; proceeding with full download"
  SC_FULL_APPROVED="yes"
  return 0
}

# Full-mode GET with a named per-script time limit. Refuses unless sc_full_gate has
# accepted --full with --i-have-human-approval in this process.
# Usage: sc_curl_get_full MAX_TIME_SECONDS URL DEST MAX_BYTES [extra curl args...]
sc_curl_get_full() {
  [ "$SC_FULL_APPROVED" = "yes" ] || sc_die "full-mode download attempted without the human-approval gate" 3
  local t="$1"
  shift
  case "$t" in
    ''|*[!0-9]*) sc_die "full-mode time limit must be an integer number of seconds, got '$t'" 2 ;;
  esac
  SC_CURL_MAX_TIME="$t" sc_curl_get "$@"
}

# Validate a positive integer argument within bounds.
sc_require_int_range() {
  local name="$1" value="$2" lo="$3" hi="$4"
  case "$value" in
    ''|*[!0-9]*) sc_die "$name must be an integer, got '$value'" ;;
  esac
  if [ "$value" -lt "$lo" ] || [ "$value" -gt "$hi" ]; then
    sc_die "$name must be between $lo and $hi, got $value"
  fi
}
