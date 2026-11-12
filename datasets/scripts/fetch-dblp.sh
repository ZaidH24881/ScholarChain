#!/usr/bin/env bash
# Bounded DBLP retrieval for ScholarChain.
# Owner: dataset-engineer. Manifest entry: datasets/dataset-manifest.yaml (datasets.dblp).
#
# Default (bounded) mode downloads only:
#   - the published MD5 file of the pinned monthly snapshot (tens of bytes)
#   - the pinned DTD (about 13 KB), verified against its recorded SHA-256
#   - the first --range-bytes bytes of the snapshot (default 512 KiB, max 8 MiB),
#     a truncated gzip stream that decompresses to the first few thousand records
# and prints the snapshot size from an HTTP HEAD request.
#
# Full mode (about 1.1 GB) requires --full AND --i-have-human-approval and verifies the
# published MD5. --full without the approval flag exits 3 before any network call.
# This script never uploads anything and never calls AWS.
#
# Usage:
#   fetch-dblp.sh [--out DIR] [--snapshot YYYY-MM-DD] [--range-bytes N]
#                 [--full --i-have-human-approval]

set -euo pipefail
SC_SCRIPT_NAME="fetch-dblp"
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

# Pinned values, verified 2026-11-12 against
# https://drops.dagstuhl.de/entities/artifact/10.4230/dblp.xml.2026-11-01
PINNED_SNAPSHOT="2026-11-01"
PINNED_MD5="18ad5db59592406ec74289975c4b44cb"
PINNED_BYTES="1116142729"
DTD_URL="https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2023/dblp-2023-06-28.dtd"
DTD_SHA256="03ec35cb34a4227572a0e89da407b06b6e44a6cc23e19cabc3b49b702a5f897d"
# Full mode only (after the human-approval gate): per-request time limit in seconds for
# the single full-snapshot GET. Bounded requests keep the 60 s ceiling from lib/common.sh.
DBLP_FULL_MAX_TIME=7200

OUT=""
SNAPSHOT="$PINNED_SNAPSHOT"
RANGE_BYTES=524288
FULL="no"
APPROVED="no"

usage() { sed -n '2,20p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; }

while [ "$#" -gt 0 ]; do
  case "$1" in
    --out) OUT="${2:?--out needs a directory}"; shift 2 ;;
    --snapshot) SNAPSHOT="${2:?--snapshot needs YYYY-MM-DD}"; shift 2 ;;
    --range-bytes) RANGE_BYTES="${2:?--range-bytes needs a number}"; shift 2 ;;
    --full) FULL="yes"; shift ;;
    --i-have-human-approval) APPROVED="yes"; shift ;;
    -h|--help) usage; exit 0 ;;
    *) sc_die "unknown argument: $1" 2 ;;
  esac
done

# Offline gate: an unapproved --full is refused (exit 3) before any directory or
# network call.
sc_full_preflight "$FULL" "$APPROVED" "dblp snapshot $SNAPSHOT" \
  "$PINNED_BYTES bytes for $PINNED_SNAPSHOT (about 1.1 GB compressed)"

sc_require_cmd curl awk
case "$SNAPSHOT" in
  [0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]) ;;
  *) sc_die "--snapshot must be YYYY-MM-DD" 2 ;;
esac
sc_require_int_range "--range-bytes" "$RANGE_BYTES" 1 8388608

YEAR="${SNAPSHOT%%-*}"
BASE="https://drops.dagstuhl.de/storage/artifacts/dblp/xml/$YEAR"
GZ_NAME="dblp-$SNAPSHOT.xml.gz"
GZ_URL="$BASE/$GZ_NAME"

if [ "$SNAPSHOT" != "$PINNED_SNAPSHOT" ]; then
  sc_log "WARNING: snapshot $SNAPSHOT is not the manifest-pinned $PINNED_SNAPSHOT."
  sc_log "WARNING: release dates are not always the 1st (October 2026 was 2026-10-03); check https://doi.org/10.4230/dblp.xml first."
fi

OUT="$(sc_prepare_out_dir "${OUT:-$(sc_default_out_dir dblp)}/snapshot_date=$SNAPSHOT")"
sc_log "output directory: $OUT"

# Published checksum (always small).
sc_fetch_once "$GZ_URL.md5" "$OUT/$GZ_NAME.md5" 4096
PUBLISHED_MD5="$(awk '{print $1; exit}' "$OUT/$GZ_NAME.md5")"
if [ "$SNAPSHOT" = "$PINNED_SNAPSHOT" ] && [ "$PUBLISHED_MD5" != "$PINNED_MD5" ]; then
  sc_die "published MD5 $PUBLISHED_MD5 differs from manifest-pinned $PINNED_MD5; stop and update the manifest"
fi

# DTD (pinned SHA-256).
sc_fetch_once "$DTD_URL" "$OUT/dblp-2023-06-28.dtd" 65536 "$DTD_SHA256"

REMOTE_SIZE="$(sc_remote_size "$GZ_URL")"
sc_log "remote size of $GZ_NAME: $REMOTE_SIZE bytes (manifest expects $PINNED_BYTES for $PINNED_SNAPSHOT)"

if sc_full_gate "$FULL" "$APPROVED" "$GZ_URL" "$REMOTE_SIZE bytes (about 1.1 GB compressed)"; then
  if [ -f "$OUT/$GZ_NAME" ] && [ "$(sc_md5 "$OUT/$GZ_NAME")" = "$PUBLISHED_MD5" ]; then
    sc_log "skip (md5 verified): $OUT/$GZ_NAME"
  else
    EXPECTED="$PINNED_BYTES"
    case "$REMOTE_SIZE" in ''|*[!0-9]*) ;; *) EXPECTED="$REMOTE_SIZE" ;; esac
    LIMIT=$(( EXPECTED + 268435456 ))
    sc_curl_get_full "$DBLP_FULL_MAX_TIME" "$GZ_URL" "$OUT/$GZ_NAME" "$LIMIT"
    GOT_MD5="$(sc_md5 "$OUT/$GZ_NAME")"
    [ "$GOT_MD5" = "$PUBLISHED_MD5" ] || sc_die "md5 mismatch: expected $PUBLISHED_MD5, got $GOT_MD5"
  fi
  gzip -t "$OUT/$GZ_NAME"
  sc_sha256 "$OUT/$GZ_NAME" > "$OUT/$GZ_NAME.sha256"
  sc_log "full snapshot verified: md5=$PUBLISHED_MD5 sha256=$(cat "$OUT/$GZ_NAME.sha256")"
  exit 0
fi

# Bounded mode: first RANGE_BYTES bytes of the compressed snapshot.
sc_fetch_range "$GZ_URL" "$OUT/$GZ_NAME.head-$RANGE_BYTES.part" "$RANGE_BYTES"
sc_log "bounded mode complete. The .part file is a truncated gzip stream: gzip -t will report"
sc_log "an unexpected end of file, which is expected. Decompress it with: gzip -dc FILE 2>/dev/null"
