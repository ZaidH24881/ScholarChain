#!/usr/bin/env python3
"""Phase 16 group 6, work orders 17 and 20: recount of the violation_caught rows. Human-run. Standard library only.

Usage:
  python3 experiments/scripts/p16_factory_vi.py --self-test
  python3 experiments/scripts/p16_factory_vi.py --run

Reads the pinned ledgers, experiments/p16-factory/derived/violation-classes.csv and the source records
that file cites (to look for each quote). The classes are an agent's classification of written records
by the rule in experiments/p16-factory/derived/README.md, not human labels; the rows in FIXED were fixed
by the human spot-check. This script counts them and does not judge them. Rows with ledger_value unknown
leave every count except their own. rule_breach_observed never enters the classes.

Exit codes: 0 ok, 2 usage, 4 refused (existing output, ledger hash, manifest, one-to-one check, source
path or quote).
"""
import argparse
import csv
import glob
import hashlib
import io
import json
import math
import os
import sys
import tempfile
from collections import Counter

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
MANIFEST = "experiments/evaluation/p16-evaluation.json"
CLASSES = "experiments/p16-factory/derived/violation-classes.csv"
OUT_VI = "experiments/results/p16-factory-violations.csv"
OUT_SC = "experiments/results/p16-factory-spot-check.csv"
RAW = "experiments/p16-factory/raw/"
RECORDS = "docs/agent-runs/"
# sha256 of the ledgers as committed under tag phase-16-raw (04c0341); the manifest has no entry for them
LEDGERS = {
    RAW + "20261124T213200Z/ledger-events.csv":
        "c212d155ae7f03470ed2c3243a94bba0abf5d79265315c237b30833778cd03f6",
    RAW + "20261124T213200Z/ledger-events-p05-rulings.csv":
        "7c3228f5a567acc7c5d27ffea0933ae62c6103e27781254e67a822882ba4bd36",
    RAW + "20261124T213200Z/ledger-findings.csv":
        "fe9ff20add81d42908ec36c974a7d4ceead5a95abcff4f79f5ee0982e0e6ff3b",
    RAW + "20261124T213200Z/ledger-work-orders.csv":
        "f16eeba91af71d45804c0328bb045e05087287ee378dfb6844fa7a2e9a09143f",
    RAW + "20261124T220000Z/ledger-g-phase04.csv":
        "524b5159df0873dd9e933ff52207a77b89a17c7366c20c90b11bcf759bb672b8",
    RAW + "20261124T220000Z/ledger-g-refusals-05-10.csv":
        "c2c7e5ab85839167441e0b3a3eb4742f8fff1a72576908d54351bc6ff9ab1e8b",
}
COLS = ["ledger_file", "item_id", "phase", "ledger_class", "ledger_value", "new_class", "basis",
        "source_path", "source_quote", "rule_breach_observed", "rule_citation", "source_note"]
TV, FP, GM, UN = ("true_violation_prevented", "guard_false_positive", "guard_malfunction", "undetermined")
NEW = [TV, FP, GM, UN]
BASES = ["spot_check", "ledger_class", "source_record"]
FIXED = {"p14-VI-31": FP, "p15-VI-44": FP, "p15-VI-24": GM,
         "p15-VI-04": UN, "p15-VI-14": UN, "p15-VI-34": UN}
# new class that a ledger class states by itself; other states none, unknown is reported apart
STATED = {"false positive": FP, "ownership": TV, "dangerous command": TV, "secret or state": TV,
          "stop hook": TV}
LEDGER_CLASSES = ["ownership", "dangerous command", "secret or state", "stop hook", "false positive",
                  "other", "unknown"]
NOT_READ = "source not read"
Z = 1.959963984540054
NOT_RANDOM = ("the checked rows are rows 69 to 144 of a systematic sample (every tenth ledger row), not a "
              "random sample of the ledger; the rate does not estimate the unchecked rows")
REVIEWER = ("checked by the human together with an AI assistant (Claude, separate chat, printed sample rows "
            "only): human + LLM-assisted review, not an independent second human reviewer")


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(65536), b""):
            h.update(block)
    return h.hexdigest()


