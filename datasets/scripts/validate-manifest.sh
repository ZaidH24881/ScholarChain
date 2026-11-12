#!/usr/bin/env bash
# Validate datasets/dataset-manifest.yaml and the committed samples.
# Owner: dataset-engineer. No network access, no writes.
#
# Checks:
#   - manifest_version, updated_on, and the documented SCHOLARCHAIN_RAW_BUCKET variable
#   - every dataset entry carries every required field, non-empty, owner dataset-engineer
#   - DBLP plus at least three required enrichment datasets
#   - any value "unknown" has a sibling "<field>_reason"
#   - raw prefixes use the ${SCHOLARCHAIN_RAW_BUCKET} placeholder, never a literal bucket
#   - licence (including additional_terms_urls), source, and verification URLs are
#     HTTPS; verification dates are YYYY-MM-DD
#   - retrieval scripts exist under datasets/scripts and pass bash -n
#   - every required dataset has at least one sample; every sample exists, matches its
#     recorded SHA-256 and byte count, and declares synthetic, origin, and licence
#   - no unrecorded file sits under datasets/samples (except .gitkeep)
#   - total sample bytes stay within sample_budget_bytes (at most 1 MiB)
#   - every sample_links value appears in each listed sample file, and ORCID iDs pass
#     the ISO 7064 MOD 11-2 check unless marked expect_valid_checksum: false
#   Human rulings of 2026-11-12 (docs/agent-runs/phase-03/rulings-03.md):
#   - OpenAlex, ORCID, and Crossref exist with required: true (rulings 3 to 5)
#   - OpenAlex and Crossref are API-only: no full or bulk download command, only API
#     download URLs, and any API key is a placeholder reference, never a value (3, 4)
#   - OpenAlex abstracts retained, Crossref abstracts excluded, recorded per entry (6)
#   - no sample carries an abstract (non-null field named *abstract*) (6)
#   - no sample contains an email address (8)
#   - no key listed under excluded_datasets has an entry or a fetch script (7)
#   Human rulings of 2026-11-12, round 2 (docs/agent-runs/phase-03/rulings-04.md):
#   - ORCID ingestion_drops lists email:emails, address:addresses,
#     history:verified-email, and history:verified-primary-email with their namespace
#     URIs, never drops common:address, and records it as kept (rulings 2 and 3)
#   - unresolved_questions and deferred entries are well formed with unique ids (4, 5)
#
# Usage:
#   validate-manifest.sh [--root REPO_ROOT] [--manifest PATH]
# Exit status: 0 valid, 1 invalid, 2 usage or environment error.

set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
ROOT="$(cd "$HERE/../.." && pwd -P)"
MANIFEST=""

while [ "$#" -gt 0 ]; do
  case "$1" in
    --root) ROOT="$(cd "${2:?--root needs a directory}" && pwd -P)"; shift 2 ;;
    --manifest) MANIFEST="${2:?--manifest needs a path}"; shift 2 ;;
    -h|--help) sed -n '2,36p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) printf 'validate-manifest: unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done
MANIFEST="${MANIFEST:-$ROOT/datasets/dataset-manifest.yaml}"
[ -f "$MANIFEST" ] || { printf 'validate-manifest: manifest not found: %s\n' "$MANIFEST" >&2; exit 2; }
command -v python3 >/dev/null 2>&1 || { printf 'validate-manifest: python3 is required\n' >&2; exit 2; }

python3 -I - "$ROOT" "$MANIFEST" <<'PY'
import hashlib, json, os, re, subprocess, sys

root, manifest_path = sys.argv[1], sys.argv[2]
errors = []

def err(msg):
    errors.append(msg)

def load_yaml(path):
    try:
        import yaml  # PyYAML, if installed
        with open(path, encoding="utf-8") as f:
            return yaml.safe_load(f)
    except ImportError:
        pass
    ruby = 'require "yaml"; require "json"; puts JSON.generate(YAML.safe_load(File.read(ARGV[0]), permitted_classes: [Date]))'
    try:
        out = subprocess.run(["ruby", "-e", 'require "date"; ' + ruby, path],
                             check=True, capture_output=True, text=True).stdout
    except (OSError, subprocess.CalledProcessError) as e:
        print("validate-manifest: need PyYAML or ruby (Psych) to parse YAML: %s" % e, file=sys.stderr)
        sys.exit(2)
    return json.loads(out)

try:
    m = load_yaml(manifest_path)
except Exception as e:  # malformed YAML
    print("INVALID: manifest does not parse as YAML: %s" % e)
    sys.exit(1)
