#!/usr/bin/env python3
"""Phase 16 group 3: retrieval metrics from Experiment E's raw output.

Owner: experiment-engineer. Run only by the human, from the repository root. Python 3.9 or newer,
standard library only, no network, no retrieval is run.

  python3 -B experiments/scripts/p16_retrieval.py --self-test
  python3 -B experiments/scripts/p16_retrieval.py --label 20261124T230000Z

What the raw data supports (read from RetrievalModes.scala, SemanticStage.scala, and
InMemoryGraphVectors.scala):
- Each index query returns hits sorted by distance, cut at top 5 (vector-top-k = 5). A vectors-only
  list is the concatenation of at most two index lists in target order, so it is one ranking only
  when one index was searched. A list of a single item is trivially ranked.
- The fused list is ranked across indexes by score, highest first, ties by vector key, then cut by
  the evidence bounds from the end (EvidenceBuilder.scala lines 181, 183, 187 to 188).
- The gold units are keys without grades, and at most one per question. They are not exhaustive
  relevance judgments: an unlisted hit is unjudged, not irrelevant.
Therefore: Recall@K and MRR over list positions; Precision@K is printed as n/a; nDCG is n/a.

Variants: with_self = every gold unit counts. beyond_self = the query vector's own document is
removed from the list and earns no credit, denominator unchanged. self_gold_excluded = gold units
that are the query vector's own document are removed from the denominator as well.

Exit codes: 0 ok, 2 usage or overwrite refused, 4 freeze check failed, 5 the raw data disagrees with
itself or with the question set.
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
KS = (1, 3, 5, 10)
MODES = ("graph-only", "s3-vectors-only", "fused")
VARIANTS = ("with_self", "beyond_self", "self_gold_excluded")
MANIFEST = "experiments/evaluation/p16-evaluation.json"
E_DIR = "experiments/e-retrieval-modes/raw/e-retrieval-modes-20261124t202535z-da95dc40575f"
E_RAW = E_DIR + "/image-standin.txt"
QUESTIONS = "prompts/benchmark/collab-benchmark-v2.json"
SUMMARY = "experiments/results/retrieval-summary.csv"
RAW_OUT = "experiments/p16-retrieval/raw"
DERIVED = "experiments/results/p16-retrieval.csv"
KEY_RE = re.compile(r"^ss:[0-9a-f]{32}$")

CAVEATS = (
    "Single run; local image-standin, not S3 Vectors, Neptune, or DynamoDB.",
    "The query vector is the stored profile vector of the first resolved researcher, not an embedding of the question.",
    "Every question with a name has the same first subject, so all searches used one query vector; the CI over questions "
    "does not cover other subjects.",
    "Graph-only has no vector keys by design; its unit recall of 0 is not a measurement of quality.",
    "Values: the question set is bound to the run it is scored on, so value recall is a consistency check; "
    "vectors-only supplies no graph fact by design.",
    "Lists were cut at 5 per index. A missing gold unit cannot be shown to be absent below the cut.",
    "Precision@K: n/a, at most one gold unit per question and hits outside the gold set are unjudged.",
    "nDCG: n/a, the units carry no grades (binary).",
    "OpenSearch: not run (not deployed).",
)


def die(code, msg):
    print("STEP error code=%d %s" % (code, msg))
    raise SystemExit(code)


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def dir_hashes(d, root):
    """Hashes of a directory over sorted 'sha256  relative-path' lines, for the stated variants."""
    out = {}
    files = []
    for base, dirs, names in os.walk(d):
        dirs.sort()
        files += [os.path.join(base, n) for n in names if n != ".DS_Store"]
    for rel_name, rel_to in (("dir-relative", d), ("repo-relative", root)):
        lines = sorted("%s  %s" % (sha256(p), os.path.relpath(p, rel_to).replace(os.sep, "/")) for p in files)
        for end_name, end in (("no-final-newline", ""), ("final-newline", "\n")):
            out[rel_name + "," + end_name] = hashlib.sha256(("\n".join(lines) + end).encode()).hexdigest()
    return out


def freeze_check(root, required, optional):
    """Each listed file must match its sha256. A required file that is not covered fails closed."""
    path = os.path.join(root, MANIFEST)
    if not os.path.isfile(path):
        die(4, "freeze manifest not found: " + MANIFEST)
    print("INPUT sha256=%s path=%s" % (sha256(path), MANIFEST))
    try:
        with open(path, encoding="utf-8") as f:
            rows = json.load(f)["files"]
        listed = dict((r["path"].rstrip("/"), r) for r in rows)
    except (ValueError, KeyError, TypeError, AttributeError) as e:
        die(4, "freeze manifest unreadable: " + type(e).__name__)
    hashes = {MANIFEST: sha256(path)}
    for p in list(required) + list(optional):
        full = os.path.join(root, p)
        if not os.path.isfile(full):
            if p in required:
                die(4, "input not found: " + p)
            print("MISSING optional input %s" % p)
            continue
        got = sha256(full)
        hashes[p] = got
        print("INPUT sha256=%s path=%s" % (got, p))
        if p in listed:
            if listed[p].get("sha256") != got:
                die(4, "sha256 differs from the freeze manifest: %s" % p)
            print("STEP freeze listed path=%s" % p)
            continue
        parents = sorted((d for d in listed if p.startswith(d + "/")), key=len)
        if parents:
            d = parents[-1]
            found = [k for k, v in sorted(dir_hashes(os.path.join(root, d), root).items()) if v == listed[d].get("sha256")]
            if not found:
                die(4, "directory hash differs from the freeze manifest: %s" % d)
            print("STEP freeze listed-directory path=%s rule=%s" % (d, found[0]))
        elif p in required:
            die(4, "required input is not in the freeze manifest: " + p)
        else:
            print("STEP freeze UNLISTED derived input path=%s" % p)
    return hashes


def nearest_rank(values, p):
    if not values:
        return None
    s = sorted(values)
    return s[max(1, math.ceil(p / 100.0 * len(s))) - 1]


def fmt(v):
    return "n/a" if v is None else "%.4f" % v


def bootstrap(pairs, name, resamples=RESAMPLES):
    """Percentile 95% CI of sum(numerators) / sum(denominators) over resampled questions. A resample
    with a zero denominator has no value and is counted."""
    n = len(pairs)
    if n == 0:
        return None, None, 0
    rng = random.Random("%d|%s" % (SEED, name))
    vals, undefined = [], 0
    for _ in range(resamples):
        pick = [pairs[int(rng.random() * n)] for _ in range(n)]
        den = sum(d for _, d in pick)
        if den == 0:
            undefined += 1
        else:
            vals.append(sum(x for x, _ in pick) / float(den))
    return nearest_rank(vals, 2.5), nearest_rank(vals, 97.5), undefined


def unit_key(unit):
    """The vector key of a gold unit: exactly one string of the key form, whatever its field name."""
    vals = [unit] if isinstance(unit, str) else list(unit.values()) if isinstance(unit, dict) else []
    keys = [v for v in vals if isinstance(v, str) and KEY_RE.match(v)]
    if len(keys) != 1:
        die(5, "a gold unit holds %d vector keys, expected 1" % len(keys))
    return keys[0]


def unit_grades(unit):
    """Numeric fields of a gold unit, which could be grades."""
    if not isinstance(unit, dict):
        return []
    return sorted(k for k, v in unit.items() if isinstance(v, (int, float)) and not isinstance(v, bool))


def read_rows(text):
    rows, head, result = [], None, None
    for line in text.splitlines():
        word, _, rest = line.partition(" ")
        if word == "RETRIEVAL_MODES":
            head = dict(x.split("=", 1) for x in rest.split() if "=" in x)
        elif word == "RETRIEVAL":
            rows.append(json.loads(rest))
        elif word == "RETRIEVAL_RESULT":
            result = rest
    return head, rows, result


def check_rows(rows, gold, value_counts):
    """The row counts must follow from the key lists and the question set."""
    seen = set()
    for r in rows:
        q, m = r["questionId"], r["mode"]
        if (q, m) in seen or m not in MODES or q not in gold:
            die(5, "unexpected or duplicate row %s %s" % (q, m))
        seen.add((q, m))
        g, keys, own = gold[q], r["vectorKeys"], r["selfHits"]
        found = [k for k in g if k in keys]
        got = (len(g), len(found), len([k for k in found if k not in own]), value_counts[q])
        want = tuple(int(r[k]) for k in ("unitsExpected", "unitsFound", "unitsBeyondSelf", "valuesExpected"))
        if got != want:
            die(5, "row %s %s: recomputed %s, recorded %s" % (q, m, got, want))
        if len(set(keys)) != len(keys):
            die(5, "row %s %s repeats a key" % (q, m))
        if r["status"] != "OK":
            print("STEP note row %s %s has status %s; it counts as a miss" % (q, m, r["status"]))
    ids = set(q for q, _ in seen)
    if len(seen) != len(ids) * len(MODES):
        die(5, "some question lacks a mode")
    return sorted(ids)


def variant_of(row, gold, own, variant):
    """(gold keys credited, gold denominator, list)"""
    keys = row["vectorKeys"]
    if variant == "with_self":
        return list(gold), len(gold), keys
    rest = [k for k in keys if k not in own]
    credited = [k for k in gold if k not in own]
    if variant == "beyond_self":
        return credited, len(gold), rest
    return credited, len(credited), rest


def question_rows(rows, gold):
    """One output row per question, mode, and variant, for questions with a gold unit."""
    own = {}
    for r in rows:
        own.setdefault(r["questionId"], set()).update(r["selfHits"])
    out = []
    for r in sorted(rows, key=lambda x: (x["questionId"], MODES.index(x["mode"]))):
        q = r["questionId"]
        if not gold[q]:
            continue
        for v in VARIANTS:
            credited, den, keys = variant_of(r, gold[q], own[q], v)
            ranks = sorted(keys.index(k) + 1 for k in credited if k in keys)
            o = {"question": q, "mode": r["mode"], "variant": v, "gold_units": den, "list_length": len(keys),
                 "first_gold_rank": ranks[0] if ranks else "", "rr": 1.0 / ranks[0] if ranks else 0.0,
                 "units_beyond_self": int(r["unitsBeyondSelf"])}
            for k in KS:
                o["hits_at_%d" % k] = len([x for x in ranks if x <= k])
                o["short_at_%d" % k] = len(keys) < k
            out.append(o)
    return out


def summary_row(mode, variant, metric, pairs, note):
    num, den = sum(a for a, _ in pairs), sum(b for _, b in pairs)
    lo, hi, undefined = bootstrap(pairs, "%s|%s|%s" % (mode, variant, metric))
    return {"mode": mode, "variant": variant, "metric": metric, "n_questions": len(pairs),
            "numerator": "%g" % round(num, 6), "denominator": den, "value": fmt(num / float(den) if den else None),
            "ci95_low": fmt(lo if den else None), "ci95_high": fmt(hi if den else None),
            "undefined_resamples": undefined, "note": note}


def summarize(qrows, rows):
    out = []
    for m in MODES:
        base = "ranked across indexes by score, highest first, ties by key; cut by evidence bounds" if m == "fused" else (
            "no vector keys by design" if m == "graph-only" else "concatenated index lists; ranked within one index")
        for v in VARIANTS:
            sel = [o for o in qrows if o["mode"] == m and o["variant"] == v]
            for k in KS:
                short = sum(1 for o in sel if o["short_at_%d" % k])
                out.append(summary_row(m, v, "recall_at_%d" % k, [(o["hits_at_%d" % k], o["gold_units"]) for o in sel],
                                       "%s; list shorter than K in %d of %d" % (base, short, len(sel))))
            # A question without a gold unit left does not enter MRR.
            out.append(summary_row(m, v, "mrr", [(o["rr"], 1) for o in sel if o["gold_units"]], base))
        vals = [r for r in rows if r["mode"] == m and int(r["valuesExpected"]) > 0]
        out.append(summary_row(m, "values", "value_recall_micro", [(int(r["valuesMatched"]), int(r["valuesExpected"])) for r in vals],
                               "graph values, apart from vector units; consistency check"))
        out.append(summary_row(m, "values", "value_recall_macro",
                               [(int(r["valuesMatched"]) / float(r["valuesExpected"]), 1) for r in vals],
                               "mean of per-question value recall"))
        for metric, why in (("precision_at_k", "not computed: labels are not exhaustive"),
                            ("ndcg", "not computed: no graded labels")):
            out.append({"mode": m, "variant": "all", "metric": metric, "n_questions": "", "numerator": "", "denominator": "",
                        "value": "n/a", "ci95_low": "n/a", "ci95_high": "n/a", "undefined_resamples": "", "note": why})
    out.append({"mode": "opensearch", "variant": "all", "metric": "all", "n_questions": 0, "numerator": "", "denominator": "",
                "value": "n/a", "ci95_low": "n/a", "ci95_high": "n/a", "undefined_resamples": "", "note": "not run (not deployed)"})
    return out


SUM_F = ["mode", "variant", "metric", "n_questions", "numerator", "denominator", "value", "ci95_low", "ci95_high",
         "undefined_resamples", "note"]
Q_F = ["question", "mode", "variant", "gold_units", "list_length", "first_gold_rank", "rr", "units_beyond_self"] + [
    "hits_at_%d" % k for k in KS] + ["short_at_%d" % k for k in KS]


def csv_text(fields, rows):
    f = io.StringIO()
    w = csv.DictWriter(f, fieldnames=fields, lineterminator="\n")
    w.writeheader()
    for r in rows:
        w.writerow(r)
    return f.getvalue()


def write_new(path, text):
    with open(path, "x", encoding="utf-8", newline="") as f:
        f.write(text)
    print("OUTPUT sha256=%s path=%s" % (sha256(path), path))


def totals(rows):
    out = {}
    for m in MODES:
        sel = [r for r in rows if r["mode"] == m]
        out[m] = {"values_matched": sum(int(r["valuesMatched"]) for r in sel), "values_expected": sum(int(r["valuesExpected"]) for r in sel),
                  "units_found_raw": sum(int(r["unitsFound"]) for r in sel), "units_beyond_self": sum(int(r["unitsBeyondSelf"]) for r in sel),
                  "units_expected": sum(int(r["unitsExpected"]) for r in sel)}
    return out


def main(argv):
    ap = argparse.ArgumentParser(prog="p16_retrieval.py")
    ap.add_argument("--label", help="UTC label of the raw output directory, for example 20261124T230000Z")
    ap.add_argument("--root", default=".")
    ap.add_argument("--self-test", action="store_true")
    a = ap.parse_args(argv)
    if a.self_test:
        return self_test()
    if not a.label or not re.match(r"^\d{8}T\d{6}Z$", a.label):
        die(2, "--label must look like 20261124T230000Z")
    hashes = freeze_check(a.root, [E_RAW, QUESTIONS], [SUMMARY])
    out_dir, derived = os.path.join(a.root, RAW_OUT, a.label), os.path.join(a.root, DERIVED)
    for p in (out_dir, derived):
        if os.path.lexists(p):
            die(2, "exists, never overwritten: " + p)

    print("STEP read")
    with open(os.path.join(a.root, E_RAW), encoding="utf-8") as f:
        head, rows, result = read_rows(f.read())
    if head is None or result is None or head.get("retrievals") != str(len(rows)):
        die(5, "the tool output is incomplete")
    if head.get("question_set") != "sha256:" + hashes[QUESTIONS]:
        die(5, "the tool output was made with another question set: %s" % head.get("question_set"))
    with open(os.path.join(a.root, QUESTIONS), encoding="utf-8") as f:
        questions = dict((q["id"], q) for q in json.load(f)["questions"])
    used = set(r["questionId"] for r in rows)
    if used - set(questions):
        die(5, "unknown question")
    gold = dict((q, [unit_key(u) for u in questions[q].get("units") or []]) for q in sorted(used))
    ids = check_rows(rows, gold, dict((q, len(questions[q].get("values") or [])) for q in used))
    graded = sorted(set(g for q in used for u in questions[q].get("units") or [] for g in unit_grades(u)))
    print("STEP labels questions=%d with_units=%d units=%d with_values=%d numeric_unit_fields=%s" % (
        len(ids), sum(1 for q in ids if gold[q]), sum(len(gold[q]) for q in ids),
        sum(1 for q in ids if questions[q].get("values")), ",".join(graded) or "none"))
    if graded:
        print("STEP note units have numeric fields that were not interpreted as grades")

    qrows = question_rows(rows, gold)
    table = summarize(qrows, rows)
    print("STEP metrics seed=%d resamples=%d ci=percentile-95 unit=question" % (SEED, RESAMPLES))
    for r in table:
        print("METRIC " + " ".join("%s=%s" % (k, r[k]) for k in SUM_F[:9]))
    for r in sorted(rows, key=lambda x: (x["questionId"], MODES.index(x["mode"]))):
        print("SELF question=%s mode=%s keys=%d self_hits=%d non_self=%d units_beyond_self=%d" % (
            r["questionId"], r["mode"], len(r["vectorKeys"]), len(r["selfHits"]),
            len(r["vectorKeys"]) - len(r["selfHits"]), int(r["unitsBeyondSelf"])))

    tot = totals(rows)
    if SUMMARY in hashes:
        with open(os.path.join(a.root, SUMMARY), encoding="utf-8", newline="") as f:
            recorded = dict((r["mode"], r) for r in csv.DictReader(f))
        diffs = 0
        for m in MODES:
            for k in sorted(tot[m]):
                old = recorded.get(m, {}).get(k)
                if old != str(tot[m][k]):
                    diffs += 1
                    print("DIFF retrieval-summary.csv mode=%s %s recorded=%s recomputed=%s" % (m, k, old, tot[m][k]))
        print("STEP compare retrieval-summary.csv differences=%d of %d" % (diffs, len(MODES) * 5))
    for c in CAVEATS:
        print("CAVEAT " + c)

    os.makedirs(out_dir)
    write_new(os.path.join(out_dir, "per-question.csv"), csv_text(Q_F, qrows))
    write_new(os.path.join(out_dir, "run.json"), json.dumps({
        "schema_version": "scholarchain.p16-retrieval/1", "label": a.label, "seed": SEED, "resamples": RESAMPLES,
        "inputs_sha256": hashes, "script_sha256": sha256(os.path.abspath(__file__)), "python": sys.version.split()[0],
        "totals": tot, "caveats": list(CAVEATS)}, indent=2, sort_keys=True) + "\n")
    write_new(derived, csv_text(SUM_F, table))
    print("STEP done exit=0")
    return 0


# --- self-test --------------------------------------------------------------------------------


def self_test():
    def check(cond, what):
        if not cond:
            raise AssertionError(what)

    def refused(code, f, *args):
        try:
            f(*args)
        except SystemExit as e:
            return e.code == code
        return False

    a, b, c = "ss:" + "a" * 32, "ss:" + "b" * 32, "ss:" + "c" * 32

    def row(q, mode, keys, own, g, vm=0, ve=0):
        f = [k for k in g if k in keys]
        return {"questionId": q, "mode": mode, "status": "OK", "vectorKeys": keys, "selfHits": own, "unitsExpected": len(g),
                "unitsFound": len(f), "unitsBeyondSelf": len([k for k in f if k not in own]), "valuesMatched": vm, "valuesExpected": ve}

    # q1: the gold is the query's own document at rank 2. q2: another document at rank 2 of 2.
    gold = {"q1": [a], "q2": [b]}
    rows = []
    for m in MODES:
        empty = m == "graph-only"
        rows.append(row("q1", m, [] if empty else [c, a], [] if empty else [a], gold["q1"], 1, 2))
        rows.append(row("q2", m, [] if empty else [a, b], [] if empty else [a], gold["q2"], 2, 2))
    check(check_rows(rows, gold, {"q1": 2, "q2": 2}) == ["q1", "q2"], "valid rows")
    check(refused(5, check_rows, [dict(rows[0], unitsExpected=2)], gold, {"q1": 2}), "a wrong count is refused")
    check(refused(5, check_rows, rows + [rows[0]], gold, {"q1": 2, "q2": 2}), "a duplicate is refused")
    table = dict(((r["mode"], r["variant"], r["metric"]), r) for r in summarize(question_rows(rows, gold), rows))

    def val(m, v, k):
        return table[(m, v, k)]["value"]

    check(val("s3-vectors-only", "with_self", "recall_at_1") == "0.0000", "nothing at rank 1")
    check(val("s3-vectors-only", "with_self", "recall_at_3") == "1.0000", "both at rank 2")
    check(val("s3-vectors-only", "with_self", "mrr") == "0.5000", "mrr")
    check(val("s3-vectors-only", "beyond_self", "recall_at_1") == "0.5000", "q2 moves to rank 1, q1 earns nothing")
    check(val("s3-vectors-only", "beyond_self", "mrr") == "0.5000", "beyond-self mrr")
    check(val("s3-vectors-only", "self_gold_excluded", "recall_at_1") == "1.0000", "q1 leaves the denominator")
    check(val("s3-vectors-only", "self_gold_excluded", "mrr") == "1.0000"
          and table[("s3-vectors-only", "self_gold_excluded", "mrr")]["n_questions"] == 1, "mrr over the remaining question")
    check(val("graph-only", "with_self", "recall_at_10") == "0.0000", "no keys")
    check(val("fused", "values", "value_recall_micro") == "0.7500" and val("fused", "values", "value_recall_macro") == "0.7500", "values")
    check(val("fused", "all", "ndcg") == "n/a" and val("fused", "all", "precision_at_k") == "n/a", "not computed")
    zero = summary_row("m", "v", "x", [(0, 0)], "")
    check(zero["value"] == "n/a" and zero["ci95_low"] == "n/a" and zero["undefined_resamples"] == RESAMPLES, "zero denominator")
    check(bootstrap([(1, 1)] * 4, "x")[:2] == (1.0, 1.0), "constant sample")
    lo, hi, _ = bootstrap([(0, 1), (1, 1)] * 10, "y")
    check(lo < 0.5 < hi and bootstrap([(0, 1), (1, 1)] * 10, "y")[:2] == (lo, hi), "bootstrap is deterministic")
    check(unit_key({"key": a, "kind": "x"}) == a and unit_key(a) == a, "unit key")
    check(refused(5, unit_key, {"kind": "x"}), "a unit without a key is refused")
    check(unit_grades({"key": a, "grade": 2}) == ["grade"] and unit_grades({"key": a}) == [], "grades")
    check(nearest_rank([1, 2, 3, 4], 50) == 2 and nearest_rank([], 50) is None, "nearest rank")
    head, got, result = read_rows('RETRIEVAL_MODES a=b retrievals=1\nRETRIEVAL {"x":1}\nRETRIEVAL_RESULT OK=1\n')
    check(head["retrievals"] == "1" and got == [{"x": 1}] and result == "OK=1", "reader")
    check(refused(2, main, ["--label", "x"]), "a bad label is refused")
    print("STEP self-test passed")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