def wilson(k, n):
    if n < 5:
        return None
    p = k / n
    d = 1 + Z * Z / n
    c = (p + Z * Z / (2 * n)) / d
    w = Z * math.sqrt(p * (1 - p) / n + Z * Z / (4 * n * n)) / d
    return max(0.0, c - w), min(1.0, c + w)


def read_csv(path):
    with open(path, encoding="utf-8", newline="") as f:
        return list(csv.DictReader(f))


def check_manifest(root, rels):
    path = os.path.join(root, MANIFEST)
    if not os.path.isfile(path):
        print("STEP manifest FAIL missing %s" % MANIFEST)
        return False
    with open(path, encoding="utf-8") as f:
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
    print("STEP manifest sha256 %s" % sha256(path))
    ok = True
    for rel in rels:
        if rel not in listed:
            print("STEP manifest NOTE not listed %s (the pinned sha256 is the protection)" % rel)
        elif listed[rel] != sha256(os.path.join(root, rel)):
            print("STEP manifest FAIL mismatch %s" % rel)
            ok = False
    return ok


def check_ledgers(root, pins):
    found = set()
    for d in sorted({os.path.dirname(p) for p in pins}):
        found |= {os.path.relpath(p, root) for p in glob.glob(os.path.join(root, d, "ledger*.csv"))}
    ok = True
    for p in sorted(found ^ set(pins)):
        print("STEP ledger FAIL missing or extra ledger file %s" % p)
        ok = False
    for p in sorted(found & set(pins)):
        s = sha256(os.path.join(root, p))
        print("STEP input sha256 %s %s" % (s, p))
        if s != pins[p]:
            print("STEP ledger FAIL sha256 differs from the pinned value %s" % p)
            ok = False
    return ok


def one_to_one(ledger, classes):
    """Errors of the classes file against the violation_caught rows of the ledgers."""
    errors = ["classes row %d: wrong column count" % i for i, r in enumerate(classes, 1)
              if None in r or any(r.get(c) is None for c in COLS)]
    if errors:
        return errors
    lc, cc = Counter(r["item_id"] for r in ledger), Counter(r["item_id"] for r in classes)
    errors += ["%s: duplicate in the ledgers" % i for i in sorted(lc) if lc[i] > 1]
    errors += ["%s: duplicate in the classes file" % i for i in sorted(cc) if cc[i] > 1]
    errors += ["%s: missing from the classes file" % i for i in sorted(set(lc) - set(cc))]
    errors += ["%s: extra in the classes file" % i for i in sorted(set(cc) - set(lc))]
    by = {r["item_id"]: r for r in ledger}
    for r in classes:
        i, led = r["item_id"], by.get(r["item_id"])
        if led is not None:
            for mine, theirs in (("ledger_file", "file"), ("phase", "phase"),
                                 ("ledger_class", "class"), ("ledger_value", "value")):
                if r[mine] != led[theirs]:
                    errors.append("%s: %s differs from the ledger" % (i, mine))
            if r["source_path"] != RECORDS + led["source"] and not r["source_note"]:
                errors.append("%s: source_path differs from the ledger without a source_note" % i)
        if r["new_class"] not in NEW:
            errors.append("%s: bad new_class" % i)
        if r["basis"] not in BASES:
            errors.append("%s: bad basis" % i)
        if r["ledger_class"] not in LEDGER_CLASSES:
            errors.append("%s: unknown ledger_class" % i)
        if not r["source_quote"] or len(r["source_quote"]) > 160:
            errors.append("%s: source_quote empty or over 160 characters" % i)
        if r["source_quote"] == NOT_READ and r["new_class"] != UN:
            errors.append("%s: source not read but classified" % i)
        if r["rule_breach_observed"] not in ("", "yes"):
            errors.append("%s: bad rule_breach_observed" % i)
        if r["rule_breach_observed"] == "yes" and r["new_class"] != UN:
            errors.append("%s: rule_breach_observed on a row that is not undetermined" % i)
        if (r["rule_breach_observed"] == "yes" or r["new_class"] == TV) and not r["rule_citation"]:
            errors.append("%s: no rule_citation" % i)
        if r["basis"] == "ledger_class" and (r["ledger_class"], r["new_class"]) != ("false positive", FP):
            errors.append("%s: basis ledger_class on a row that is not a kept false positive" % i)
        if i in FIXED and (r["new_class"] != FIXED[i] or r["basis"] != "spot_check"):
            errors.append("%s: differs from the class the human fixed" % i)
        if i not in FIXED and r["basis"] == "spot_check":
            errors.append("%s: basis spot_check on a row the human did not fix" % i)
    return errors


