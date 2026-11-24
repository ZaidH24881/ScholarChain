# shellcheck shell=bash
# shellcheck disable=SC2034 # the EV_* result globals are read by scripts/collect-evidence.sh
# scripts/lib/evidence-files.sh: the file screen and the copy of scripts/collect-evidence.sh, and the
# raw experiment files (review finding P15-1-3).
#
# Owner: infra-engineer. Sourced (never executed) by scripts/collect-evidence.sh and by the self-test
# scripts/lib/test-evidence-screen.sh. It needs scripts/lib/common.sh. Local only.

readonly EV_MAX_FILE_BYTES=5242880
# A raw experiment file over EV_MAX_FILE_BYTES is stored gzipped when the original is at most
# EV_MAX_RAW_BYTES and the gzip is at most EV_MAX_FILE_BYTES; otherwise it is excluded and listed.
readonly EV_MAX_RAW_BYTES=268435456

# ev_is_raw <path>: true for a file of an experiment run directory (experiments/<id>/raw/<run>/...).
ev_is_raw() { [[ "$1" =~ ^experiments/[^/]+/raw/[^/]+/. ]]; }

# ev_list_raw: every entry below experiments/*/raw/ except directories (a symbolic link is listed so
# that the screen excludes it by name). Run in the repository root.
ev_list_raw() {
  if [[ -d experiments ]]; then find experiments -mindepth 4 ! -type d -path 'experiments/*/raw/*' -print; fi
}

# ev_screen <path> <name path> <gzip destination>: decides about one candidate. Sets
#   EV_MODE    copy | gzip | exclude
#   EV_REASON  why it is excluded
#   EV_BYTES   bytes to store (copy, gzip)
#   EV_ORIG_BYTES, EV_ORIG_SHA   of the source (gzip; and an excluded raw file whose content may be
#              read). Empty when the file is excluded by name or location or as token-like: such a
#              file's hash is never recorded, and a file excluded by name or location is never read.
# The location and name screen runs first (carry-forward 34). In mode gzip the gzip is in <gzip
# destination> (gzip -n, so it is deterministic).
ev_screen() {
  local f="$1" name_path="$2" gz="$3" base="${1##*/}" raw=false bytes=0
  EV_MODE=exclude
  EV_BYTES=""
  EV_ORIG_BYTES=""
  EV_ORIG_SHA=""
  EV_REASON="$(sc_evidence_secret_reason "$f" "$name_path")"
  if [[ -z "$EV_REASON" ]]; then case "$base" in
    .env*|*.pem|*.key|*.tfplan|*.jar|*.tar|*.tar.gz|*.tgz|*.oci) EV_REASON="excluded name" ;;
    *.tfstate*|*.tfplan.*) EV_REASON="terraform state or plan" ;;
  esac; fi
  case "/$f/" in
    */.terraform/*) EV_REASON="terraform cache" ;;
  esac
  if [[ -z "$EV_REASON" && ( -L "$f" || ! -f "$f" ) ]]; then EV_REASON="not a regular file"; fi
  if [[ -n "$EV_REASON" ]]; then return 0; fi
  if ev_is_raw "$f"; then raw=true; fi
  case "$base" in
    *.txt|*.md|*.json|*.xml|*.csv) ;;
    *.jsonl|*.log|*.tsv) if [[ "$raw" != true ]]; then EV_REASON="extension not in the allowlist"; fi ;;
    *) EV_REASON="extension not in the allowlist" ;;
  esac
  bytes="$(wc -c <"$f" | tr -d ' ')"
  if [[ -z "$EV_REASON" ]] && (( bytes > EV_MAX_FILE_BYTES )); then
    if [[ "$raw" != true ]]; then EV_REASON="over 5 MB ($bytes bytes)"
    elif (( bytes > EV_MAX_RAW_BYTES )); then EV_REASON="over the raw-file bound of $EV_MAX_RAW_BYTES bytes ($bytes bytes)"
    fi
  fi
  if [[ -z "$EV_REASON" ]] && [[ "$(LC_ALL=C tr -cd '\000' <"$f" | wc -c | tr -d ' ')" != 0 ]]; then
    EV_REASON="non-text (NUL byte)"
  fi
  if [[ -z "$EV_REASON" ]] && (( bytes > EV_MAX_FILE_BYTES )); then
    gzip -n -9 -c <"$f" >"$gz"
    EV_BYTES="$(wc -c <"$gz" | tr -d ' ')"
    if (( EV_BYTES > EV_MAX_FILE_BYTES )); then
      EV_REASON="over 5 MB even gzipped ($bytes bytes, gzip $EV_BYTES bytes)"
      EV_BYTES=""
      rm -f -- "$gz"
    else
      EV_MODE=gzip
    fi
  elif [[ -z "$EV_REASON" ]]; then
    EV_MODE=copy
    EV_BYTES="$bytes"
  fi
  if [[ "$EV_MODE" == gzip || ( "$EV_MODE" == exclude && "$raw" == true ) ]]; then
    EV_ORIG_BYTES="$bytes"
    EV_ORIG_SHA="$(sc_sha256 "$f")"
  fi
}

# ev_excluded_json <source> <reason> <bytes or ""> <sha256 or "">: one line of index.json "excluded".
ev_excluded_json() {
  jq -cn --arg s "$1" --arg r "$2" --arg b "$3" --arg h "$4" \
    '{source: $s, reason: $r, bytes: (if $b == "" then null else ($b | tonumber) end), sha256: (if $h == "" then null else $h end)}'
}

# ev_store <source> <gzip file or ""> <destination file>: copy the file, or its gzip.
ev_store() {
  if [[ -n "$2" ]]; then cp -- "$2" "$3"; else cp -p -- "$1" "$3"; fi
}

# ev_file_json <recorded source> <destination> <remapped true|false> <source file> <gzip file or "">:
# one line of index.json "files". bytes and sha256 are those of the stored file; for a gzipped file
# "gzip" holds the original's.
ev_file_json() {
  local ob="" oh="" b h
  b="$(wc -c <"$2" | tr -d ' ')"
  h="$(sc_sha256 "$2")"
  if [[ -n "$5" ]]; then
    ob="$(wc -c <"$4" | tr -d ' ')"
    oh="$(sc_sha256 "$4")"
  fi
  jq -cn --arg s "$1" --arg d "$2" --argjson r "$3" --argjson b "$b" --arg h "$h" --arg ob "$ob" --arg oh "$oh" \
    '{source: $s, destination: $d, remapped: $r, bytes: $b, sha256: $h}
     + (if $oh == "" then {} else {gzip: {original_bytes: ($ob | tonumber), original_sha256: $oh}} end)'
}