if not isinstance(m, dict):
    print("INVALID: manifest top level must be a mapping")
    sys.exit(1)

# Human rulings of 2026-11-12 (docs/agent-runs/phase-03/rulings-03.md).
REQUIRED_ENRICHMENT = ("openalex", "orcid", "crossref")
API_ONLY = ("openalex", "crossref")
ABSTRACT_POLICY = {"openalex": "retained in the raw zone", "crossref": "excluded at ingestion"}
EMAIL = re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}")

DATE = re.compile(r"^\d{4}-\d{2}-\d{2}$")
HEX64 = re.compile(r"^[0-9a-f]{64}$")
SEMVER = re.compile(r"^\d+\.\d+\.\d+$")
PLACEHOLDER_PREFIX = "s3://${SCHOLARCHAIN_RAW_BUCKET}/"

def nonempty(v):
    if v is None:
        return False
    if isinstance(v, (str, list, dict)) and len(v) == 0:
        return False
    return True

def as_text(v):
    return v if isinstance(v, str) else str(v)

# Top level.
if not SEMVER.match(as_text(m.get("manifest_version", ""))):
    err("manifest_version must be MAJOR.MINOR.PATCH")
if not DATE.match(as_text(m.get("updated_on", ""))):
    err("updated_on must be YYYY-MM-DD")
envs = m.get("environment_variables") or {}
if "SCHOLARCHAIN_RAW_BUCKET" not in envs or not nonempty(envs.get("SCHOLARCHAIN_RAW_BUCKET")):
    err("environment_variables.SCHOLARCHAIN_RAW_BUCKET must be documented")
budget = m.get("sample_budget_bytes")
if not isinstance(budget, int) or budget <= 0 or budget > 1048576:
    err("sample_budget_bytes must be an integer in 1..1048576")
    budget = 1048576

datasets = m.get("datasets")
if not isinstance(datasets, dict) or not datasets:
    print("INVALID: datasets must be a non-empty mapping")
    sys.exit(1)

REQUIRED = {
    "name": None, "required": None, "purpose": None, "availability": None,
    "official_source": ["landing_url", "documentation_urls"],
    "license": ["id", "name", "text_url", "terms_url", "verified_on", "verification_url"],
    "snapshot": ["snapshot_date", "retrieval_policy", "verified_on"],
    "retrieval": ["script", "bounded_command", "full_command"],
    "format": None, "compression": None,
    "size": ["expected", "observed"],
    "raw_prefix": None,
    "integrity": ["method"],
    "schema": ["version", "note"],
    "subset_rule": None, "incremental_update_strategy": None, "linkage_fields": None,
    "privacy": None, "limitations": None, "validation": None, "owner": None,
}

def check_unknowns(node, where):
    if isinstance(node, dict):
        for k, v in node.items():
            if isinstance(v, str) and v.strip().lower() == "unknown":
                if not nonempty(node.get(k + "_reason")):
                    err("%s.%s is 'unknown' without %s_reason" % (where, k, k))
            check_unknowns(v, "%s.%s" % (where, k))
    elif isinstance(node, list):
        for i, v in enumerate(node):
            check_unknowns(v, "%s[%d]" % (where, i))

def check_https(v, where):
    vals = v if isinstance(v, list) else [v]
    for u in vals:
        if not isinstance(u, str) or not u.startswith("https://"):
            err("%s must be an https:// URL, got %r" % (where, u))

def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()