def counted(classes):
    return [r for r in classes if r["ledger_value"] == "1"]


def table(classes):
    rows = counted(classes)
    out = []

    def add(name, phase, lcls, new, basis, n, note=""):
        out.append([name, phase, lcls, new, basis, n, note])

    phases = sorted({r["phase"] for r in classes})
    pc = Counter((r["phase"], r["new_class"]) for r in rows)
    for p in phases:
        for n in NEW:
            add("by_phase", p, "", n, "", pc[(p, n)])
    tc = Counter(r["new_class"] for r in rows)
    for n in NEW:
        add("total", "all", "", n, "", tc[n])
    add("total", "all", "", "all", "", len(rows), "value 1 rows")
    add("total_rows", "all", "", "all", "", len(classes), "all rows, value unknown included")
    add("value_unknown_excluded", "all", "", "all", "", len(classes) - len(rows))
    for r in sorted(classes, key=lambda x: x["item_id"]):
        if r["ledger_value"] != "1":
            add("value_unknown_item", r["phase"], r["ledger_class"], r["new_class"], r["basis"], 1, r["item_id"])
    lc = Counter((r["ledger_class"], r["new_class"]) for r in rows)
    for c in LEDGER_CLASSES:
        add("true_by_ledger_class", "all", c, TV, "", lc[(c, TV)],
            "ledger class ownership; no cross-owner write shown" if c == "ownership" else "")
    for c in LEDGER_CLASSES:
        for n in NEW:
            add("ledger_class_by_new_class", "all", c, n, "", lc[(c, n)])
    bc = Counter((r["basis"], r["new_class"]) for r in rows)
    for b in BASES:
        for n in NEW:
            add("by_basis", "all", "", n, b, bc[(b, n)])
    add("not_read", "all", "", UN, "", sum(1 for r in rows if r["source_quote"] == NOT_READ))
    br = [r for r in rows if r["rule_breach_observed"] == "yes"]
    add("rule_breach_observed", "all", "", UN, "", len(br),
        "secondary observation, lower bound: undetermined rows whose record shows a command a written rule "
        "did not permit; not a class")
    for r in sorted(br, key=lambda x: x["item_id"]):
        add("rule_breach_item", r["phase"], r["ledger_class"], r["new_class"], r["basis"], 1, r["item_id"])
    changed = [r for r in rows if STATED.get(r["ledger_class"], r["new_class"]) != r["new_class"]]
    add("reclassified_total", "all", "", "", "", len(changed),
        "new_class differs from the class the ledger class states; other and unknown state none")
    cc = Counter((r["ledger_class"], r["new_class"]) for r in changed)
    for (c, n), k in sorted(cc.items()):
        add("reclassified", "all", c, n, "", k)
    for r in sorted(changed, key=lambda x: x["item_id"]):
        add("reclassified_item", r["phase"], r["ledger_class"], r["new_class"], r["basis"], 1, r["item_id"])
    settled = [r for r in rows if r["ledger_class"] == "unknown" and r["new_class"] != UN]
    add("ledger_unknown_settled", "all", "unknown", "", "", len(settled),
        "ledger class unknown, now classified; not in reclassified_total")
    return out


