#!/usr/bin/env python3
"""Phase 16 group 6: rates and counts from the factory ledger. Human-run. Standard library only.

Usage:
  python3 experiments/scripts/p16_factory.py --self-test
  python3 experiments/scripts/p16_factory.py --ledger-dir <raw dir> [--ledger-dir <raw dir> ...] --out-dir <dir>

Combining rule: every ledger*.csv of every directory is one ledger. Item ids must be unique over all
of them. SUPERSEDED names the rows that later rows replace; they leave the counts and are reported.
supplement*.csv values are printed and written apart and never enter the rates.

lower_bound column: work_order accepted and not_accepted: yes (unknown orders may move there);
work_order unknown and listed_apart: no (rows come from the file listing). Every other metric: yes when
a coverage row of that phase (or of a range that contains it) has a state outside NO_GAP_STATES, else no.
A metric and phase without a row is missing data, not zero.

Exit codes: 0 ok, 2 usage or bad ledger, 4 refused (manifest, duplicate ids, existing output).
"""
import argparse
import csv
import glob
import hashlib
import io
import json
import math
import os
import re
import sys
from collections import Counter

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
MANIFEST = os.path.join(ROOT, "experiments", "evaluation", "p16-evaluation.json")
FIELDS = ["metric", "phase", "agent", "item_id", "value", "class", "source", "quote"]
COV_FIELDS = ["phase", "scope", "state", "detail"]
SUP_FIELDS = ["phase", "agent", "old_item_id", "old_value", "evidence_value", "source", "quote"]
METRICS = {
    "work_order", "blocked_on", "violation_caught", "rule12_violation", "reviewer_finding",
    "repair_iteration", "manual_intervention", "prevented_unsafe", "substantial_human_rewrite",
}
WO_VALUES = {"accepted", "not_accepted", "unknown", "listed_apart"}
NO_GAP_STATES = {"read", "caveat", "overlap", "stated", "corrects coverage.csv", "disclosure"}
SEVERITY = {"critical": "blocker", "blocking": "blocker", "blocker": "blocker",
            "major": "major", "minor": "minor"}
# superseded item id -> prefix of the rows that replace it (gap ledger coverage.csv, overlap row)
SUPERSEDED = {"p04-RI-unknown": "g-p04-RI"}
# one row that stands for several refusals, as its quote says
MULTI_REFUSAL = {"p03-VI-08b": 5, "p04-VI-01": 3}
Z = 1.959963984540054


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(65536), b""):
            h.update(block)
    return h.hexdigest()


def wilson(k, n):
    """Wilson 95% interval; None below n = 5 (definition: no interval)."""
    if n < 5:
        return None
    p = k / n
    d = 1 + Z * Z / n
    c = (p + Z * Z / (2 * n)) / d
    w = Z * math.sqrt(p * (1 - p) / n + Z * Z / (4 * n * n)) / d
    return max(0.0, c - w), min(1.0, c + w)


def bad_columns(rows, fields):
    return [i for i, r in enumerate(rows, 1) if None in r or any(r.get(f) is None for f in fields)]


def check_rows(rows):
    errors = ["row %d: wrong column count" % i for i in bad_columns(rows, FIELDS)]
    if errors:
        return errors
    for r in rows:
        if r["metric"] not in METRICS:
            errors.append("%s: unknown metric" % r["item_id"])
        if len(r["quote"]) > 160:
            errors.append("%s: quote over 160 characters" % r["item_id"])
        if r["metric"] == "work_order" and r["value"] not in WO_VALUES:
            errors.append("%s: bad work_order value" % r["item_id"])
        if r["metric"] != "work_order" and r["value"] not in ("1", "unknown"):
            errors.append("%s: bad value" % r["item_id"])
    return errors


def duplicate_ids(rows):
    c = Counter(r.get("item_id") for r in rows)
    return sorted(str(i) for i, n in c.items() if n > 1)


def split_superseded(rows):
    """Remove a superseded row only when a replacing row is present."""
    ids = [r["item_id"] for r in rows]
    gone = {old for old, prefix in SUPERSEDED.items()
            if any(i.startswith(prefix) for i in ids)}
    return ([r for r in rows if r["item_id"] not in gone],
            [r for r in rows if r["item_id"] in gone])


