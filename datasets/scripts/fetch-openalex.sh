#!/usr/bin/env bash
# Bounded OpenAlex API retrieval for ScholarChain.
# Owner: dataset-engineer. Manifest entry: datasets/dataset-manifest.yaml (datasets.openalex).
# Human-run only. Agents never run this script.
#
# Access is the OpenAlex API with a free API key (human ruling 3,
# docs/agent-runs/phase-03/rulings-03.md). There is no snapshot or bulk mode: the
# script never contacts the OpenAlex snapshot bucket, and --full is refused (exit 3).
#
# The API key:
#   - lives in AWS Secrets Manager; the manifest records only a placeholder reference;
#   - reaches this script only through the environment variable OPENALEX_API_KEY, which
#     the human sets in their own shell before running it;
#   - is sent as an "Authorization: Bearer" header that curl reads from standard input,
#     so it never appears in a URL, the process list, a log line, or a file;
#   - is never printed, logged, or written to disk by this script.
#
# Bounded mode looks up at most --max-records works by DOI (max 50) and at most
# --max-records authors by OpenAlex ID, one request per second, and writes one JSON
# file per record under --out (default: $TMPDIR/scholarchain-datasets/openalex/
# retrieved_on=YYYY-MM-DD). Abstracts (abstract_inverted_index) are kept as returned:
# they are retained in the raw zone (ruling 6). Output must never be written into
# datasets/samples; samples are produced by make-samples.sh, which removes abstracts.
#
# Usage:
#   OPENALEX_API_KEY=... fetch-openalex.sh [--out DIR] [--doi DOI ...] [--author ID ...]
#                                          [--max-records N]

set -euo pipefail
SC_SCRIPT_NAME="fetch-openalex"
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

API="https://api.openalex.org"

OUT=""
MAX_RECORDS=10
DOIS=""
AUTHORS=""

usage() { sed -n '2,27p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; }

while [ "$#" -gt 0 ]; do
  case "$1" in
    --out) OUT="${2:?--out needs a directory}"; shift 2 ;;
    --doi) DOIS="$DOIS ${2:?--doi needs a DOI}"; shift 2 ;;
    --author) AUTHORS="$AUTHORS ${2:?--author needs an OpenAlex author ID}"; shift 2 ;;
    --max-records) MAX_RECORDS="${2:?--max-records needs a number}"; shift 2 ;;
    --full|--i-have-human-approval|--entities|--snapshot)
      sc_die "$1 is not supported: OpenAlex is retrieved through the API only, no snapshot or full download (ruling 3)" 3 ;;
    -h|--help) usage; exit 0 ;;
    *) sc_die "unknown argument: $1" 2 ;;
  esac
done

sc_require_cmd curl
sc_require_int_range "--max-records" "$MAX_RECORDS" 1 50
[ -n "$DOIS$AUTHORS" ] || sc_die "give at least one --doi or --author" 2

# Strict OpenAlex author ID check (B02-6): exactly "A" followed by one or more ASCII
# digits, nothing else. "/", "..", and any other prefix or suffix are refused here,
# before any network call, so an ID never reaches a URL or a file path unchecked.
oa_check_author() {
  local id="$1" digits
  digits="${id#A}"
  if [ "$digits" = "$id" ] || [ -z "$digits" ]; then
    sc_die "author ID must be A followed by digits only, got: $id" 2
  fi
  case "$digits" in
    *[!0123456789]*) sc_die "author ID must be A followed by digits only, got: $id" 2 ;;
  esac
}
set -f
for a in $AUTHORS; do
  oa_check_author "$a"
done
set +f
if [ -z "${OPENALEX_API_KEY:-}" ]; then
  sc_die "OPENALEX_API_KEY is not set. The human sets it in their own shell from the AWS Secrets Manager secret; this script never reads the secret itself" 2
fi

RETRIEVED_ON="$(date -u +%Y-%m-%d)"
OUT="$(sc_prepare_out_dir "${OUT:-$(sc_default_out_dir openalex)/retrieved_on=$RETRIEVED_ON}")"
sc_log "output directory: $OUT"
mkdir -p "$OUT/works" "$OUT/authors"

# One keyed GET. The header line goes to curl on standard input (-H @-), so the key is
# never an argument. sc_fetch_once logs only the URL, which carries no key.
oa_get() {
  local url="$1" dest="$2"
  printf 'Authorization: Bearer %s\n' "$OPENALEX_API_KEY" \
    | sc_fetch_once "$url" "$dest" 2097152 "" -H @-
}

count=0
for doi in $DOIS; do
  count=$((count + 1))
  if [ "$count" -gt "$MAX_RECORDS" ]; then
    sc_log "max records ($MAX_RECORDS) reached; skipping remaining DOIs"
    break
  fi
  safe="$(printf '%s' "$doi" | tr '/:' '__')"
  oa_get "$API/works/doi:$doi" "$OUT/works/$safe.json"
  sleep 1
done

count=0
set -f
for a in $AUTHORS; do
  count=$((count + 1))
  if [ "$count" -gt "$MAX_RECORDS" ]; then
    sc_log "max records ($MAX_RECORDS) reached; skipping remaining authors"
    break
  fi
  # Defence in depth: the same strict check runs again right before use.
  oa_check_author "$a"
  oa_get "$API/authors/$a" "$OUT/authors/$a.json"
  sleep 1
done
set +f

printf '%s\n' "$RETRIEVED_ON" > "$OUT/retrieved_on.txt"
sc_log "bounded mode complete (retrieved_on=$RETRIEVED_ON)"