recorded_samples = {}
required_enrichment = 0
for key, d in datasets.items():
    w = "datasets.%s" % key
    if not isinstance(d, dict):
        err("%s must be a mapping" % w)
        continue
    for field, subs in REQUIRED.items():
        if field not in d or not nonempty(d[field]) and d.get(field) is not False:
            err("%s.%s is missing or empty" % (w, field))
            continue
        if subs:
            if not isinstance(d[field], dict):
                err("%s.%s must be a mapping" % (w, field))
                continue
            for s in subs:
                if not nonempty(d[field].get(s)):
                    err("%s.%s.%s is missing or empty" % (w, field, s))
    check_unknowns(d, w)
    if d.get("owner") != "dataset-engineer":
        err("%s.owner must be dataset-engineer" % w)
    if not isinstance(d.get("required"), bool):
        err("%s.required must be true or false" % w)
    elif d["required"] and key != "dblp":
        required_enrichment += 1
    rp = d.get("raw_prefix")
    if isinstance(rp, str):
        if not rp.startswith(PLACEHOLDER_PREFIX) or not rp.endswith("/"):
            err("%s.raw_prefix must start with %s and end with /" % (w, PLACEHOLDER_PREFIX))
    src = d.get("official_source") or {}
    if isinstance(src, dict):
        for k in ("landing_url", "documentation_urls", "download_urls"):
            if k in src:
                check_https(src[k], "%s.official_source.%s" % (w, k))
    lic = d.get("license") or {}
    if isinstance(lic, dict):
        for k in ("text_url", "terms_url", "additional_terms_urls", "verification_url"):
            if k in lic:
                check_https(lic[k], "%s.license.%s" % (w, k))
        if lic.get("verified_on") is not None and not DATE.match(as_text(lic.get("verified_on"))):
            err("%s.license.verified_on must be YYYY-MM-DD" % w)
    snap = d.get("snapshot") or {}
    if isinstance(snap, dict) and snap.get("verified_on") is not None and not DATE.match(as_text(snap.get("verified_on"))):
        err("%s.snapshot.verified_on must be YYYY-MM-DD" % w)
    ret = d.get("retrieval") or {}
    if isinstance(ret, dict) and isinstance(ret.get("script"), str):
        sp = ret["script"]
        full = os.path.join(root, sp)
        if not sp.startswith("datasets/scripts/") or not os.path.isfile(full):
            err("%s.retrieval.script %s must exist under datasets/scripts/" % (w, sp))
        else:
            r = subprocess.run(["bash", "-n", full], capture_output=True, text=True)
            if r.returncode != 0:
                err("%s.retrieval.script fails bash -n: %s" % (w, r.stderr.strip()))
    val = d.get("validation")
    if not isinstance(val, list) or not all(isinstance(x, str) and x.strip() for x in val):
        err("%s.validation must be a non-empty list of commands" % w)
    lf = d.get("linkage_fields")
    if not isinstance(lf, list) or not lf:
        err("%s.linkage_fields must be a non-empty list" % w)

    samples = d.get("samples") or []
    if d.get("required") is True and not samples:
        err("%s is required but has no samples" % w)
    for i, s in enumerate(samples):
        sw = "%s.samples[%d]" % (w, i)
        if not isinstance(s, dict):
            err("%s must be a mapping" % sw)
            continue
        for k in ("path", "sha256", "bytes", "synthetic", "origin", "license", "modifications"):
            if k not in s or (s[k] is None) or (isinstance(s[k], (str, list, dict)) and not s[k] and k != "modifications"):
                err("%s.%s is missing" % (sw, k))
        if not isinstance(s.get("synthetic"), bool):
            err("%s.synthetic must be true or false" % sw)
        origin = s.get("origin") or {}
        if not isinstance(origin, dict) or not nonempty(origin.get("method")) or not nonempty(origin.get("retrieved_on")):
            err("%s.origin needs method and retrieved_on" % sw)
        p = s.get("path")
        if not isinstance(p, str) or not p.startswith("datasets/samples/"):
            err("%s.path must start with datasets/samples/" % sw)
            continue
        full = os.path.join(root, p)
        if not os.path.isfile(full):
            err("%s.path %s does not exist" % (sw, p))
            continue
        recorded_samples[os.path.normpath(full)] = p
        if not HEX64.match(as_text(s.get("sha256", ""))):
            err("%s.sha256 must be 64 lowercase hex characters" % sw)
        else:
            got = sha256(full)
            if got != s["sha256"]:
                err("%s sha256 mismatch for %s: recorded %s, actual %s" % (sw, p, s["sha256"], got))
        size = os.path.getsize(full)
        if s.get("bytes") != size:
            err("%s bytes mismatch for %s: recorded %r, actual %d" % (sw, p, s.get("bytes"), size))

if "dblp" not in datasets or datasets.get("dblp", {}).get("required") is not True:
    err("datasets.dblp must exist with required: true")
if required_enrichment < 3:
    err("at least three required enrichment datasets are needed, found %d" % required_enrichment)
for key in REQUIRED_ENRICHMENT:
    d = datasets.get(key)
    if not isinstance(d, dict) or d.get("required") is not True:
        err("datasets.%s must exist with required: true (human rulings 3 to 5)" % key)

# Excluded datasets (ruling 7) must not reappear.
excluded = m.get("excluded_datasets") or []
if not isinstance(excluded, list):
    err("excluded_datasets must be a list")
    excluded = []
for i, x in enumerate(excluded):
    xw = "excluded_datasets[%d]" % i
    if not isinstance(x, dict) or not nonempty(x.get("key")) or not nonempty(x.get("reference")):
        err("%s needs key and reference" % xw)
        continue
    if x["key"] in datasets:
        err("datasets.%s is excluded by %s and must not have a manifest entry" % (x["key"], x["reference"]))
    if os.path.exists(os.path.join(root, "datasets", "scripts", "fetch-%s.sh" % x["key"].replace("_", "-"))):
        err("excluded dataset %s still has a fetch script" % x["key"])

