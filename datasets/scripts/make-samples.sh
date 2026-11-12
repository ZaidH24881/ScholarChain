#!/usr/bin/env bash
# Regenerate the real-data samples in datasets/samples/ from bounded fetches.
# Owner: dataset-engineer. Every sample is recorded in datasets/dataset-manifest.yaml
# (datasets.<name>.samples) with its origin, licence, modifications, and SHA-256.
#
# Network use is bounded: one 512 KiB byte range of the pinned DBLP snapshot, one
# 1 MiB byte range of the pinned ORCID summaries archive, the pinned DBLP DTD,
# and 10 single-record API calls (OpenAlex and Crossref).
#
# Idempotence: each sample is built in a temporary directory first.
#   - target missing             -> written
#   - target identical (SHA-256) -> left untouched
#   - target differs             -> refused, unless --refresh is given
# OpenAlex and Crossref API records change over time, so a regeneration after the
# recorded retrieval date normally differs; with --refresh the new files are written
# and their SHA-256 values printed so the manifest can be updated in the same change.
#
# Not generated here: datasets/samples/dblp/dblp-synthetic-types.xml (hand-written,
# synthetic) is maintained by hand and validated by validate-manifest.sh.
#
# Usage:
#   make-samples.sh [--out DIR] [--refresh]
# DIR defaults to datasets/samples in this repository (the only script allowed to
# write inside the repository).

set -euo pipefail
SC_SCRIPT_NAME="make-samples"
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

DBLP_GZ_URL="https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2026/dblp-2026-11-01.xml.gz"
DBLP_DTD_URL="https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2023/dblp-2023-06-28.dtd"
DBLP_DTD_SHA256="03ec35cb34a4227572a0e89da407b06b6e44a6cc23e19cabc3b49b702a5f897d"
DBLP_KEYS="reference/vision/X14bd reference/vision/Singh14 reference/crc/HidaDLKGBTLLMVLRDKPB07 reference/wiley/GurerLBDHCCGMPWSSCTG08 reference/crc/AudzevichMRSTCAHWWPWDEE12"
ORCID_SUMMARIES_URL="https://ndownloader.figshare.com/files/70342863"
ORCID_IDS="0000-0001-5045-1000 0000-0001-5022-4000"
SAMPLE_DOIS="10.1201/9781420011296.ch29 10.1002/9780470050118.ecse472 10.1201/b16631-16 10.1387/ausart.24927"
OPENALEX_AUTHORS="A5081699368 A5093412399"

OUT=""
REFRESH="no"
while [ "$#" -gt 0 ]; do
  case "$1" in
    --out) OUT="${2:?--out needs a directory}"; shift 2 ;;
    --refresh) REFRESH="yes"; shift ;;
    -h|--help) sed -n '2,25p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) sc_die "unknown argument: $1" 2 ;;
  esac
done

sc_require_cmd curl python3 awk
ROOT="$(sc_repo_root)"
OUT="$(sc_prepare_out_dir "${OUT:-$ROOT/datasets/samples}" yes)"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/scholarchain-samples.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/fetch" "$WORK/new/dblp" "$WORK/new/openalex" "$WORK/new/crossref" "$WORK/new/orcid"
sc_log "building samples in $WORK, target $OUT"

# 1. DBLP: bounded range of the pinned snapshot, verbatim records in snapshot order.
sc_fetch_range "$DBLP_GZ_URL" "$WORK/fetch/dblp.head.gz" 524288
sc_fetch_once "$DBLP_DTD_URL" "$WORK/new/dblp/dblp-2023-06-28.dtd" 65536 "$DBLP_DTD_SHA256"
python3 -I - "$WORK/fetch/dblp.head.gz" "$WORK/new/dblp/dblp-2026-11-01-excerpt.xml" $DBLP_KEYS <<'PY'
import sys, zlib
src, dest, keys = sys.argv[1], sys.argv[2], sys.argv[3:]
data = zlib.decompressobj(16 + zlib.MAX_WBITS).decompress(open(src, "rb").read())
text = data.decode("latin-1")
records = []
for key in keys:
    i = text.find('key="%s"' % key)
    if i < 0:
        sys.exit("dblp key not found in bounded range: " + key)
    start = text.rfind("<", 0, i)
    tag = text[start + 1:text.find(" ", start)]
    end = text.find("</%s>" % tag, i)
    if end < 0:
        sys.exit("record truncated in bounded range: " + key)
    records.append((start, text[start:end + len(tag) + 3]))
records.sort()
header = text[:text.find("<dblp>") + len("<dblp>")]
out = header + "\n" + "\n".join(r for _, r in records) + "\n</dblp>\n"
open(dest, "wb").write(out.encode("latin-1"))
PY

# 2. OpenAlex: works by DOI and authors by ID, abstracts removed, compact JSON Lines.
# When the human has set OPENALEX_API_KEY (ruling 3), it is sent as a Bearer header read
# by curl from standard input, never as an argument, URL, log line, or file. Without it
# the six OpenAlex calls run keyless, which fits the keyless daily budget.
oa_get() {
  if [ -n "${OPENALEX_API_KEY:-}" ]; then
    printf 'Authorization: Bearer %s\n' "$OPENALEX_API_KEY" \
      | sc_fetch_once "$1" "$2" 2097152 "" -H @-
  else
    sc_fetch_once "$1" "$2" 2097152
  fi
}
for doi in $SAMPLE_DOIS; do
  safe="$(printf '%s' "$doi" | tr '/:' '__')"
  oa_get "https://api.openalex.org/works/doi:$doi" "$WORK/fetch/oa-work-$safe.json"
  sc_fetch_once "https://api.crossref.org/works/$doi" "$WORK/fetch/cr-work-$safe.json" 4194304
  sleep 1
