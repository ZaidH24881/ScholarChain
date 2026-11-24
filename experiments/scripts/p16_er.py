#!/usr/bin/env python3
"""Phase 16 group 1: entity-resolution evaluation on human labels (P16-R1 P0-b, P16-R2).

Owner: experiment-engineer. Run only by the human, from the repository root. Python 3.9 or newer,
standard library only, no network, no LLM, no clock.

  python3 -I experiments/scripts/p16_er.py --self-test
  python3 -I experiments/scripts/p16_er.py join --label <utc-label>
  python3 -I experiments/scripts/p16_er.py derive --label <utc-label> [--out experiments/results]

join    reads the frozen labels, queue, sampling design and the two exported decision sets, and
        writes experiments/p16-er/raw/<utc-label>/ (refuses an existing directory).
derive  reads only that raw directory (checked against its SHA256SUMS) and writes p16-er-*.csv.
        It refuses (exit 4) a freeze manifest other than the one recorded in run.json, and it refuses to replace a derived file whose content differs.

Labels: review-queue-v4.labeling.tsv holds the human labels after the five corrections of
2026-11-17. The "before" labels are rebuilt by undoing the rows of label-corrections.md. No
adjudicator output is ever used as a label. `unsure` and unlabelled rows are counted, not scored.

Policies: er-v3 and er-v4 are the exported decisions, both with reused adjudication v2. The
"-noadj" variants put every LLM_ADJUDICATED row back to UNRESOLVED on PROBABILISTIC, which is what
those rows are before adjudication (EvaluateGoldMain's mapping, read backwards).

Definitions (as in Evaluation.scala): TP = ACCEPTED and same; FP = ACCEPTED and different;
TN = REJECTED and different; FN = REJECTED and same. precision = TP/(TP+FP). recall = TP/all same,
so a `same` pair left UNRESOLVED or CONFLICT lowers recall. coverage = (ACCEPTED or REJECTED)/n.
unresolved_rate = UNRESOLVED/n. NO_DECISION is a queue pair absent from an export; it is undecided.

Weights: available / decided-in-split of the stratum, from the queue provenance. Strata with no
decided row in a split are excluded from that split's weighted figures and are listed.

Bootstrap: 1000 resamples of the decided pairs of a split, percentile 95% CI. Unweighted: simple
resampling of the split. Weighted: resampling within each stratum. Groups are then read from the
same resamples, so the er-v4 minus er-v3 differences are paired. Resamples with a zero denominator
are dropped and counted. A stratum with one decided row adds no resampling variance, and a
metric with no observed error has a zero-width bootstrap interval: the Wilson interval
(unweighted proportions) is given beside it.

Exit codes: 0 ok; 1 self-test failure; 2 usage; 4 freeze check failed; 5 bad or existing data.
"""

import argparse
import csv
import hashlib
import io
import json
import math
import os
import random
import re
import sys

SEED = 20261124
RESAMPLES = 1000
MANIFEST = "experiments/evaluation/p16-evaluation.json"
GOLD = "modules/entity-resolution/gold/"
QUEUE = GOLD + "review-queue-v4.tsv"
LABELS = GOLD + "review-queue-v4.labeling.tsv"
DESIGN = GOLD + "review-queue-v4.provenance.json"
CORRECTIONS = "docs/agent-runs/phase-05/label-corrections.md"
EXPORTS = {
    "er-v3": "target/er-decisions/slice-er-v3-adjv2",
    "er-v4": "target/er-decisions/exp-a-er-v4-adjv2",
}
PARTS = {
    "AUTHOR_MENTION": "researcher-decisions/part-00000.jsonl",
    "WORK": "work-decisions/part-00000.jsonl",
}
RAW_ROOT = "experiments/p16-er/raw"
PATHS = ["EXACT_ID", "PROBABILISTIC", "LLM_ADJUDICATED", "DETERMINISTIC_BIBLIOGRAPHIC"]
OUTCOMES = ["ACCEPTED", "REJECTED", "UNRESOLVED", "CONFLICT", "NO_DECISION"]
ENTITIES = ["AUTHOR_MENTION", "WORK"]
POLICIES = ["er-v3", "er-v3-noadj", "er-v4", "er-v4-noadj"]
SPLITS = ["test", "calibration"]
LABEL_SETS = ["after", "before"]
METRICS = ["precision", "recall", "f1", "coverage", "unresolved_rate"]
LABEL_RE = re.compile(r"^[0-9]{8}t[0-9]{6}z$")
SUFFIX_RE = re.compile(r" [0-9]{4}$")