def severity(verbatim):
    """Case-insensitive leading word through SEVERITY; anything else as written."""
    m = re.match(r"[A-Za-z]+", verbatim)
    return SEVERITY.get(m.group(0).lower(), verbatim) if m else verbatim


def phase_matches(cov_phase, phase):
    if "-" in cov_phase:
        lo, hi = cov_phase.split("-", 1)
        return lo <= phase <= hi
    return cov_phase == phase


def gaps(coverage, phase):
    return sum(1 for c in coverage
               if phase_matches(c["phase"], phase) and c["state"] not in NO_GAP_STATES)


def lower_bound(metric, value, n_gaps):
    if metric == "work_order":
        return "yes" if value in ("accepted", "not_accepted") else "no"
    return "yes" if n_gaps else "no"


def first_pass(rows):
    by = {}
    for r in rows:
        if r["metric"] == "work_order" and r["class"] == "production":
            by.setdefault(r["agent"], Counter())[r["value"]] += 1
    out = []
    for agent in sorted(by):
        c = by[agent]
        k, n = c["accepted"], c["accepted"] + c["not_accepted"]
        iv = wilson(k, n)
        out.append([agent, k, c["not_accepted"], n, c["unknown"],
                    "n/a" if n == 0 else "%.4f" % (k / n),
                    "n/a" if iv is None else "%.4f" % iv[0],
                    "n/a" if iv is None else "%.4f" % iv[1], "as transcribed"])
    return out


def counts(rows, coverage):
    c = Counter()
    for r in rows:
        norm = severity(r["class"]) if r["metric"] == "reviewer_finding" else ""
        c[(r["metric"], r["phase"], r["class"], norm, r["value"])] += 1
    out = []
    for k, v in sorted(c.items()):
        g = gaps(coverage, k[1])
        out.append(list(k) + [v, lower_bound(k[0], k[4], g), g])
    return out


def severities(rows, coverage):
    c = Counter((r["phase"], severity(r["class"])) for r in rows
                if r["metric"] == "reviewer_finding")
    out = []
    for k, v in sorted(c.items()):
        g = gaps(coverage, k[0])
        out.append(list(k) + [v, lower_bound("reviewer_finding", "1", g), g])
    return out


def check_supplement(sup, rows):
    errors = ["supplement row %d: wrong column count" % i for i in bad_columns(sup, SUP_FIELDS)]
    if errors:
        return errors
    by = {r["item_id"]: r for r in rows}
    for s in sup:
        r = by.get(s["old_item_id"])
        if r is None:
            errors.append("%s: supplement names no ledger row" % s["old_item_id"])
        elif r["metric"] != "work_order" or r["value"] != s["old_value"]:
            errors.append("%s: supplement old_value differs from the ledger" % s["old_item_id"])
        if s["evidence_value"] not in WO_VALUES:
            errors.append("%s: bad supplement value" % s["old_item_id"])
    errors.extend("%s: twice in the supplement" % i
                  for i in duplicate_ids([{"item_id": s["old_item_id"]} for s in sup]))
    return errors


def read_csv(path):
    with open(path, encoding="utf-8", newline="") as f:
        return list(csv.DictReader(f))


def check_manifest(paths):
    if not os.path.isfile(MANIFEST):
        print("STEP manifest FAIL missing %s" % MANIFEST)
        return False
    with open(MANIFEST, encoding="utf-8") as f:
        doc = json.load(f)
    listed = {}

    def walk(x):
        if isinstance(x, dict):
            if isinstance(x.get("path"), str) and isinstance(x.get("sha256"), str):
                listed[x["path"]] = x["sha256"]
            for v in x.values():
                walk(v)
        elif isinstance(x, list):
            for v in x:
                walk(v)

    walk(doc)
    print("STEP manifest sha256 %s" % sha256(MANIFEST))
    ok = True
    for p in paths:
        rel = os.path.relpath(p, ROOT)
        if rel in listed and listed[rel] != sha256(p):
            print("STEP manifest FAIL mismatch %s" % rel)
            ok = False
        elif rel not in listed:
            print("STEP manifest NOTE not listed %s" % rel)
    return ok


def write_new(path, header, data):
    buf = io.StringIO()
    w = csv.writer(buf, lineterminator="\n")
    w.writerow(header)
    w.writerows(data)
    with open(path, "x", encoding="utf-8", newline="") as f:
        f.write(buf.getvalue())
    print("STEP output sha256 %s %s" % (sha256(path), path))


