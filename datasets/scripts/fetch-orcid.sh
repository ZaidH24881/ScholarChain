#!/usr/bin/env bash
# Bounded ORCID Public Data File retrieval for ScholarChain.
# Owner: dataset-engineer. Manifest entry: datasets/dataset-manifest.yaml (datasets.orcid).
#
# Default (bounded) mode downloads only the figshare metadata record of the pinned
# ORCID Public Data File (file names, sizes, published MD5 values) and, if
# --head-bytes N is given (max 8 MiB), the first N bytes of the summaries archive,
# a truncated gzip stream that decompresses to a few hundred complete XML summaries.
#
# Full mode downloads ORCID_2026_10_summaries.tar.gz (57,290,954,546 bytes) only,
# verifying the published MD5. It requires --full AND --i-have-human-approval;
# --full without the approval flag exits 3 before any network call.
# The activities archives are out of scope (human ruling 5,
# docs/agent-runs/phase-03/rulings-03.md) and are never downloaded; the former
# --include-activities option is refused (exit 3).
#
# Ingestion (hadoop-engineer normalizer) must drop the person-level email and address
# elements listed in datasets/schemas/orcid.md ("Ingestion drops"). This script only
# downloads; it does not parse records.
#
# The ORCID public API is not used for bulk retrieval: its terms of service grant a
# limited non-commercial licence, while the Public Data File is CC0.
# Human-run only. Agents never run this script.
#
# Usage:
#   fetch-orcid.sh [--out DIR] [--head-bytes N] [--full --i-have-human-approval]

set -euo pipefail
SC_SCRIPT_NAME="fetch-orcid"
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

# Pinned release, verified 2026-11-12 through https://api.figshare.com/v2/articles/34697766
FIGSHARE_ARTICLE="34697766"
PINNED_RELEASE="ORCID_2026_10"
SUMMARIES_URL="https://ndownloader.figshare.com/files/70342863"
SUMMARIES_NAME="ORCID_2026_10_summaries.tar.gz"
SUMMARIES_BYTES="57290954546"
SUMMARIES_MD5="a55a16fe0b292bda03cc6016546c8984"
# Full mode only (after the human-approval gate): per-request time limit in seconds for
# the single summaries-archive GET. Bounded requests keep the 60 s ceiling from
# lib/common.sh.
ORCID_FULL_MAX_TIME=86400

OUT=""
HEAD_BYTES=0
FULL="no"
APPROVED="no"

usage() { sed -n '2,26p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; }

while [ "$#" -gt 0 ]; do
  case "$1" in
    --out) OUT="${2:?--out needs a directory}"; shift 2 ;;
    --head-bytes) HEAD_BYTES="${2:?--head-bytes needs a number}"; shift 2 ;;
    --full) FULL="yes"; shift ;;
    --i-have-human-approval) APPROVED="yes"; shift ;;
    --include-activities)
      sc_die "--include-activities is not supported: ORCID ingestion uses the summaries file only (ruling 5)" 3 ;;
    -h|--help) usage; exit 0 ;;
    *) sc_die "unknown argument: $1" 2 ;;
  esac
done

# Offline gate: an unapproved --full is refused (exit 3) before the figshare metadata
# request, before any directory is created.
sc_full_preflight "$FULL" "$APPROVED" "ORCID Public Data File $PINNED_RELEASE summaries" \
  "$SUMMARIES_BYTES bytes (summaries only)"

sc_require_cmd curl python3
sc_require_int_range "--head-bytes" "$HEAD_BYTES" 0 8388608

OUT="$(sc_prepare_out_dir "${OUT:-$(sc_default_out_dir orcid)}/$PINNED_RELEASE")"
sc_log "output directory: $OUT"

sc_fetch_once "https://api.figshare.com/v2/articles/$FIGSHARE_ARTICLE" "$OUT/figshare-article.json" 4194304

# Extract the file list and confirm the pinned summaries checksum is still published.
python3 -I -c '
import json, sys
d = json.load(open(sys.argv[1]))
pinned_name, pinned_md5 = sys.argv[2], sys.argv[3]
seen = False
with open(sys.argv[4], "w") as out:
    for f in d.get("files", []):
        out.write("%s %s %s %s\n" % (f["name"], f["size"], f.get("supplied_md5") or f.get("computed_md5"), f["download_url"]))
        if f["name"] == pinned_name:
            seen = True
            if (f.get("supplied_md5") or f.get("computed_md5")) != pinned_md5:
                sys.exit("published MD5 for %s changed; update the manifest" % pinned_name)
if not seen:
    sys.exit("pinned file %s is not listed in the figshare record" % pinned_name)
' "$OUT/figshare-article.json" "$SUMMARIES_NAME" "$SUMMARIES_MD5" "$OUT/files.txt"
sc_log "file list written to $OUT/files.txt"

EXPECT="$SUMMARIES_BYTES bytes (summaries only)"

if sc_full_gate "$FULL" "$APPROVED" "ORCID Public Data File $PINNED_RELEASE summaries" "$EXPECT"; then
  while read -r name size md5 url; do
    # Summaries archive only; activities archives are out of scope (ruling 5).
    [ "$name" = "$SUMMARIES_NAME" ] || continue
    dest="$OUT/$name"
    if [ -f "$dest" ] && [ "$(sc_file_size "$dest")" = "$size" ] && [ "$(sc_md5 "$dest")" = "$md5" ]; then
      sc_log "skip (md5 verified): $dest"
      continue
    fi
    sc_curl_get_full "$ORCID_FULL_MAX_TIME" "$url" "$dest" "$((size + 1024))"
    [ "$(sc_md5 "$dest")" = "$md5" ] || sc_die "md5 mismatch for $dest"
    sc_sha256 "$dest" > "$dest.sha256"
  done < "$OUT/files.txt"
  sc_log "full download complete"
  exit 0
fi

if [ "$HEAD_BYTES" -gt 0 ]; then
  sc_fetch_range "$SUMMARIES_URL" "$OUT/$SUMMARIES_NAME.head-$HEAD_BYTES.part" "$HEAD_BYTES"
  sc_log "the .part file is a truncated gzip+tar stream; the last tar member is incomplete"
fi
sc_log "bounded mode complete"