# API-only datasets (rulings 3 and 4): no full or bulk download path, and secret
# references are placeholders, never values or real ARNs.
REAL_ARN = re.compile(r"arn:aws[a-z-]*:secretsmanager:[a-z0-9-]+:\d{12}:secret:")
for key in API_ONLY:
    d = datasets.get(key)
    if not isinstance(d, dict):
        continue
    acc = d.get("access")
    if not isinstance(acc, dict) or acc.get("method") not in ("api", "rest-api"):
        err("datasets.%s.access.method must be api or rest-api (API-only by human ruling)" % key)
        continue
    full = as_text((d.get("retrieval") or {}).get("full_command", ""))
    if not full.startswith("Not supported"):
        err("datasets.%s.retrieval.full_command must start with 'Not supported' (no full or bulk download)" % key)
    for u in (d.get("official_source") or {}).get("download_urls") or []:
        if not as_text(u).startswith("https://api."):
            err("datasets.%s.official_source.download_urls has a non-API download URL: %s" % (key, u))
    ak = acc.get("api_key")
    if isinstance(ak, dict):
        for forbidden in ("value", "key", "secret", "token"):
            if forbidden in ak:
                err("datasets.%s.access.api_key.%s must not exist: record a reference, never a value" % (key, forbidden))
        ref = as_text(ak.get("secret_ref", ""))
        if not ref or REAL_ARN.search(ref) or ("<" not in ref and ref.startswith("arn:")):
            err("datasets.%s.access.api_key.secret_ref must be a documented placeholder or config key name, not a real ARN" % key)
        if not nonempty(ak.get("local_env_var")):
            err("datasets.%s.access.api_key.local_env_var must name the environment variable" % key)

# Abstract policy (ruling 6) must be recorded where it applies.
for key, policy in ABSTRACT_POLICY.items():
    ab = (datasets.get(key) or {}).get("abstracts")
    if not isinstance(ab, dict) or ab.get("policy") != policy:
        err("datasets.%s.abstracts.policy must be %r (ruling 6)" % (key, policy))

# ORCID ingestion drops (rulings-03 ruling 5; rulings-04 rulings 2 and 3). Every required
# drop is listed with its namespace URI, and institution location is never dropped.
ORCID_NS = "http://www.orcid.org/ns/"
REQUIRED_ORCID_DROPS = {
    ("email:emails", ORCID_NS + "email"),
    ("address:addresses", ORCID_NS + "address"),
    ("history:verified-email", ORCID_NS + "history"),
    ("history:verified-primary-email", ORCID_NS + "history"),
}
KEPT_ORCID = ("common:address", ORCID_NS + "common")
drops = (datasets.get("orcid") or {}).get("ingestion_drops")
if not isinstance(drops, dict) or not isinstance(drops.get("elements"), list):
    err("datasets.orcid.ingestion_drops.elements must be a list")
else:
    listed = set()
    for i, e in enumerate(drops["elements"]):
        ew = "datasets.orcid.ingestion_drops.elements[%d]" % i
        if not isinstance(e, dict) or not all(nonempty(e.get(k)) for k in ("element", "namespace", "location", "reference")):
            err("%s needs element, namespace, location, and reference" % ew)
            continue
        if not as_text(e["namespace"]).startswith(ORCID_NS):
            err("%s.namespace must be an ORCID namespace URI (%s...)" % (ew, ORCID_NS))
        listed.add((e["element"], e["namespace"]))
    for el, ns in sorted(REQUIRED_ORCID_DROPS - listed):
        err("datasets.orcid.ingestion_drops is missing %s (%s)" % (el, ns))
    if KEPT_ORCID in listed:
        err("datasets.orcid.ingestion_drops must not drop %s (%s): institution location is kept (rulings-04 ruling 2)" % KEPT_ORCID)
    kept = drops.get("kept")
    if not isinstance(kept, list) or not any(
            isinstance(k, dict) and (k.get("element"), k.get("namespace")) == KEPT_ORCID and nonempty(k.get("reference"))
            for k in kept):
        err("datasets.orcid.ingestion_drops.kept must record %s (%s) with a reference (rulings-04 ruling 2)" % KEPT_ORCID)

