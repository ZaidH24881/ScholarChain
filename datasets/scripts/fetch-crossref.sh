#!/usr/bin/env bash
# Bounded Crossref REST API retrieval for ScholarChain.
# Owner: dataset-engineer. Manifest entry: datasets/dataset-manifest.yaml (datasets.crossref).
# Human-run only. Agents never run this script.
#
# Access is the public Crossref REST API for subset DOIs (human ruling 4,
# docs/agent-runs/phase-03/rulings-03.md). There is no bulk mode: the annual public
# data file is not used, and --full is refused (exit 3).
#
# Abstracts are excluded at ingestion (ruling 6): the "abstract" field of each
# response's message is removed before the response is written, and the unmodified
# download is deleted.
#
# Bounded mode looks up at most --max-records DOIs (max 50), one request per second,
# and writes one JSON file per DOI under --out (default: $TMPDIR/scholarchain-datasets/
# crossref/retrieved_on=YYYY-MM-DD). Re-running skips files whose recorded SHA-256
# still matches.
#
# DOI handling (B02b-3): each --doi value is kept as one literal argument (never
# word-split or globbed). It is percent-encoded as one URL path segment (every byte
# except A-Z a-z 0-9 - . _ ~ becomes %XX, so "/" is sent as %2F) and curl runs with
# --globoff. The file name is "doi-" plus an escape encoding: the bytes a-z 0-9 . -
# stay, every other byte (uppercase letters, "/", ":", "%", "_", non-ASCII) becomes
# %XX with uppercase hex. The encoding is reversible, so two different DOIs never
# share a file, also on case-insensitive file systems. A DOI whose name would exceed
# 200 bytes is refused.
#
# Usage:
#   fetch-crossref.sh [--out DIR] --doi DOI [--doi DOI ...] [--max-records N]

set -euo pipefail
SC_SCRIPT_NAME="fetch-crossref"
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

API="https://api.crossref.org"
OUT=""
MAX_RECORDS=10
# One array element per --doi argument, never word-split or globbed (B02b-3).
DOIS=()

usage() { sed -n '2,29p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; }

while [ "$#" -gt 0 ]; do
  case "$1" in
    --out) OUT="${2:?--out needs a directory}"; shift 2 ;;
    --doi) DOIS+=("${2:?--doi needs a DOI}"); shift 2 ;;
    --max-records) MAX_RECORDS="${2:?--max-records needs a number}"; shift 2 ;;
    --full|--i-have-human-approval)
      sc_die "$1 is not supported: Crossref is retrieved through the REST API only, no bulk download (ruling 4)" 3 ;;
    -h|--help) usage; exit 0 ;;
    *) sc_die "unknown argument: $1" 2 ;;
  esac
done

sc_require_cmd curl python3
sc_require_int_range "--max-records" "$MAX_RECORDS" 1 50
[ "${#DOIS[@]}" -gt 0 ] || sc_die "bounded mode needs at least one --doi" 2

# Injective DOI-to-file-name encoding (see header). Output is "doi-<escaped>".
cr_file_name() {
  python3 -I -c '
import os, sys
safe = set(b"abcdefghijklmnopqrstuvwxyz0123456789.-")
raw = os.fsencode(sys.argv[1])
name = "doi-" + "".join(chr(c) if c in safe else "%%%02X" % c for c in raw)
if len(name) > 200:
    sys.exit("DOI too long for a file name (encoded length %d > 200)" % len(name))
sys.stdout.write(name)
' "$1"
}

# Percent-encode a DOI as a single URL path segment (RFC 3986 unreserved bytes only).
cr_url_segment() {
  python3 -I -c '
import os, sys, urllib.parse
sys.stdout.write(urllib.parse.quote(os.fsencode(sys.argv[1]), safe=""))
' "$1"
}

# Refuse every unusable DOI before any directory is created or any request is made.
for doi in "${DOIS[@]}"; do
  cr_file_name "$doi" > /dev/null || sc_die "unusable DOI: $doi" 2
done

RETRIEVED_ON="$(date -u +%Y-%m-%d)"
OUT="$(sc_prepare_out_dir "${OUT:-$(sc_default_out_dir crossref)/retrieved_on=$RETRIEVED_ON}")"
sc_log "output directory: $OUT"
mkdir -p "$OUT/works"

count=0
for doi in "${DOIS[@]}"; do
  count=$((count + 1))
  if [ "$count" -gt "$MAX_RECORDS" ]; then
    sc_log "max records ($MAX_RECORDS) reached; skipping remaining DOIs"
    break
  fi
  name="$(cr_file_name "$doi")" || sc_die "unusable DOI: $doi" 2
  segment="$(cr_url_segment "$doi")" || sc_die "could not encode DOI for the URL: $doi" 2
  url="$API/works/$segment"
  dest="$OUT/works/$name.json"
  if [ -f "$dest" ] && [ -f "$dest.sha256" ] && [ "$(cat "$dest.sha256")" = "$(sc_sha256 "$dest")" ]; then
    sc_log "skip (matches recorded sha256): $dest"
    continue
  fi
  sc_log "GET $url (max 4194304 bytes)"
  sc_curl_get "$url" "$dest.download" 4194304 --globoff
  python3 -I -c '
import json, sys
src, dest = sys.argv[1], sys.argv[2]
d = json.load(open(src, encoding="utf-8"))
msg = d.get("message")
if not isinstance(msg, dict):
    sys.exit("unexpected Crossref response shape: no message object")
msg.pop("abstract", None)
with open(dest, "w", encoding="utf-8") as f:
    json.dump(d, f, ensure_ascii=False, separators=(",", ":"))
    f.write("\n")
' "$dest.download" "$dest" || { rm -f "$dest.download" "$dest"; sc_die "could not strip the abstract from $doi; nothing kept"; }
  rm -f "$dest.download"
  sc_sha256 "$dest" > "$dest.sha256"
  sc_log "ok $dest (abstract removed) sha256=$(cat "$dest.sha256")"
  sleep 1
done

printf '%s\n' "$RETRIEVED_ON" > "$OUT/retrieved_on.txt"
sc_log "bounded mode complete (retrieved_on=$RETRIEVED_ON)"