# Phase 5 references, test split, corrected labels. Sources:
# docs/agent-runs/phase-05/work-order-47-run1-er-v3-with-adjudication-v2.txt (er-v3) and
# docs/agent-runs/phase-11/work-order-28-report.md (er-v4, PROBABILISTIC without adjudication).
# (policy, basis, entity, path, field, value, printed decimals)
REFERENCES = [
    (p, b, e, m, f, v, 4 if f in METRICS else (2 if b == "weighted" else 0))
    for p, b, e, m, fields in [
        ("er-v3", "unweighted", "AUTHOR_MENTION", "ALL",
         {"n": 85, "tp": 29, "fp": 0, "tn": 30, "fn": 2, "precision": 1.0, "recall": 0.5686,
          "f1": 0.7250, "coverage": 0.7176}),
        ("er-v3", "unweighted", "AUTHOR_MENTION", "EXACT_ID",
         {"n": 16, "tp": 8, "fp": 0, "tn": 7, "fn": 1, "recall": 0.8889}),
        ("er-v3", "unweighted", "AUTHOR_MENTION", "DETERMINISTIC_BIBLIOGRAPHIC",
         {"n": 4, "tp": 0, "fp": 0, "tn": 4, "fn": 0}),
        ("er-v3", "unweighted", "AUTHOR_MENTION", "PROBABILISTIC",
         {"n": 50, "tp": 14, "fp": 0, "tn": 19, "fn": 1, "recall": 0.5, "coverage": 0.68}),
        ("er-v3", "unweighted", "AUTHOR_MENTION", "LLM_ADJUDICATED",
         {"n": 15, "tp": 7, "fp": 0, "tn": 0, "fn": 0, "recall": 0.5, "coverage": 0.4667}),
        ("er-v3", "unweighted", "WORK", "ALL",
         {"n": 1, "tp": 0, "fp": 0, "tn": 1, "fn": 0}),
        ("er-v3-noadj", "unweighted", "AUTHOR_MENTION", "ALL",
         {"n": 85, "tp": 22, "fp": 0, "tn": 30, "fn": 2, "recall": 0.4314, "f1": 0.6027,
          "coverage": 0.6353}),
        ("er-v3-noadj", "unweighted", "AUTHOR_MENTION", "PROBABILISTIC",
         {"n": 65, "tp": 14, "fp": 0, "tn": 19, "fn": 1, "recall": 0.3333, "coverage": 0.5231}),
        ("er-v3", "weighted", "AUTHOR_MENTION", "ALL",
         {"tp": 20310.35, "tn": 58957.60, "fn": 5439.63, "precision": 1.0, "recall": 0.4902,
          "f1": 0.6579, "coverage": 0.8232}),
        ("er-v3-noadj", "weighted", "AUTHOR_MENTION", "ALL",
         {"tp": 13031.14, "recall": 0.3145, "f1": 0.4785, "coverage": 0.7525}),
        ("er-v3-noadj", "weighted", "AUTHOR_MENTION", "PROBABILISTIC",
         {"tp": 7834.14, "recall": 0.2162, "f1": 0.3556, "coverage": 0.7325}),
        ("er-v4-noadj", "weighted", "AUTHOR_MENTION", "PROBABILISTIC",
         {"tp": 7798.14, "recall": 0.2152, "f1": 0.3542}),
    ]
    for f, v in fields.items()
]

# Cited statements, not computed here.
STATEMENTS = [
    "Labels: one human label per queue row, no second annotator, so no agreement rate exists.",
    "Labels: the human-only claim is in LABELING-GUIDE.md; this script cannot check it.",
    "Corrections: all five came from the seven test-split false negatives of the first evaluation "
    "(phase-05/work-order-32-report.md). An agent named them as possible label errors and the "
    "human decided. Only rows where the policy disagreed with the label were re-examined, so the "
    "corrected labels favour the policy; before and after are both reported.",
    "Corrections: the same report names a fifth decided same-work row labelled same, in "
    "calibration; it was not corrected.",
    "Design: the queue is a stratified sample of er-v2 candidates of run-725dd1e5... with unequal "
    "rates. Unweighted figures describe the queue mix only. Weighted figures assume unlabelled "
    "and unsure rows are missing at random within stratum and split.",
    "Scope: recall is over blocked candidate pairs. Pairs that blocking never proposed are unseen.",
    "Leakage: labels partly relied on DBLP disambiguation (human, phase-05/rulings-21). er-v3 and "
    "er-v4 drop the homonym rules and features, but the labels still carry the dependence.",
    "Test split: it was scored several times in Phase 5 (er-v2, v1 and v2 adjudication, ablation, "
    "er-v3) and once for er-v4, and er-v3 was adopted after those results. It is not untouched.",
    "Adjudication: er-v3 and er-v4 reuse 61 er-v2-scope decisions, queue rows only. Slice-wide, "
    "almost all LLM-eligible pairs have no decision and stay UNRESOLVED.",
    "Work pairs: decided work labels are almost absent, so work matching is not evaluated.",
    "Variability: single run of each policy; intervals cover pair sampling only, not labelling "
    "error or LLM variation.",
]


class Fail(Exception):
    def __init__(self, code, msg):
        super().__init__(msg)
        self.code = code


def step(msg):
    print("STEP " + msg, flush=True)


def sha_bytes(b):
    return hashlib.sha256(b).hexdigest()


def sha_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            h.update(block)
    return h.hexdigest()


# ---------------------------------------------------------------- freeze check

def dir_digest(path):
    """sha256 over the sorted, newline-terminated "sha256  relative-path" lines of a directory.

    Paths are relative to the directory; .DS_Store is ignored.
    """
    lines = []
    for base, _, names in os.walk(path):
        for n in names:
            if n != ".DS_Store":
                full = os.path.join(base, n)
                lines.append("%s  %s\n" % (sha_file(full), os.path.relpath(full, path)))
    return sha_bytes("".join(sorted(lines)).encode())