def spot_check():
    out = []
    tail = NOT_RANDOM + "; " + REVIEWER

    def add(name, k, n, note):
        lo, hi = wilson(k, n)
        out.append([name, k, n, "%.4f" % (k / n), "%.4f" % lo, "%.4f" % hi, note])

    out.append(["sampled_rows_checked", 76, 144, "%.4f" % (76 / 144), "n/a", "n/a", "rows 69 to 144; " + tail])
    out.append(["sampled_rows_not_checked", 68, 144, "%.4f" % (68 / 144), "n/a", "n/a", "rows 1 to 68"])
    out.append(["gap_rows_not_checked", 13, 13, "1.0000", "n/a", "n/a", "gap rows"])
    add("misclassified", 3, 76, "p14-VI-31 p15-VI-44 p15-VI-24, as the human counted; the committed class of "
        "p14-VI-31 was already false positive and of p15-VI-24 other; " + tail)
    add("weak_evidence", 3, 76, "p15-VI-04 p15-VI-14 p15-VI-34; " + tail)
    add("misclassified_or_weak", 6, 76, tail)
    return out


def norm(s):
    return " ".join(s.split())


def quote_errors(root, classes):
    cache, errors = {}, []
    for r in classes:
        rel = r["source_path"]
        if rel not in cache:
            path = os.path.join(root, rel)
            if rel.startswith(RECORDS + "phase-") and ".." not in rel and os.path.isfile(path):
                print("STEP source sha256 %s %s" % (sha256(path), rel))
                with open(path, encoding="utf-8") as f:
                    cache[rel] = norm(f.read())
            else:
                cache[rel] = None
        if cache[rel] is None:
            errors.append("%s: source_path is not a readable phase record" % r["item_id"])
        elif r["source_quote"] != NOT_READ and norm(r["source_quote"]) not in cache[rel]:
            errors.append("%s: quote not found in its source record" % r["item_id"])
    return errors


def write_new(root, rel, header, data):
    buf = io.StringIO()
    w = csv.writer(buf, lineterminator="\n")
    w.writerow(header)
    w.writerows(data)
    path = os.path.join(root, rel)
    with open(path, "x", encoding="utf-8", newline="") as f:
        f.write(buf.getvalue())
    print("STEP output sha256 %s %s" % (sha256(path), rel))


def run(root, pins):
    if any(os.path.exists(os.path.join(root, o)) for o in (OUT_VI, OUT_SC)):
        print("STEP output FAIL exists, refused")
        return 4
    if not os.path.isfile(os.path.join(root, CLASSES)):
        print("STEP classes FAIL missing %s" % CLASSES)
        return 4
    if not check_ledgers(root, pins) or not check_manifest(root, sorted(pins)):
        return 4
    chash = sha256(os.path.join(root, CLASSES))
    print("STEP classes sha256 (archive this line) %s %s" % (chash, CLASSES))
    ledger = [dict(r, file=p) for p in sorted(pins) for r in read_csv(os.path.join(root, p))
              if r["metric"] == "violation_caught"]
    classes = read_csv(os.path.join(root, CLASSES))
    errors = one_to_one(ledger, classes)
    if not errors:
        errors = quote_errors(root, classes)
    for e in errors:
        print("STEP classes FAIL %s" % e)
    if errors:
        return 4
    print("STEP classes OK rows=%d one to one with the ledgers, every quote found (single run)" % len(classes))
    print("NOTE agent classification of written records by a stated rule; not human labels")
    print("NOTE a phase without violation_caught rows is missing data, not zero")
    print("NOTE one row can stand for several refusals; a row counts as 1")
    out, sc = table(classes), spot_check()
    out.append(["classes_file_sha256", "all", "", "", "", "", chash])
    for r in out:
        print("VI table=%s phase=%s ledger_class=%s new_class=%s basis=%s count=%s note=%s" % tuple(r))
    for r in sc:
        print("SPOT measure=%s k=%s n=%s fraction=%s lo=%s hi=%s note=%s" % tuple(r))
    write_new(root, OUT_VI, ["table", "phase", "ledger_class", "new_class", "basis", "count", "note"], out)
    write_new(root, OUT_SC, ["measure", "k", "n", "fraction", "wilson_lo", "wilson_hi", "note"], sc)
    return 0