def self_test():
    assert wilson(4, 4) is None
    lo, hi = wilson(5, 10)
    assert abs(lo - 0.2366) < 1e-4 and abs(hi - 0.7634) < 1e-4
    assert abs(wilson(0, 5)[0]) < 1e-12

    def row(i, value, cls="production", metric="work_order", quote="q", phase="01"):
        return dict(zip(FIELDS, [metric, phase, "a", i, value, cls, "s", quote]))

    def cov(phase, state):
        return dict(zip(COV_FIELDS, [phase, "x", state, "d"]))

    rows = [row("1", "accepted"), row("2", "not_accepted"), row("3", "unknown"),
            row("4", "listed_apart", "reviewer")]
    assert check_rows(rows) == []
    assert first_pass(rows) == [["a", 1, 1, 2, 1, "0.5000", "n/a", "n/a", "as transcribed"]]
    assert first_pass([row("1", "unknown")])[0][5] == "n/a"
    assert duplicate_ids(rows) == []
    assert duplicate_ids(rows + [row("1", "accepted")]) == ["1"]
    assert len(check_rows([row("1", "accepted", quote="x" * 161)])) == 1
    assert len(check_rows([row("1", "2", metric="blocked_on")])) == 1
    extra = row("1", "accepted")
    extra[None] = ["surplus"]
    assert len(check_rows([extra])) == 1

    # superseded: removed only beside a replacing row
    old = row("p04-RI-unknown", "unknown", "review", "repair_iteration", phase="04")
    new = row("g-p04-RI-x", "1", "review", "repair_iteration", phase="04")
    assert split_superseded([old]) == ([old], [])
    assert split_superseded([old, new]) == ([new], [old])

    # severity normalization
    assert [severity(s) for s in ("Critical", "critical", "Blocking (major)", "blocker")] == ["blocker"] * 4
    assert [severity(s) for s in ("Major", "major (latent)", "Minor", "minor, security")] == \
        ["major", "major", "minor", "minor"]
    assert severity("gate") == "gate" and severity("unknown") == "unknown" and severity("") == ""
    assert severity("majority") == "majority"

    # lower bound and coverage
    c = [cov("01", "read"), cov("02", "not read"), cov("05-10", "not transcribed"), cov("all", "no row")]
    assert (gaps(c, "01"), gaps(c, "02"), gaps(c, "07"), gaps(c, "11")) == (0, 1, 1, 0)
    assert [lower_bound("work_order", v, 1) for v in ("accepted", "not_accepted", "unknown", "listed_apart")] == \
        ["yes", "yes", "no", "no"]
    assert lower_bound("blocked_on", "1", 1) == "yes" and lower_bound("blocked_on", "1", 0) == "no"
    f = [row("f1", "1", "Minor", "reviewer_finding", phase="02"),
         row("f2", "1", "minor", "reviewer_finding", phase="02")]
    assert counts(f, c) == [["reviewer_finding", "02", "Minor", "minor", "1", 1, "yes", 1],
                            ["reviewer_finding", "02", "minor", "minor", "1", 1, "yes", 1]]
    assert severities(f, c) == [["02", "minor", 2, "yes", 1]]
    assert len(counts(rows, c)) == 4

    # supplement: checked against the ledger, rates unchanged
    s = dict(zip(SUP_FIELDS, ["01", "a", "3", "unknown", "accepted", "s", "q"]))
    assert check_supplement([s], rows) == []
    assert len(check_supplement([dict(s, old_item_id="9")], rows)) == 1
    assert len(check_supplement([dict(s, old_value="accepted")], rows)) == 1
    assert len(check_supplement([s, s], rows)) == 1
    assert first_pass(rows)[0][1:5] == [1, 1, 2, 1]
    print("STEP self-test PASS")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--self-test", action="store_true")
    ap.add_argument("--ledger-dir", action="append")
    ap.add_argument("--out-dir")
    a = ap.parse_args()
    if a.self_test:
        self_test()
        return 0
    if not a.ledger_dir or not a.out_dir:
        ap.error("--ledger-dir and --out-dir are required")
    ledgers, covs, sups = [], [], []
    for d in a.ledger_dir:
        d = os.path.abspath(d)
        found = sorted(glob.glob(os.path.join(d, "ledger*.csv")))
        if not found or not os.path.isfile(os.path.join(d, "coverage.csv")):
            print("STEP input FAIL no ledger*.csv or coverage.csv in %s" % d)
            return 2
        ledgers += found
        covs += sorted(glob.glob(os.path.join(d, "coverage*.csv")))
        sups += sorted(glob.glob(os.path.join(d, "supplement*.csv")))
    inputs = ledgers + covs + sups
    if not check_manifest(inputs):
        return 4
    outs = {n: os.path.join(os.path.abspath(a.out_dir), "p16-factory-%s.csv" % n)
            for n in ("first-pass", "supplement", "counts", "severity")}
    if any(os.path.exists(o) for o in outs.values()):
        print("STEP output FAIL exists, refused")
        return 4
    for p in inputs:
        print("STEP input sha256 %s %s" % (sha256(p), p))
    rows = [r for p in ledgers for r in read_csv(p)]
    coverage = [dict(c, file=os.path.relpath(p, ROOT)) for p in covs for c in read_csv(p)]
    sup = [s for p in sups for s in read_csv(p)]
    dups = duplicate_ids(rows)
    if dups:
        print("STEP ledger FAIL duplicate item ids, refused: %s" % " ".join(dups))
        return 4
    errors = check_rows(rows)
    errors += ["coverage row %d: wrong column count" % i for i in bad_columns(coverage, COV_FIELDS)]
    if not errors:
        errors += check_supplement(sup, rows)
    for e in errors:
        print("STEP ledger FAIL %s" % e)
    if errors:
        return 2
    print("STEP ledger OK rows=%d (single run; transcription, not a full census)" % len(rows))

    kept, gone = split_superseded(rows)
    print("STEP superseded count=%d rule: a row named in SUPERSEDED leaves the counts when a row with the "
          "replacing prefix is present" % len(gone))
    for r in gone:
        print("SUPERSEDED item=%s replaced_by=%s*" % (r["item_id"], SUPERSEDED[r["item_id"]]))
    ids = {r["item_id"] for r in kept}
    for i in sorted(MULTI_REFUSAL):
        if i in ids:
            print("NOTE item=%s one row stands for %d refusals; counted as 1" % (i, MULTI_REFUSAL[i]))
    print("NOTE a metric and phase without a COUNT row is missing data, not zero")
    print("NOTE Blocking (major) maps to blocker by its leading word; phases 02 and 03 transcribed the same kind "
          "of heading as major")
    for c in coverage:
        print("COVERAGE lower bound phase=%s state=%s scope=%s detail=%s file=%s"
              % (c["phase"], c["state"], c["scope"], c["detail"], c["file"]))

    fp, ct, sv = first_pass(kept), counts(kept, coverage), severities(kept, coverage)
    print("TABLE first-pass, as transcribed")
    for r in fp:
        print("FIRSTPASS agent=%s accepted=%s not=%s n=%s unknown=%s rate=%s lo=%s hi=%s (%s)" % tuple(r))
    print("TABLE first-pass, as supplemented, not in the rates (%d rows)" % len(sup))
    sp = sorted([s[f] for f in SUP_FIELDS] for s in sup)
    for r in sp:
        print("SUPPLEMENT phase=%s agent=%s item=%s old=%s evidence=%s source=%s quote=%s" % tuple(r))
    print("TABLE counts")
    for r in ct:
        print("COUNT metric=%s phase=%s class=%s class_normalized=%s value=%s count=%s lower_bound=%s "
              "coverage_gap_rows=%s" % tuple(r))
    print("TABLE reviewer findings by normalized severity")
    for r in sv:
        print("SEVERITY phase=%s severity=%s count=%s lower_bound=%s coverage_gap_rows=%s" % tuple(r))
    write_new(outs["first-pass"], ["agent", "accepted", "not_accepted", "n", "unknown", "rate",
                                   "wilson_lo", "wilson_hi", "basis"], fp)
    write_new(outs["supplement"], SUP_FIELDS + ["basis"],
              [r + ["as supplemented, not in the rates"] for r in sp])
    write_new(outs["counts"], ["metric", "phase", "class", "class_normalized", "value", "count",
                               "lower_bound", "coverage_gap_rows"], ct)
    write_new(outs["severity"], ["phase", "severity", "count", "lower_bound", "coverage_gap_rows"], sv)
    return 0


if __name__ == "__main__":
    sys.exit(main())