def load_manifest():
    if not os.path.isfile(MANIFEST):
        raise Fail(4, "freeze manifest missing: " + MANIFEST)
    with open(MANIFEST, encoding="utf-8") as f:
        doc = json.load(f)
    print("INPUT %s sha256=%s" % (MANIFEST, sha_file(MANIFEST)))
    rows = doc.get("files") if isinstance(doc, dict) else None
    if not isinstance(rows, list):
        raise Fail(4, "freeze manifest has no files list")
    out = {}
    for r in rows:
        p = str(r.get("path", "")).rstrip("/")
        if p in out:
            raise Fail(4, "freeze manifest lists %s twice" % p)
        out[p] = str(r.get("sha256", "")).replace("sha256:", "")
    return out


def check_inputs(paths):
    listed = load_manifest()
    done = {}
    for p in paths:
        if not os.path.isfile(p):
            raise Fail(4, "input missing: " + p)
        digest = sha_file(p)
        print("INPUT %s sha256=%s" % (p, digest))
        if p in listed:
            if listed[p] != digest:
                raise Fail(4, "sha256 differs from the freeze manifest: " + p)
            continue
        parent = os.path.dirname(p)
        while parent and parent not in listed:
            parent = os.path.dirname(parent)
        if not parent:
            raise Fail(4, "input is not listed in the freeze manifest: " + p)
        if parent not in done:
            done[parent] = listed[parent] == dir_digest(parent)
        if not done[parent]:
            raise Fail(4, "directory digest differs from the freeze manifest: " + parent)
        print("INPUT_DIR %s matches the freeze manifest" % parent)


# ---------------------------------------------------------------- reading

def id_hash(domain, *parts):
    """StableHash.idHash of modules/core."""
    seq = [domain] + list(parts)
    buf = ("%d#" % len(seq)).encode()
    for s in seq:
        b = s.encode("utf-8")
        buf += ("%d:" % len(b)).encode() + b
    return sha_bytes(buf)[:32]


def pair_id(entity, a, b):
    lo, hi = (a, b) if a <= b else (b, a)
    return "erp:" + id_hash("scholarchain/er/pair/v1", entity, lo, hi)


def split_of(pid):
    h = id_hash("scholarchain/er/split/v1", pid)
    return "calibration" if int(h[-1], 16) % 2 == 0 else "test"


def read_tsv(path):
    with open(path, encoding="utf-8", newline="") as f:
        lines = [x for x in f.read().split("\n") if x]
    head = lines[0].split("\t")
    rows = []
    for i, x in enumerate(lines[1:]):
        cells = x.split("\t")
        if len(cells) > len(head):
            raise Fail(5, "%s row %d has %d cells" % (path, i + 2, len(cells)))
        cells += [""] * (len(head) - len(cells))
        rows.append({k: v.strip() for k, v in zip(head, cells)})
    return rows


def parse_corrections(text):
    out = {}
    for line in text.split("\n"):
        cells = [c.strip() for c in line.strip().strip("|").split("|")]
        if len(cells) >= 4 and cells[1].startswith("erp:"):
            if cells[1] in out:
                raise Fail(5, "correction listed twice: " + cells[1])
            out[cells[1]] = (cells[2], cells[3])
    return out


def load_decisions(root, policy, wanted):
    """wanted: {(entity, frozenset(ids)): pair_id}. Returns {pair_id: (outcome, path, score)}."""
    found = {}
    for entity in ENTITIES:
        lines = 0
        with open(os.path.join(root, PARTS[entity]), encoding="utf-8") as f:
            for line in f:
                if not line.strip():
                    continue
                lines += 1
                d = json.loads(line)
                pid = wanted.get((entity, frozenset((d["sourceId"], d["targetId"]))))
                if pid is None:
                    continue
                if pid in found:
                    raise Fail(5, "%s: two decisions for %s" % (policy, pid))
                got = d["provenance"]["policyVersion"]
                if got != policy:
                    raise Fail(5, "%s: decision of policy %s for %s" % (policy, got, pid))
                paths = [c[len("MATCH_PATH_"):] for c in d["reasonCodes"]
                         if c.startswith("MATCH_PATH_")]
                if len(paths) != 1 or paths[0] not in PATHS or d["decision"] not in OUTCOMES:
                    raise Fail(5, "%s: unreadable decision for %s" % (policy, pid))
                found[pid] = (d["decision"], paths[0], d["features"].get("policy.score"))
        print("READ policy=%s entity=%s decisions=%d" % (policy, entity, lines))
    return found


# ---------------------------------------------------------------- output

def csv_bytes(header, rows):
    buf = io.StringIO()
    w = csv.writer(buf, lineterminator="\n")
    w.writerow(header)
    w.writerows(rows)
    return buf.getvalue().encode("utf-8")


def write_new(path, data):
    with open(path, "xb") as f:
        f.write(data)
    print("OUTPUT %s sha256=%s" % (path, sha_bytes(data)))