done
for a in $OPENALEX_AUTHORS; do
  oa_get "https://api.openalex.org/authors/$a" "$WORK/fetch/oa-author-$a.json"
  sleep 1
done
python3 -I - "$WORK/fetch" "$WORK/new" <<'PY'
import glob, json, os, sys
fetch, new = sys.argv[1], sys.argv[2]
def dump(rows, path):
    with open(path, "w", encoding="utf-8") as f:
        for r in rows:
            f.write(json.dumps(r, ensure_ascii=False, separators=(",", ":")) + "\n")
works = [json.load(open(p)) for p in sorted(glob.glob(os.path.join(fetch, "oa-work-*.json")))]
for w in works:
    w["abstract_inverted_index"] = None
dump(sorted(works, key=lambda w: w["id"]), os.path.join(new, "openalex", "works.jsonl"))
authors = [json.load(open(p)) for p in sorted(glob.glob(os.path.join(fetch, "oa-author-*.json")))]
dump(sorted(authors, key=lambda a: a["id"]), os.path.join(new, "openalex", "authors.jsonl"))
cr = [json.load(open(p))["message"] for p in sorted(glob.glob(os.path.join(fetch, "cr-work-*.json")))]
for c in cr:
    c.pop("abstract", None)
dump(sorted(cr, key=lambda c: c["DOI"].lower()), os.path.join(new, "crossref", "works.jsonl"))
PY

# 3. ORCID: bounded range of the pinned CC0 summaries archive, members copied byte for byte.
sc_fetch_range "$ORCID_SUMMARIES_URL" "$WORK/fetch/orcid.head.tgz" 1048576
python3 -I - "$WORK/fetch/orcid.head.tgz" "$WORK/new/orcid" $ORCID_IDS <<'PY'
import os, sys, zlib
src, dest, ids = sys.argv[1], sys.argv[2], set(sys.argv[3:])
buf = zlib.decompressobj(16 + zlib.MAX_WBITS).decompress(open(src, "rb").read())
off, found = 0, set()
while off + 512 <= len(buf):
    h = buf[off:off + 512]
    if h == bytes(512):
        break
    name = h[0:100].rstrip(b"\0").decode()
    size = int(h[124:136].rstrip(b"\0 ") or b"0", 8)
    if off + 512 + size > len(buf):
        break
    base = os.path.basename(name)
    if h[156:157] == b"0" and base[:-4] in ids:
        open(os.path.join(dest, base), "wb").write(buf[off + 512:off + 512 + size])
        found.add(base[:-4])
    off += 512 + ((size + 511) // 512) * 512
missing = ids - found
if missing:
    sys.exit("ORCID iDs not found in bounded range: " + " ".join(sorted(missing)))
PY

# 4. Refuse any built sample that carries an abstract or an email address (rulings 6, 8).
#    validate-manifest.sh applies the same checks to committed samples.
python3 -I - "$WORK/new" <<'PY'
import json, os, re, sys
new = sys.argv[1]
email = re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}")
bad = []
for dirpath, _, files in os.walk(new):
    for fn in files:
        p = os.path.join(dirpath, fn)
        text = open(p, "rb").read().decode("utf-8", errors="replace")
        if email.search(text):
            bad.append("email address in " + p)
        if fn.endswith(".jsonl"):
            for n, line in enumerate(text.splitlines(), 1):
                r = json.loads(line)
                if r.get("abstract") is not None or r.get("abstract_inverted_index") is not None:
                    bad.append("abstract in %s line %d" % (p, n))
if bad:
    sys.exit("refusing samples: " + "; ".join(bad))
PY

# 5. Install with the idempotence rule and report checksums.
status=0
for rel in dblp/dblp-2026-11-01-excerpt.xml dblp/dblp-2023-06-28.dtd openalex/works.jsonl \
           openalex/authors.jsonl crossref/works.jsonl \
           orcid/0000-0001-5045-1000.xml orcid/0000-0001-5022-4000.xml; do
  new="$WORK/new/$rel"
  dest="$OUT/$rel"
  newsum="$(sc_sha256 "$new")"
  mkdir -p "$(dirname "$dest")"
  if [ ! -f "$dest" ]; then
    cp "$new" "$dest"
    sc_log "written   $rel sha256=$newsum bytes=$(sc_file_size "$new")"
  elif [ "$(sc_sha256 "$dest")" = "$newsum" ]; then
    sc_log "unchanged $rel"
  elif [ "$REFRESH" = "yes" ]; then
    cp "$new" "$dest"
    sc_log "refreshed $rel sha256=$newsum bytes=$(sc_file_size "$new") (update the manifest)"
  else
    sc_log "DIFFERS   $rel new sha256=$newsum (left untouched; rerun with --refresh to replace)"
    status=4
  fi
done
exit "$status"