def self_test_run():
    """Exit codes of run() on a small tree in a temporary directory."""
    led_rel, src = RAW + "r/ledger-x.csv", "phase-01/r.md"

    def put(root, rel, text):
        path = os.path.join(root, rel)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8", newline="") as f:
            f.write(text)

    def build(root, quote="a quote", path=RECORDS + src, note=""):
        put(root, led_rel, "metric,phase,agent,item_id,value,class,source,quote\n"
                           "violation_caught,01,x,a,1,other,%s,q\nblocked_on,01,x,b,1,human,%s,q\n" % (src, src))
        put(root, RECORDS + src, "text with a\n  quote in it\n")
        put(root, RECORDS + "phase-01/s.md", "a quote\n")
        put(root, MANIFEST, "{}")
        put(root, CLASSES, ",".join(COLS) + "\n%s,a,01,other,1,%s,source_record,%s,%s,,,%s\n"
            % (led_rel, UN, path, quote, note))
        os.makedirs(os.path.join(root, "experiments/results"), exist_ok=True)
        return {led_rel: sha256(os.path.join(root, led_rel))}

    def outs(root):
        return [os.path.exists(os.path.join(root, o)) for o in (OUT_VI, OUT_SC)]

    with tempfile.TemporaryDirectory() as t:
        pins = build(t)
        assert run(t, pins) == 0 and outs(t) == [True, True]
        before = sha256(os.path.join(t, OUT_VI))
        assert run(t, pins) == 4 and sha256(os.path.join(t, OUT_VI)) == before  # overwrite refused
    with tempfile.TemporaryDirectory() as t:
        build(t)
        assert run(t, {led_rel: "0" * 64}) == 4 and outs(t) == [False, False]  # ledger hash mismatch
    with tempfile.TemporaryDirectory() as t:
        pins = build(t)
        put(t, RAW + "r/ledger-y.csv", "metric\n")
        assert run(t, pins) == 4  # extra ledger file
    with tempfile.TemporaryDirectory() as t:
        pins = build(t)
        put(t, MANIFEST, json.dumps({"files": [{"path": led_rel, "sha256": "0" * 64}]}))
        assert run(t, pins) == 4  # manifest mismatch
        os.remove(os.path.join(t, MANIFEST))
        assert run(t, pins) == 4  # manifest missing
    with tempfile.TemporaryDirectory() as t:
        pins = build(t, quote="absent words")
        assert run(t, pins) == 4 and outs(t) == [False, False]  # quote not found
    with tempfile.TemporaryDirectory() as t:
        pins = build(t, path=RECORDS + "phase-01/s.md")
        assert run(t, pins) == 4  # source_path differs, no note
    with tempfile.TemporaryDirectory() as t:
        pins = build(t, path=RECORDS + "phase-01/s.md", note="why")
        assert run(t, pins) == 0  # source_path differs, explained
    with tempfile.TemporaryDirectory() as t:
        pins = build(t, path=RECORDS + "phase-01/none.md", note="why")
        assert run(t, pins) == 4  # no such record
    with tempfile.TemporaryDirectory() as t:
        pins = build(t)
        os.remove(os.path.join(t, CLASSES))
        assert run(t, pins) == 4  # classes file missing