PAIR_HEADER = ["pair_id", "split", "stratum", "entity", "left_record", "right_record",
               "name_suffix", "label_before", "label_after"]
for _p in ("er-v3", "er-v4"):
    PAIR_HEADER += [_p + "_outcome", _p + "_path", _p + "_score"]


def suffix_class(a, b):
    n = int(bool(SUFFIX_RE.search(a))) + int(bool(SUFFIX_RE.search(b)))
    return ("none", "one", "both")[n]


def cmd_join(label):
    files = [QUEUE, LABELS, DESIGN, CORRECTIONS]
    files += [os.path.join(r, PARTS[e]) for r in EXPORTS.values() for e in ENTITIES]
    out = os.path.join(RAW_ROOT, label)
    if os.path.exists(out):
        raise Fail(5, "raw directory exists, refusing: " + out)
    step("freeze-check")
    check_inputs(files)

    step("read-labels")
    queue = read_tsv(QUEUE)
    labels = {}
    for r in read_tsv(LABELS):
        if r["pair_id"] in labels:
            raise Fail(5, "duplicate label row " + r["pair_id"])
        if r["label"] not in ("", "same", "different", "unsure"):
            raise Fail(5, "unknown label on " + r["pair_id"])
        labels[r["pair_id"]] = r["label"]
    if len({r["pair_id"] for r in queue}) != len(queue) or {r["pair_id"] for r in queue} != set(labels):
        raise Fail(5, "queue and labelling copy hold different pair IDs")
    with open(CORRECTIONS, encoding="utf-8") as f:
        corr = parse_corrections(f.read())
    if len(corr) != 5:
        raise Fail(5, "expected 5 corrections, found %d" % len(corr))
    for pid, (old, new) in sorted(corr.items()):
        if labels.get(pid) != new:
            raise Fail(5, "committed label of %s is not the corrected one (%s)" % (pid, new))
        print("CORRECTION %s %s->%s" % (pid, old, new))
    with open(DESIGN, encoding="utf-8") as f:
        design = json.load(f)["strata"]
    wanted = {}
    for r in queue:
        pid = pair_id(r["entity_type"], r["left_id"], r["right_id"])
        if pid != r["pair_id"] or split_of(pid) != r["split"]:
            raise Fail(5, "pair ID or split does not recompute: " + r["pair_id"])
        wanted[(r["entity_type"], frozenset((r["left_id"], r["right_id"])))] = pid
    if len(wanted) != len(queue):
        raise Fail(5, "two queue rows hold the same records")
    for s in design:
        for sp in SPLITS:
            n = sum(1 for r in queue if r["stratum"] == s["stratum"] and r["split"] == sp)
            if n != s[sp]:
                raise Fail(5, "design counts differ for " + s["stratum"])
    if {r["stratum"] for r in queue} - {s["stratum"] for s in design}:
        raise Fail(5, "queue stratum outside the design")

    step("read-decisions")
    dec = {p: load_decisions(root, p, wanted) for p, root in EXPORTS.items()}
    rows = []
    for r in sorted(queue, key=lambda r: r["pair_id"]):
        pid = r["pair_id"]
        after = labels[pid]
        before = corr[pid][0] if pid in corr else after
        row = [pid, r["split"], r["stratum"], r["entity_type"], r["left_source_record_id"],
               r["right_source_record_id"], suffix_class(r["left_name"], r["right_name"]),
               before, after]
        for p in ("er-v3", "er-v4"):
            o, m, s = dec[p].get(pid, ("NO_DECISION", "", None))
            row += [o, m, "" if s is None else repr(s)]
        rows.append(row)
    for p in ("er-v3", "er-v4"):
        print("MISSING policy=%s queue_pairs_without_decision=%d" % (p, len(queue) - len(dec[p])))

    step("write-raw")
    strata = [[s["stratum"], s["entityType"], s["available"], s["selected"], s["calibration"],
               s["test"]] for s in sorted(design, key=lambda s: s["stratum"])]
    data = {
        "pairs.csv": csv_bytes(PAIR_HEADER, rows),
        "strata.csv": csv_bytes(["stratum", "entity", "available", "selected", "calibration",
                                 "test"], strata),
        "run.json": (json.dumps({
            "schema_version": "p16-er-raw/1", "label": label, "seed": SEED,
            "resamples": RESAMPLES, "manifest_sha256": sha_file(MANIFEST),
            "script_sha256": sha_file(os.path.abspath(__file__)),
            "inputs": {p: sha_file(p) for p in sorted(files)},
            "repeats": "single run", "statements": STATEMENTS,
        }, indent=2, sort_keys=True) + "\n").encode("utf-8"),
    }
    os.makedirs(out)
    for name in sorted(data):
        write_new(os.path.join(out, name), data[name])
    sums = "".join("%s  %s\n" % (sha_bytes(data[n]), n) for n in sorted(data))
    write_new(os.path.join(out, "SHA256SUMS"), sums.encode())
    step("join-done rows=%d single run" % len(rows))


# ---------------------------------------------------------------- metrics

def predict(row, policy):
    base = policy[:5]
    o, m = row[base + "_outcome"], row[base + "_path"]
    if policy.endswith("-noadj") and m == "LLM_ADJUDICATED":
        return "UNRESOLVED", "PROBABILISTIC"
    return o, m