# Open questions and deferred items: well formed, with unique ids.
seen_ids = set()
for section, fields in (("unresolved_questions", ("id", "question")),
                        ("deferred", ("id", "item", "deferred_to", "reference"))):
    items = m.get(section)
    if items is None:
        items = []
    if not isinstance(items, list):
        err("%s must be a list" % section)
        continue
    for i, q in enumerate(items):
        qw = "%s[%d]" % (section, i)
        if not isinstance(q, dict):
            err("%s must be a mapping" % qw)
            continue
        for f in fields:
            if not nonempty(q.get(f)):
                err("%s.%s is missing or empty" % (qw, f))
        if nonempty(q.get("id")):
            if q["id"] in seen_ids:
                err("%s.id %s is not unique across unresolved_questions and deferred" % (qw, q["id"]))
            seen_ids.add(q["id"])

def abstract_paths(node, path=""):
    """Paths of non-null fields whose name contains 'abstract'."""
    found = []
    if isinstance(node, dict):
        for k, v in node.items():
            p = path + "/" + k
            if "abstract" in k.lower() and v not in (None, "", [], {}):
                found.append(p)
            found.extend(abstract_paths(v, p))
    elif isinstance(node, list):
        for i, v in enumerate(node):
            found.extend(abstract_paths(v, "%s[%d]" % (path, i)))
    return found

# Unrecorded files, budget, and sample content rules.
samples_dir = os.path.join(root, "datasets", "samples")
total = 0
for dirpath, dirnames, filenames in os.walk(samples_dir):
    for fn in filenames:
        full = os.path.normpath(os.path.join(dirpath, fn))
        if fn == ".gitkeep":
            continue
        total += os.path.getsize(full)
        rel = os.path.relpath(full, root)
        if full not in recorded_samples:
            err("unrecorded file under datasets/samples: %s" % rel)
        raw = open(full, "rb").read()
        text = raw.decode("utf-8", errors="replace")
        # Ruling 8: no email addresses or other contact details in samples.
        hit = EMAIL.search(text)
        if hit:
            err("email address in sample %s (ruling 8): %s" % (rel, hit.group(0)))
        # Ruling 6: no abstracts in repository samples.
        if fn.endswith(".jsonl"):
            for n, line in enumerate(text.splitlines(), 1):
                if not line.strip():
                    continue
                try:
                    rec = json.loads(line)
                except ValueError as e:
                    err("sample %s line %d is not JSON: %s" % (rel, n, e))
                    continue
                for path in abstract_paths(rec):
                    err("abstract in sample %s line %d at %s (ruling 6)" % (rel, n, path))
if total > budget:
    err("samples total %d bytes exceeds sample_budget_bytes %d" % (total, budget))

# Cross-dataset links.
def orcid_ok(v):
    digits = v.replace("-", "")
    if not re.match(r"^\d{15}[\dX]$", digits):
        return False
    t = 0
    for c in digits[:-1]:
        t = (t + int(c)) * 2
    r = (12 - t % 11) % 11
    return ("X" if r == 10 else str(r)) == digits[-1]

links = m.get("sample_links")
if not isinstance(links, list) or not links:
    err("sample_links must be a non-empty list")
    links = []
for i, l in enumerate(links):
    lw = "sample_links[%d]" % i
    if not isinstance(l, dict):
        err("%s must be a mapping" % lw)
        continue
    kind, value, files = l.get("kind"), l.get("value"), l.get("appears_in")
    if kind not in ("doi", "orcid", "openalex_id", "dblp_key"):
        err("%s.kind must be doi, orcid, openalex_id, or dblp_key" % lw)
    if not isinstance(value, str) or not value:
        err("%s.value is missing" % lw)
        continue
    if kind == "orcid":
        expect = l.get("expect_valid_checksum", True)
        if orcid_ok(value) != expect:
            err("%s ORCID %s checksum validity is %s, expected %s" % (lw, value, orcid_ok(value), expect))
    if not isinstance(files, list) or not files:
        err("%s.appears_in must list sample paths" % lw)
        continue
    for p in files:
        full = os.path.join(root, p)
        if not os.path.isfile(full):
            err("%s.appears_in %s does not exist" % (lw, p))
            continue
        text = open(full, "rb").read().decode("latin-1" if p.endswith(".xml") else "utf-8", errors="replace")
        if value.lower() not in text.lower():
            err("%s value %s not found in %s" % (lw, value, p))

if errors:
    print("INVALID: %d problem(s)" % len(errors))
    for e in errors:
        print("  - " + e)
    sys.exit(1)
print("OK: %d datasets, %d samples, %d bytes of samples, %d sample links" % (
    len(datasets), len(recorded_samples), total, len(links)))
PY