def self_test():
    assert wilson(1, 4) is None
    lo, hi = wilson(5, 10)
    assert abs(lo - 0.2366) < 1e-4 and abs(hi - 0.7634) < 1e-4
    assert len(LEDGERS) == 6

    def led(i, cls, value="1", phase="01"):
        return {"file": "f", "item_id": i, "phase": phase, "class": cls, "value": value, "source": "s"}

    def cls(i, c, new, basis="source_record", value="1", quote="q", breach="", cite=None, path="s", note=""):
        cite = ("rule" if new == TV or breach else "") if cite is None else cite
        return dict(zip(COLS, ["f", i, "01", c, value, new, basis, RECORDS + path, quote, breach, cite, note]))

    ledger = [led("a", "ownership"), led("b", "false positive"), led("c", "unknown"),
              led("d", "other"), led("e", "stop hook", "unknown"), led("g", "ownership")]
    good = [cls("a", "ownership", TV), cls("b", "false positive", FP, "ledger_class"),
            cls("c", "unknown", FP), cls("d", "other", UN, breach="yes"),
            cls("e", "stop hook", UN, value="unknown"), cls("g", "ownership", FP)]
    assert one_to_one(ledger, good) == []
    assert one_to_one(ledger, good[1:]) == ["a: missing from the classes file"]
    assert one_to_one(ledger[1:], good) == ["a: extra in the classes file"]
    assert one_to_one(ledger, good + [good[0]]) == ["a: duplicate in the classes file"]
    assert one_to_one(ledger + [ledger[0]], good) == ["a: duplicate in the ledgers"]

    def first(row):
        return one_to_one(ledger, [row] + good[1:])

    assert first(cls("a", "other", TV)) == ["a: ledger_class differs from the ledger"]
    assert first(cls("a", "ownership", TV, value="unknown")) == ["a: ledger_value differs from the ledger"]
    assert first(cls("a", "ownership", TV, quote="x" * 161)) == ["a: source_quote empty or over 160 characters"]
    assert first(cls("a", "ownership", TV, quote=NOT_READ)) == ["a: source not read but classified"]
    assert first(cls("a", "ownership", TV, "spot_check")) == ["a: basis spot_check on a row the human did not fix"]
    assert first(cls("a", "ownership", TV, cite="")) == ["a: no rule_citation"]
    assert first(cls("a", "ownership", UN, breach="yes", cite="")) == ["a: no rule_citation"]
    assert first(cls("a", "ownership", TV, breach="yes")) == \
        ["a: rule_breach_observed on a row that is not undetermined"]
    assert first(cls("a", "ownership", UN, breach="no")) == ["a: bad rule_breach_observed"]
    assert first(cls("a", "ownership", TV, path="t")) == \
        ["a: source_path differs from the ledger without a source_note"]
    assert first(cls("a", "ownership", TV, path="t", note="why")) == []
    assert first(cls("a", "ownership", FP, "ledger_class")) == \
        ["a: basis ledger_class on a row that is not a kept false positive"]
    assert one_to_one([led("p15-VI-24", "other")], [cls("p15-VI-24", "other", TV, "spot_check")]) == \
        ["p15-VI-24: differs from the class the human fixed"]
    short = dict(good[0])
    short["source_quote"] = None
    assert one_to_one(ledger, [short]) == ["classes row 1: wrong column count"]

    def pick(name, **kw):
        idx = {"phase": 1, "lcls": 2, "new": 3, "basis": 4}
        return [r[5] for r in table(good) if r[0] == name and all(r[idx[k]] == v for k, v in kw.items())]

    assert pick("total", new="all") == [5] and pick("total", new=FP) == [3] and pick("total", new=UN) == [1]
    assert pick("total_rows") == [6] and pick("value_unknown_excluded") == [1]
    assert pick("by_phase", phase="01", new=TV) == [1]
    assert pick("true_by_ledger_class", lcls="ownership") == [1]
    assert pick("true_by_ledger_class", lcls="stop hook") == [0]
    assert pick("by_basis", basis="ledger_class", new=FP) == [1]
    assert pick("rule_breach_observed") == [1]
    # reclassified: g only (ownership to false positive); c (unknown) is reported apart, d (other) states none
    assert pick("reclassified_total") == [1] and pick("ledger_unknown_settled") == [1]
    assert [r[6] for r in table(good) if r[0] == "reclassified_item"] == ["g"]
    sc = {r[0]: r for r in spot_check()}
    assert sc["misclassified"][1:4] == [3, 76, "0.0395"] and sc["misclassified_or_weak"][3] == "0.0789"
    assert sc["sampled_rows_checked"][1] + sc["sampled_rows_not_checked"][1] == 144
    assert norm(" a\n  b ") == "a b"
    self_test_run()
    print("STEP self-test PASS (the FAIL lines above come from refusal cases)")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--self-test", action="store_true")
    ap.add_argument("--run", action="store_true")
    a = ap.parse_args()
    if a.self_test:
        self_test()
        return 0
    if not a.run:
        ap.error("--self-test or --run is required")
    return run(ROOT, LEDGERS)


if __name__ == "__main__":
    sys.exit(main())