def code_of(outcome, label):
    """tp, fp, tn, fn, or the undecided outcome with the label."""
    if outcome == "ACCEPTED":
        return "tp" if label == "same" else "fp"
    if outcome == "REJECTED":
        return "fn" if label == "same" else "tn"
    return ("u_" if outcome == "UNRESOLVED" else "o_") + label


CODES = ["tp", "fp", "tn", "fn", "u_same", "u_different", "o_same", "o_different"]


def ratio(a, b):
    return None if b == 0 else a / b


def measures(c):
    """Metrics of a {code: weight} count (None when the denominator is 0)."""
    n = sum(c[k] for k in CODES)
    same = c["tp"] + c["fn"] + c["u_same"] + c["o_same"]
    p = ratio(c["tp"], c["tp"] + c["fp"])
    r = ratio(c["tp"], same)
    f1 = None if p is None or r is None or p + r == 0 else 2 * p * r / (p + r)
    return {"precision": p, "recall": r, "f1": f1,
            "coverage": ratio(c["tp"] + c["fp"] + c["tn"] + c["fn"], n),
            "unresolved_rate": ratio(c["u_same"] + c["u_different"], n)}


def counts(items, mult=None):
    """items: [(row index, code, weight)]; mult: resample multiplicity per row index."""
    c = dict.fromkeys(CODES, 0)
    for i, code, w in items:
        c[code] += w if mult is None else w * mult[i]
    return c


def resamples(rows, scheme, split):
    """RESAMPLES multiplicity vectors over rows (the decided rows of one split, by pair_id)."""
    rng = random.Random("%d|%s|%s" % (SEED, scheme, split))
    groups = {}
    for i, r in enumerate(rows):
        groups.setdefault(r["stratum"] if scheme == "weighted" else "", []).append(i)
    out = []
    for _ in range(RESAMPLES):
        m = [0] * len(rows)
        for k in sorted(groups):
            g = groups[k]
            for _ in g:
                m[g[rng.randrange(len(g))]] += 1
        out.append(m)
    return out


def percentile_ci(vals):
    """(lo, hi, dropped): nearest-rank 2.5 and 97.5 percentiles of the defined values."""
    ok = sorted(v for v in vals if v is not None)
    if not ok:
        return None, None, len(vals)
    lo = ok[max(0, math.ceil(0.025 * len(ok)) - 1)]
    hi = ok[max(0, math.ceil(0.975 * len(ok)) - 1)]
    return lo, hi, len(vals) - len(ok)


def wilson(k, n):
    if n == 0:
        return None, None
    z = 1.959963984540054
    p = k / n
    d = 1 + z * z / n
    mid = (p + z * z / (2 * n)) / d
    half = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / d
    return max(0.0, mid - half), min(1.0, mid + half)


def fr(v):
    return "n/a" if v is None else "%.4f" % v


def fc(v, basis):
    return "%d" % v if basis == "unweighted" else "%.2f" % v


def check_same_manifest(run, current):
    """The raw data must come from the current freeze manifest; else exit 4."""
    recorded = run.get("manifest_sha256")
    if not recorded or recorded != current:
        raise Fail(4, "freeze manifest sha256 %s differs from the raw run.json value %s"
                   % (current, recorded))


def read_raw(label):
    root = os.path.join(RAW_ROOT, label)
    with open(os.path.join(root, "SHA256SUMS"), encoding="utf-8") as f:
        sums = dict(reversed(x.split("  ", 1)) for x in f.read().split("\n") if x)
    for name in ("pairs.csv", "run.json", "strata.csv"):
        path = os.path.join(root, name)
        digest = sha_file(path)
        print("INPUT %s sha256=%s" % (path, digest))
        if sums.get(name) != digest:
            raise Fail(5, "raw file differs from SHA256SUMS: " + path)
    with open(os.path.join(root, "run.json"), encoding="utf-8") as f:
        check_same_manifest(json.load(f), sha_file(MANIFEST))

    def table(name):
        with open(os.path.join(root, name), encoding="utf-8", newline="") as f:
            return list(csv.DictReader(f))

    return table("pairs.csv"), table("strata.csv")


def coverage_rows(pairs, strata):
    """Label coverage per split and stratum, with the weight of a decided row ('after' labels)."""
    out = []
    for sp in SPLITS:
        for s in strata:
            g = [r for r in pairs if r["split"] == sp and r["stratum"] == s["stratum"]]
            c = {k: sum(1 for r in g if r["label_after"] == k)
                 for k in ("same", "different", "unsure", "")}
            dec = c["same"] + c["different"]
            avail = int(s["available"])
            w = None if dec == 0 else avail / dec
            note = "absent: excluded from the weighted figures" if avail and not dec else ""
            out.append([sp, s["stratum"], s["entity"], avail, len(g), c["same"], c["different"],
                        c["unsure"], c[""], dec, "n/a" if w is None else "%.4f" % w, note])
    return out


def evaluate(pairs, strata):
    """All derived tables, as {file name: (header, rows)}."""
    avail = {s["stratum"]: int(s["available"]) for s in strata}
    metrics, confusion, errors, diffs, suffix = [], [], [], [], []
    point = {}
    for sp in SPLITS:
        in_split = sorted((r for r in pairs if r["split"] == sp), key=lambda r: r["pair_id"])
        rows = [r for r in in_split if r["label_after"] in ("same", "different")]
        if any(r["label_before"] not in ("same", "different") for r in rows):
            raise Fail(5, "a correction changed which rows are decided")
        decided = {}
        for r in rows:
            decided[r["stratum"]] = decided.get(r["stratum"], 0) + 1
        boot = {b: resamples(rows, b, sp) for b in ("unweighted", "weighted")}
        for ls in LABEL_SETS:
            for basis in ("unweighted", "weighted"):
                for ent in ["ALL"] + ENTITIES:
                    for path in ["ALL"] + PATHS:
                        vals = {}
                        for pol in POLICIES:
                            items = []
                            for i, r in enumerate(rows):
                                o, m = predict(r, pol)
                                if ent not in ("ALL", r["entity"]) or path not in ("ALL", m):
                                    continue
                                w = (1 if basis == "unweighted"
                                     else avail[r["stratum"]] / decided[r["stratum"]])
                                items.append((i, code_of(o, r["label_" + ls]), w))
                            c = counts(items)
                            m0 = measures(c)
                            sims = [measures(counts(items, mult)) for mult in boot[basis]] \
                                if items else []
                            vals[pol] = (m0, sims)
                            key = (sp, ls, pol, basis, ent, path)
                            point[key] = dict(m0, n=sum(c.values()), **c)
                            unsure = sum(1 for r in in_split if r["label_after"] == "unsure"
                                         and ent in ("ALL", r["entity"])
                                         and path in ("ALL", predict(r, pol)[1]))
                            den = {"precision": c["tp"] + c["fp"],
                                   "recall": c["tp"] + c["fn"] + c["u_same"] + c["o_same"],
                                   "f1": None, "coverage": sum(c.values()),
                                   "unresolved_rate": sum(c.values())}
                            num = {"precision": c["tp"], "recall": c["tp"],
                                   "coverage": c["tp"] + c["fp"] + c["tn"] + c["fn"],
                                   "unresolved_rate": c["u_same"] + c["u_different"]}
                            base = list(key) + [len(items), unsure] + \
                                [fc(c[k], basis) for k in CODES]
                            for name in METRICS:
                                lo, hi, drop = percentile_ci([s[name] for s in sims])
                                wl, wh = (wilson(num[name], den[name])
                                          if basis == "unweighted" and name != "f1"
                                          else (None, None))
                                d = "" if den[name] is None else fc(den[name], basis)
                                metrics.append(base + [name, d, fr(m0[name]), fr(lo), fr(hi),
                                                       drop, fr(wl), fr(wh)])
                        if path == "ALL":
                            for name in METRICS:
                                a, b = vals["er-v3"], vals["er-v4"]
                                pa, pb = a[0][name], b[0][name]
                                d0 = None if pa is None or pb is None else pb - pa
                                ds = [None if x[name] is None or y[name] is None
                                      else y[name] - x[name] for x, y in zip(a[1], b[1])]
                                lo, hi, drop = percentile_ci(ds)
                                diffs.append([sp, ls, basis, ent, name, fr(pa), fr(pb), fr(d0),
                                              fr(lo), fr(hi), drop])
            for pol in POLICIES:
                for ent in ["ALL"] + ENTITIES:
                    for path in ["ALL"] + PATHS:
                        for o in OUTCOMES:
                            for lab in ("same", "different", "unsure"):
                                g = [r for r in in_split
                                     if r["label_" + ls] == lab and ent in ("ALL", r["entity"])
                                     and predict(r, pol)[0] == o
                                     and path in ("ALL", predict(r, pol)[1])]
                                w = None if lab == "unsure" else sum(
                                    avail[r["stratum"]] / decided[r["stratum"]] for r in g)
                                confusion.append([sp, ls, pol, ent, path, o, lab, len(g),
                                                  "n/a" if w is None else "%.2f" % w])
                for r in rows:
                    o, m = predict(r, pol)
                    k = code_of(o, r["label_" + ls])
                    if k in ("tp", "tn"):
                        continue
                    kind = {"fp": "FALSE_POSITIVE", "fn": "FALSE_NEGATIVE"}.get(k, "UNDECIDED")
                    errors.append([sp, ls, pol, kind, r["pair_id"], r["entity"], m, o,
                                   r["label_" + ls], r["stratum"], r["left_record"],
                                   r["right_record"], r[pol[:5] + "_score"]])
                for cls in ("none", "one", "both"):
                    c = counts([(0, code_of(predict(r, pol)[0], r["label_" + ls]), 1)
                                for r in rows
                                if r["entity"] == "AUTHOR_MENTION" and r["name_suffix"] == cls])
                    m0 = measures(c)
                    suffix.append([sp, ls, pol, cls, sum(c.values())] + [c[k] for k in CODES]
                                  + [fr(m0[k]) for k in METRICS])

    checks = []
    for pol, basis, ent, path, field, ref, dec in REFERENCES:
        got = point[("test", "after", pol, basis, ent, path)][field]
        ok = got is not None and round(got, dec) == round(ref, dec)
        checks.append([pol, basis, ent, path, field, "%.*f" % (dec, ref),
                       "n/a" if got is None else "%.*f" % (dec, got),
                       "match" if ok else "DIFFERENT"])
    dims = ["split", "labels", "policy", "basis", "entity", "path"]
    return {
        "p16-er-metrics.csv": (dims + ["rows", "unsure_excluded"] + CODES + [
            "metric", "denominator", "value", "boot_lo", "boot_hi", "boot_dropped", "wilson_lo",
            "wilson_hi"], metrics),
        "p16-er-confusion.csv": (["split", "labels", "policy", "entity", "path", "predicted",
                                  "label", "count", "weight"], confusion),
        "p16-er-errors.csv": (["split", "labels", "policy", "kind", "pair_id", "entity", "path",
                               "predicted", "label", "stratum", "left_record", "right_record",
                               "score"], errors),
        "p16-er-policy-diff.csv": (["split", "labels", "basis", "entity", "metric", "er_v3",
                                    "er_v4", "er_v4_minus_er_v3", "boot_lo", "boot_hi",
                                    "boot_dropped"], diffs),
        "p16-er-name-suffix.csv": (["split", "labels", "policy", "dblp_suffix", "n"] + CODES
                                   + METRICS, suffix),
        "p16-er-label-coverage.csv": (["split", "stratum", "entity", "available", "selected",
                                       "same", "different", "unsure", "unlabelled", "decided",
                                       "weight", "note"], coverage_rows(pairs, strata)),
        "p16-er-phase5-check.csv": (["policy", "basis", "entity", "path", "field", "reference",
                                     "computed", "result"], checks),
    }


def cmd_derive(label, out):
    step("freeze-check")
    load_manifest()
    step("read-raw")
    pairs, strata = read_raw(label)
    step("evaluate resamples=%d seed=%d single run" % (RESAMPLES, SEED))
    tables = evaluate(pairs, strata)
    data = {n: csv_bytes(h, r) for n, (h, r) in tables.items()}
    for n in sorted(data):
        path = os.path.join(out, n)
        if os.path.exists(path) and sha_file(path) != sha_bytes(data[n]):
            raise Fail(5, "derived file exists with other content, refusing: " + path)
    step("write-derived")
    os.makedirs(out, exist_ok=True)
    for n in sorted(data):
        path = os.path.join(out, n)
        if os.path.exists(path):
            print("UNCHANGED %s sha256=%s" % (path, sha_bytes(data[n])))
        else:
            write_new(path, data[n])
    for sp in SPLITS:
        for ls in LABEL_SETS:
            g = [r["label_" + ls] for r in pairs if r["split"] == sp]
            print("LABELS split=%s set=%s same=%d different=%d unsure=%d unlabelled=%d" % (
                sp, ls, g.count("same"), g.count("different"), g.count("unsure"), g.count("")))
    head = tables["p16-er-metrics.csv"][1]
    for r in head:
        if r[0] == "test" and r[4] == "AUTHOR_MENTION" and r[5] == "ALL" and r[2] in EXPORTS:
            print("HEADLINE split=test labels=%s policy=%s basis=%s n=%d metric=%s value=%s "
                  "boot95=[%s,%s] wilson95=[%s,%s]" % (
                      r[1], r[2], r[3], r[6], r[16], r[18], r[19], r[20], r[22], r[23]))
    bad = [c for c in tables["p16-er-phase5-check.csv"][1] if c[7] != "match"]
    for c in bad:
        print("PHASE5_DIFFERENCE " + " ".join(c))
    print("PHASE5_CHECK compared=%d different=%d" % (len(REFERENCES), len(bad)))
    for s in STATEMENTS:
        print("STATEMENT " + s)
    step("derive-done single run")


# ---------------------------------------------------------------- self-test

def self_test():
    results = []

    def check(name, got, want):
        results.append(got == want)
        print("SELFTEST %s %s" % (name, "ok" if got == want else "FAIL got=%r want=%r" % (got, want)))

    check("hash-encoding", id_hash("d", "ab"), sha_bytes(b"2#1:d2:ab")[:32])
    check("pair-order", pair_id("WORK", "b", "a"), pair_id("WORK", "a", "b"))
    check("suffix", [suffix_class("A B 0001", "A B 0002"), suffix_class("A B 0001", "A B"),
                     suffix_class("A B", "A B")], ["both", "one", "none"])
    check("corrections", parse_corrections(
        "| date | pair_id | old | new | reason |\n|---|---|---|---|---|\n"
        "| d | erp:1 | same | different | r |\n"), {"erp:1": ("same", "different")})
    # tp 2, fp 1, tn 1, fn 1, unresolved same 1, unresolved different 1, conflict same 1: n 8.
    c = dict(zip(CODES, [2, 1, 1, 1, 1, 1, 1, 0]))
    m = measures(c)
    check("precision", m["precision"], 2 / 3)
    check("recall-counts-undecided", m["recall"], 2 / 5)
    check("f1", round(m["f1"], 10), 0.5)
    check("coverage", m["coverage"], 5 / 8)
    check("unresolved", m["unresolved_rate"], 2 / 8)
    check("zero-denominator", measures(dict.fromkeys(CODES, 0))["precision"], None)
    check("codes", [code_of("ACCEPTED", "same"), code_of("ACCEPTED", "different"),
                    code_of("REJECTED", "different"), code_of("REJECTED", "same"),
                    code_of("UNRESOLVED", "same"), code_of("CONFLICT", "different")],
          ["tp", "fp", "tn", "fn", "u_same", "o_different"])
    check("ci-constant", percentile_ci([1.0] * 10 + [None]), (1.0, 1.0, 1))
    check("ci-ranks", percentile_ci([float(i) for i in range(1, 1001)]), (25.0, 975.0, 0))
    check("ci-empty", percentile_ci([None]), (None, None, 1))
    check("wilson-all", [round(x, 4) for x in wilson(10, 10)], [0.7225, 1.0])
    check("wilson-zero-n", wilson(0, 0), (None, None))

    def manifest_code(run):
        try:
            check_same_manifest(run, "aa")
        except Fail as e:
            return e.code
        return 0

    check("manifest-same", manifest_code({"manifest_sha256": "aa"}), 0)
    check("manifest-changed", manifest_code({"manifest_sha256": "bb"}), 4)
    check("manifest-unrecorded", manifest_code({}), 4)

    # Two strata, one split: S weight 10/2 = 5, T weight 3/1 = 3.
    def row(pid, stratum, label, outcome, path, ent="AUTHOR_MENTION", before=None):
        r = {"pair_id": pid, "split": "test", "stratum": stratum, "entity": ent,
             "left_record": "l", "right_record": "r", "name_suffix": "none",
             "label_before": before or label, "label_after": label}
        for p in ("er-v3", "er-v4"):
            r[p + "_outcome"], r[p + "_path"], r[p + "_score"] = outcome, path, "0.5"
        return r

    pairs = [row("a", "S", "same", "ACCEPTED", "LLM_ADJUDICATED"),
             row("b", "S", "same", "UNRESOLVED", "PROBABILISTIC"),
             row("c", "T", "different", "REJECTED", "EXACT_ID", before="same"),
             row("d", "T", "unsure", "REJECTED", "EXACT_ID")]
    strata = [{"stratum": "S", "entity": "AUTHOR_MENTION", "available": "10"},
              {"stratum": "T", "entity": "AUTHOR_MENTION", "available": "3"},
              {"stratum": "Z", "entity": "WORK", "available": "4"}]
    check("noadj", predict(pairs[0], "er-v3-noadj"), ("UNRESOLVED", "PROBABILISTIC"))
    cov = coverage_rows(pairs, strata)
    check("coverage-weights", [r[10] for r in cov[:3]], ["5.0000", "3.0000", "n/a"])
    check("coverage-absent", cov[2][11] != "", True)
    tables = evaluate(pairs, strata)
    idx = {tuple(r[:6]) + (r[16],): r for r in tables["p16-er-metrics.csv"][1]}

    def val(*key):
        r = idx[key]
        return [r[6], r[17], r[18]]

    t = ("test", "after", "er-v3")
    check("unweighted-recall", val(*t, "unweighted", "ALL", "ALL", "recall"), [3, "2", "0.5000"])
    check("weighted-coverage", val(*t, "weighted", "ALL", "ALL", "coverage"),
          [3, "13.00", "0.6154"])
    check("empty-path-n0", val(*t, "unweighted", "ALL", "DETERMINISTIC_BIBLIOGRAPHIC",
                               "precision"), [0, "0", "n/a"])
    check("before-recall", val("test", "before", "er-v3", "unweighted", "ALL", "ALL", "recall"),
          [3, "3", "0.3333"])
    check("unsure-counted", idx[t + ("unweighted", "ALL", "ALL", "recall")][7], 1)
    kinds = [(r[4], r[3]) for r in tables["p16-er-errors.csv"][1] if tuple(r[:3]) == t]
    check("errors", kinds, [("b", "UNDECIDED")])
    again = evaluate(pairs, strata)
    check("deterministic", again, tables)
    print("SELFTEST passed=%d of %d" % (sum(results), len(results)))
    return 0 if all(results) else 1


def main(argv):
    ap = argparse.ArgumentParser(description="Phase 16 entity-resolution evaluation")
    ap.add_argument("command", nargs="?", choices=["join", "derive"])
    ap.add_argument("--label")
    ap.add_argument("--out", default="experiments/results")
    ap.add_argument("--self-test", action="store_true")
    a = ap.parse_args(argv)
    if a.self_test:
        return self_test()
    if a.command is None or not a.label or not LABEL_RE.match(a.label):
        ap.error("need join or derive, and --label like 20261124t230000z")
    try:
        if a.command == "join":
            cmd_join(a.label)
        else:
            cmd_derive(a.label, a.out)
    except Fail as e:
        print("ERROR exit=%d %s" % (e.code, e), file=sys.stderr)
        return e.code
    except (OSError, KeyError, ValueError) as e:
        print("ERROR exit=5 %s: %s" % (type(e).__name__, e), file=sys.stderr)
        return 5
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
