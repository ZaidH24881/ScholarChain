#!/usr/bin/env python3
"""Phase 16, group 2: graph correctness of the served run (work order 03).

Reads only the named inputs below (no network, no AWS, no LLM, no Parquet). Writes
experiments/p16-graph/raw/<label>/*.json (never overwritten) and
experiments/results/p16-graph-*.csv (derived; identical for identical inputs).

Usage: p16_graph.py --self-test
       p16_graph.py --label <UTC label, e.g. 20261124T230000Z> [--run-dir target/spark-graph-p14]
                    [--dblp-slice <path>]

Exit codes: 0 done (whatever the measured values are), 1 failure or self-test failure, 2 usage,
4 refused (freeze manifest, input hash, or existing raw output).

Definitions
  duplicate rate      rows whose key repeats an earlier row / rows
  orphan (by class)   Researcher without an AUTHORED row; Work without an AUTHORED row; Venue without
                      a PUBLISHED_IN edge; Topic without a HAS_TOPIC edge; Institution without any
                      exported edge (the export has no institution edge type)
  isolated researcher Researcher with no coauthor edge in all-years (reported, not an orphan:
                      solo authors are legitimate)
  supported edge      S1: at least one listed representative work exists as a Work node
                      S2: S1 and that same work has AUTHORED rows for both endpoints
                      S3: S2 and that work's year lies in the edge window
Independence limit: AUTHORED and the node files come from the served run itself (after entity
resolution). Recomputing from them checks the analytics, not the identity decisions.
"""

import argparse
import csv
import hashlib
import html
import json
import os
import random
import re
import sys
from collections import Counter, defaultdict, deque

SEED = 20261124
SAMPLE = 40
RESAMPLES = 1000
RUN = "run-038f46c4fec96549c8eff2ff2e90d2d7"
ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
FREEZE = "experiments/evaluation/p16-evaluation.json"
BENCH = "prompts/benchmark/collab-benchmark-v2.json"
UPLOAD = "releases/load-runs/dev-%s.upload-20261124T030516Z.json" % RUN
LOAD = "releases/load-runs/dev-%s.json" % RUN
VERIFY = ["releases/load-runs/dev-%s.verify-20261124T081823Z.json" % RUN,
          "releases/load-runs/dev-%s.verify-20261124T082112Z.json" % RUN]
APPROVAL = "releases/approvals/dev-load-%s.md" % RUN
CHECK06 = "docs/agent-runs/phase-15/check-06-output.txt"
SUITE_DIR = "modules/spark/src/test/scala/scholarchain/spark/"
SLICE = "/Users/zaidhaidry/scholarchain-data/dblp/snapshot_date=2026-11-01/dblp-2026-11-01.head-8388608.slice.xml"
SLICE_SHA = "dd7bdeba4d8e3a090aeeb2eb536e4de3411d14298e2fa7f2ad66157299ba3ec4"
SUBSET = set("q01 q03 q04 q05 q06 q07 q08 q10 q14 q15 q17 q19 q20 q21 q22".split())
RESULTS = "experiments/results"

# (area, suite, test name) as written in the suites; presence in the file is checked.
TESTS = [
    ("degree", "PipelineSuite", "job 2: windowed edges with inclusive bounds, spans, weights, and representative works"),
    ("degree", "PipelineSuite", "job 3: P, C, T, A, M (with ties), W, and solo papers per window"),
    ("component", "ConnectedComponentsSuite", "components: path, pair, singleton, and per-group isolation"),
    ("component", "ConnectedComponentsSuite", "an iteration cap below convergence is reported, not hidden"),
    ("component", "ConnectedComponentsSuite", "checkpoint interval larger than one gives the same components"),
    ("component", "PipelineSuite", "job 4: components per window (path, triangle, singletons) and summary"),
    ("path", "GraphAlgorithmsSuite", "BFS: shortest path on a known graph, with hop evidence"),
    ("path", "GraphAlgorithmsSuite", "BFS: the tie-break does not depend on input order or partitioning"),
    ("path", "GraphAlgorithmsSuite", "BFS: a frontier above the cap is reported, not hidden"),
    ("path", "GraphAlgorithmsSuite", "path length: every source sampled on a path graph gives the exact values"),
    ("path", "PipelineSuite", "jobs 5 to 8 in the pipeline: merged metrics, configured path, Spark statistics"),
    ("path", "PipelineSuite", "job 11: path statuses map onto core statuses; nothing without one is exported"),
    ("community", "GraphAlgorithmsSuite", "label propagation: two cliques joined by one edge give two communities"),
    ("community", "GraphAlgorithmsSuite", "label propagation: the work order 03 oscillating bipartite edge now converges"),
    ("community", "GraphAlgorithmsSuite", "label propagation: the cap stops a run before its fixed point and says so"),
    ("community", "GraphAlgorithmsSuite", "label propagation: a window stopped by the change threshold is not converged"),
    ("community", "GraphAlgorithmsSuite", "label propagation: per-window rounds to the fixed point and to the stop rule"),
    ("community", "GraphAlgorithmsSuite", "label propagation: results do not depend on partitioning"),
    ("bridge", "GraphAlgorithmsSuite", "bridges: cross-community degree and participation by hand, including k = 0"),
    ("k-core", "GraphAlgorithmsSuite", "k-core: 4-clique with a pendant path, triangle with a tail, isolated vertex"),
    ("integrity", "PipelineSuite", "integrity violations are recorded, never hidden"),
    ("integrity", "PipelineSuite", "run manifest, contract validation, and invariants"),
]

INPUTS = {}


class Refused(Exception):
    pass


def step(name, state):
    print("STEP %s %s" % (name, state), flush=True)


def rel(path):
    return path if os.path.isabs(path) else os.path.join(ROOT, path)


def sha(path):
    h = hashlib.sha256()
    with open(rel(path), "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            h.update(block)
    return h.hexdigest()


def note_input(path):
    if path not in INPUTS:
        INPUTS[path] = sha(path)
    return INPUTS[path]


def load_json(path):
    note_input(path)
    with open(rel(path), encoding="utf-8") as f:
        return json.load(f)


def load_jsonl(path):
    note_input(path)
    with open(rel(path), encoding="utf-8") as f:
        return [json.loads(line) for line in f if line.strip()]


def load_csv(paths, expected):
    """Neptune CSV parts. Accept the quoting rule that gives whole rows and the manifest row count."""
    for kw in ({"doublequote": True}, {"doublequote": False, "escapechar": "\\"}):
        rows, ok = [], True
        for p in paths:
            note_input(p)
            with open(rel(p), encoding="utf-8", newline="") as f:
                rd = csv.reader(f, **kw)
                head = next(rd, None)
                if head is None:
                    continue
                for r in rd:
                    if len(r) != len(head):
                        ok = False
                    rows.append(dict(zip(head, r)))
        if ok and len(rows) == expected:
            return rows
    raise RuntimeError("CSV rows do not match the manifest row count %d: %s" % (expected, paths[0]))


def rate(n, d):
    return "n/a" if d == 0 else "%.6f" % (n / d)


def bootstrap(bits):
    """Percentile 95% CI of the mean of 0/1 values."""
    if not bits:
        return ("n/a", "n/a")
    rng = random.Random(SEED)
    n = len(bits)
    means = sorted(sum(bits[rng.randrange(n)] for _ in range(n)) / n for _ in range(RESAMPLES))
    return ("%.6f" % means[int(0.025 * RESAMPLES)], "%.6f" % means[int(0.975 * RESAMPLES) - 1])


def wilson(k, n):
    if n == 0:
        return ("n/a", "n/a")
    z = 1.959963984540054
    p = k / n
    c = (p + z * z / (2 * n)) / (1 + z * z / n)
    h = z * ((p * (1 - p) / n + z * z / (4 * n * n)) ** 0.5) / (1 + z * z / n)
    return ("%.6f" % max(0.0, c - h), "%.6f" % min(1.0, c + h))


# ---------------------------------------------------------------- freeze and input identity

def freeze_entries(node, out):
    """Every object with a path (path or file) and a sha256, wherever it is in the manifest."""
    if isinstance(node, dict):
        p, s = node.get("path") or node.get("file"), node.get("sha256")
        if isinstance(p, str) and isinstance(s, str):
            out.setdefault(p, set()).add(s.replace("sha256:", "").lower())
        for v in node.values():
            freeze_entries(v, out)
    elif isinstance(node, list):
        for v in node:
            freeze_entries(v, out)
    return out


def check_freeze(listed, read, required=(BENCH,)):
    """Refuse on an unlisted required input or on a mismatch of any listed input."""
    norm = {os.path.normpath(rel(p)): s for p, s in listed.items()}
    for p in required:
        if os.path.normpath(rel(p)) not in norm:
            raise Refused("freeze manifest does not list %s" % p)
    n = 0
    for p, digest in sorted(read.items()):
        want = norm.get(os.path.normpath(rel(p)))
        if want is not None:
            n += 1
            if want != {digest}:
                raise Refused("freeze manifest sha256 differs for %s" % p)
    return n


def dup_count(keys):
    c = Counter(keys)
    return sum(v - 1 for v in c.values())


# ---------------------------------------------------------------- graph recomputation

class Window:
    """Coauthor graph of one window, from authorship and work years only."""

    def __init__(self, authors_of, year_of, lo, hi):
        self.pubs = defaultdict(int)
        self.total = defaultdict(int)
        self.maxco = defaultdict(int)
        self.adj = defaultdict(dict)
        for work in sorted(authors_of):
            y = year_of.get(work)
            if y is None or not lo <= y <= hi:
                continue
            team = sorted(authors_of[work])
            for r in team:
                self.pubs[r] += 1
                self.total[r] += len(team) - 1
                self.maxco[r] = max(self.maxco[r], len(team) - 1)
            for i, a in enumerate(team):
                for b in team[i + 1:]:
                    self.adj[a][b] = self.adj[a].get(b, 0) + 1
                    self.adj[b][a] = self.adj[b].get(a, 0) + 1

    def degree(self, r):
        return len(self.adj.get(r, {}))

    def weighted(self, r):
        return sum(self.adj.get(r, {}).values())

    def edges(self):
        return {(a, b): w for a in self.adj for b, w in self.adj[a].items() if a < b}

    def dist(self, s, t=None):
        seen = {s: 0}
        q = deque([s])
        while q:
            u = q.popleft()
            if u == t:
                break
            for v in self.adj.get(u, {}):
                if v not in seen:
                    seen[v] = seen[u] + 1
                    q.append(v)
        return seen

    def coreness(self):
        deg = {r: self.degree(r) for r in self.pubs}
        core, k, left = {}, 0, set(deg)
        buckets = defaultdict(set)
        for r, d in deg.items():
            buckets[d].add(r)
        while left:
            d = min(x for x in buckets if buckets[x])
            u = buckets[d].pop()
            k = max(k, d)
            core[u] = k
            left.discard(u)
            for v in self.adj.get(u, {}):
                if v in left:
                    buckets[deg[v]].discard(v)
                    deg[v] -= 1
                    buckets[deg[v]].add(v)
        return core

    def metric(self, field):
        f = {"WEIGHTED_DEGREE": self.weighted,
             "DISTINCT_COAUTHOR_COUNT": self.degree,
             "DEGREE": self.degree,
             "PUBLICATION_COUNT": lambda r: self.pubs.get(r, 0),
             "MAXIMUM_COAUTHORS_ON_ONE_PAPER": lambda r: self.maxco.get(r, 0),
             "AVERAGE_COAUTHORS_PER_PAPER":
                 lambda r: self.total[r] / self.pubs[r] if self.pubs.get(r) else 0.0}
        return f.get(field)

    def ranking(self, field):
        fn = self.metric(field)
        return sorted(sorted(self.pubs, reverse=True), key=fn, reverse=True)


def name_key(name):
    name = re.sub(r" \d{4}$", "", name)
    return re.sub(r"\s+", " ", re.sub(r"[^\w ]", "", name.lower())).strip()


def same(a, b):
    return a is not None and abs(float(a) - float(b)) <= 1e-12


def recompute(questions, windows, names, community_of):
    """One row per gold value or gold resolution: (qid, inSubset, field, researcher, window, gold,
    recomputed, status, reason)."""
    out = []
    core_cache = {}
    for q in questions:
        qid, plan = q["id"], q["plan"] or {}
        for res in q["resolution"]:
            got = sorted(names.get(name_key(res["name"]), []))
            ok = got == sorted(res["researcherIds"])
            out.append((qid, "RESOLUTION:" + res["outcome"], res["name"], "",
                        "|".join(sorted(res["researcherIds"])), "|".join(got),
                        "MATCH" if ok else "MISMATCH",
                        "exact normalized-name lookup in the researcher nodes (own rule)"))
        subject = q["resolution"][0]["researcherIds"][:1] if q["resolution"] else []
        subject = subject[0] if subject else None
        seq = 0
        for v in q["values"]:
            field, rid, wname, gold = v["field"], v["researcherId"], v["windowName"], v["value"]
            got, status, why = None, None, ""
            w = windows.get(wname or plan.get("windowName"))
            op = plan.get("operation")
            if v["derived"]:
                w1, w2 = windows[plan["windowName"]], windows[plan["compareWindowName"]]
                got = w2.metric(field)(rid) - w1.metric(field)(rid)
                why = "later window minus earlier window"
            elif field == "RANK" and op in ("RANK_RESEARCHERS", "TEAM_SIZE_ANALYSIS"):
                m = plan.get("metric") or "MAXIMUM_COAUTHORS_ON_ONE_PAPER"
                order = w.ranking(m)
                got = order.index(rid) + 1 if rid in order else None
                why = "ranked by recomputed %s, ties by researcher ID descending" % m
            elif field in ("JOINT_PUBLICATION_COUNT", "EDGE_WEIGHT") and op == "DIRECT_COLLABORATION":
                other = q["resolution"][1]["researcherIds"][0]
                got = w.adj.get(rid, {}).get(other, 0)
                why = "distinct works in the window with both in AUTHORED"
            elif field == "JOINT_PUBLICATION_COUNT" and op == "NEIGHBORS":
                top = sorted(w.adj.get(rid, {}).values(), reverse=True)
                got = top[seq] if seq < len(top) else None
                seq += 1
                why = "value at position %d of the sorted joint counts; gold names no coauthor" % seq
            elif field == "PATH_LENGTH":
                got = w.dist(rid, q["resolution"][1]["researcherIds"][0]).get(
                    q["resolution"][1]["researcherIds"][0])
                why = "breadth-first search on the recomputed window graph"
            elif field == "COMPONENT_SIZE":
                got = len(w.dist(subject))
                why = "breadth-first search on the recomputed window graph"
            elif field == "CORENESS":
                if wname not in core_cache:
                    core_cache[wname] = w.coreness()
                got = core_cache[wname].get(rid)
                why = "peeling on the recomputed window graph"
            elif field == "COMMUNITY_SIZE":
                cid = community_of.get(wname, {}).get(subject)
                n = sum(1 for c in community_of.get(wname, {}).values() if c == cid) if cid else None
                status = "NOT_RECOMPUTABLE"
                why = ("label propagation is not reimplemented; consistency only: exported membership "
                       "rows of the subject's community = %s" % n)
            elif field == "BRIDGE_SCORE" or (field == "RANK" and op == "BRIDGE_ANALYSIS"):
                status = "NOT_RECOMPUTABLE"
                com = community_of.get(wname, {})
                nb = w.adj.get(rid, {})
                if field == "BRIDGE_SCORE" and nb and all(x in com for x in nb):
                    cnt = Counter(com[x] for x in nb)
                    p = 1.0 - sum((c / len(nb)) ** 2 for c in cnt.values())
                    why = ("depends on the exported communities; consistency only: 1 - sum((k_c/k)^2) "
                           "over recomputed neighbours = %.12f" % p)
                else:
                    why = "depends on the exported communities"
            elif w is not None and w.metric(field):
                got = w.metric(field)(rid)
                why = "from AUTHORED and work years"
            else:
                status, why = "NOT_RECOMPUTABLE", "no rule for this field"
            if status is None:
                status = "MATCH" if same(got, gold) else "MISMATCH"
            out.append((qid, field, rid or subject or "", wname or "derived", gold,
                        "" if got is None else got, status, why))
    return [(r[0], "yes" if r[0] in SUBSET else "no") + r[1:] for r in out]


# ---------------------------------------------------------------- DBLP slice

REC = re.compile(r'<(article|inproceedings|proceedings|book|incollection|phdthesis|mastersthesis)\s'
                 r'[^>]*?key="([^"]+)"[^>]*>')


def slice_records(text, wanted):
    found = {}
    for m in REC.finditer(text):
        key = html.unescape(m.group(2))
        if key in wanted and key not in found:
            end = text.find("</%s>" % m.group(1), m.end())
            body = text[m.end():end if end >= 0 else m.end()]
            authors = [html.unescape(re.sub(r"<[^>]+>", "", a)).strip()
                       for a in re.findall(r"<author[^>]*>(.*?)</author>", body, re.S)]
            y = re.search(r"<year>(\d+)</year>", body)
            found[key] = {"authors": authors, "year": int(y.group(1)) if y else None,
                          "complete": end >= 0}
    return found


def audit_edge(edge, works, authors_of, source_of):
    """Trace up to the source record ids; the DBLP lookup is done later."""
    reason = "no representative work listed"
    for w in sorted(edge["representativeWorkIds"]):
        if w not in works:
            reason = "work node missing: " + w
        elif edge["researcherA"] not in authors_of.get(w, ()):
            reason = "no AUTHORED row for researcher A on " + w
        elif edge["researcherB"] not in authors_of.get(w, ()):
            reason = "no AUTHORED row for researcher B on " + w
        elif not source_of.get(w):
            reason = "no source work record for " + w
        else:
            return w, ""
    return None, reason


def mention_for(researcher, node_name, mentions):
    """Raw name of the mention tied to the researcher by source ID or normalized name, else None."""
    for m in mentions:
        if researcher in m["sourceResearcherIds"]:
            return m["rawName"], "source-id"
    for m in mentions:
        if name_key(m["normalizedName"]) == name_key(node_name):
            return m["rawName"], "name"
    return None, "none"


# ---------------------------------------------------------------- self-test

def self_test():
    bad = []

    def eq(name, got, want):
        ok = got == want
        print("SELFTEST %s %s" % ("PASS" if ok else "FAIL", name))
        if not ok:
            bad.append("%s got %r want %r" % (name, got, want))

    au = {"w1": {"a", "b", "c"}, "w2": {"a", "b"}, "w3": {"c", "d"}, "w4": {"e"}, "w5": {"a", "z"}}
    yr = {"w1": 2015, "w2": 2016, "w3": 2026, "w4": 2020, "w5": 2014}
    w = Window(au, yr, 2015, 2026)
    eq("joint count a-b", w.adj["a"]["b"], 2)
    eq("window bound excludes 2014", "z" in w.adj, False)
    eq("distinct coauthors", [w.degree(x) for x in "abcde"], [2, 2, 3, 1, 0])
    eq("weighted degree", [w.weighted(x) for x in "abcde"], [3, 3, 3, 1, 0])
    eq("publications include solo", w.pubs["e"], 1)
    eq("average coauthors", w.metric("AVERAGE_COAUTHORS_PER_PAPER")("a"), 1.5)
    eq("max coauthors", w.metric("MAXIMUM_COAUTHORS_ON_ONE_PAPER")("c"), 2)
    eq("ranking ties by id descending", w.ranking("WEIGHTED_DEGREE")[:4], ["c", "b", "a", "d"])
    eq("path length a-d", w.dist("a", "d")["d"], 2)
    eq("component size", len(w.dist("a")), 4)
    eq("coreness triangle, tail, isolated", w.coreness(), {"a": 2, "b": 2, "c": 2, "d": 1, "e": 0})
    k4 = {"x%d" % i: set(p) for i, p in enumerate(["ab", "ac", "ad", "bc", "bd", "cd", "de"])}
    eq("coreness 4-clique with pendant",
       Window(k4, {x: 2020 for x in k4}, 2015, 2026).coreness(),
       {"a": 3, "b": 3, "c": 3, "d": 3, "e": 1})
    eq("edges undirected", w.edges(), {("a", "b"): 2, ("a", "c"): 1, ("b", "c"): 1, ("c", "d"): 1})
    eq("duplicates", dup_count(["k", "k", "k", "j"]), 2)
    eq("zero denominator", rate(0, 0), "n/a")
    eq("rate", rate(1, 4), "0.250000")
    eq("bootstrap all ones", bootstrap([1] * 10), ("1.000000", "1.000000"))
    eq("bootstrap repeatable", bootstrap([0, 1] * 10), bootstrap([0, 1] * 10))
    eq("wilson 10 of 10 low", wilson(10, 10)[0], "0.722467")
    eq("name key", name_key("Jia-Fang Li 0001"), "jiafang li")
    edge = {"representativeWorkIds": ["w9", "w1"], "researcherA": "a", "researcherB": "b"}
    src = {"w1": [{"source": "DBLP"}]}
    eq("audit finds w1", audit_edge(edge, {"w1"}, au, src), ("w1", ""))
    eq("audit missing node", audit_edge(dict(edge, representativeWorkIds=["w9"]), {"w1"}, au, src)[0], None)
    eq("audit missing author", audit_edge(dict(edge, researcherB="d"), {"w1"}, au, src)[0], None)
    xml = ('<inproceedings mdate="x" key="conf/a/B"><author>J&ouml;rg X</author>'
           '<author orcid="1">C D 0001</author><year>2020</year></inproceedings>')
    eq("slice record", slice_records(xml, {"conf/a/B", "conf/a/Z"}),
       {"conf/a/B": {"authors": ["Jörg X", "C D 0001"], "year": 2020, "complete": True}})
    qs = [{"id": "q04", "plan": {"operation": "DIRECT_COLLABORATION", "windowName": "w"},
           "resolution": [{"name": "A", "outcome": "RESOLVED", "researcherIds": ["a"]},
                          {"name": "B", "outcome": "RESOLVED", "researcherIds": ["b"]}],
           "values": [{"field": "JOINT_PUBLICATION_COUNT", "researcherId": "a", "windowName": "w",
                       "derived": False, "value": 2}]}]
    eq("recompute match", [r[7] for r in recompute(qs, {"w": w}, {"a": ["a"], "b": ["b"]}, {})],
       ["MATCH"] * 3)
    qs[0]["values"][0]["value"] = 3
    eq("recompute mismatch", recompute(qs, {"w": w}, {"a": ["a"], "b": ["b"]}, {})[-1][7], "MISMATCH")
    fz = freeze_entries({"groups": [{"files": [{"path": BENCH, "sha256": "sha256:AB"}]}]}, {})
    eq("freeze entries", fz, {BENCH: {"ab"}})
    try:
        check_freeze(fz, {BENCH: "cd"})
        eq("freeze mismatch refused", False, True)
    except Refused:
        eq("freeze mismatch refused", True, True)
    eq("freeze match", check_freeze(fz, {BENCH: "ab"}), 1)
    try:
        check_freeze(fz, {BENCH: "ab"}, (BENCH, UPLOAD))
        eq("freeze unlisted required refused", False, True)
    except Refused:
        eq("freeze unlisted required refused", True, True)
    for b in bad:
        print("SELFTEST DETAIL " + b)
    print("RESULT self-test failed=%d" % len(bad))
    return 1 if bad else 0


# ---------------------------------------------------------------- main

def write_json(path, obj):
    with open(path, "w", encoding="utf-8") as f:
        json.dump(obj, f, indent=1, sort_keys=True, ensure_ascii=False)
        f.write("\n")


def write_csv(path, head, rows):
    with open(path, "w", encoding="utf-8", newline="") as f:
        wr = csv.writer(f, lineterminator="\n")
        wr.writerow(head)
        wr.writerows(rows)


def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument("--self-test", action="store_true")
    ap.add_argument("--label")
    ap.add_argument("--run-dir", default="target/spark-graph-p14")
    ap.add_argument("--dblp-slice", default=SLICE)
    a = ap.parse_args(argv)
    if a.self_test:
        return self_test()
    if not a.label or not re.fullmatch(r"\d{8}T\d{6}Z", a.label):
        print("usage: --label YYYYMMDDTHHMMSSZ is required", file=sys.stderr)
        return 2
    raw_dir = "experiments/p16-graph/raw/%s" % a.label

    step("freeze", "START")
    if not os.path.isfile(rel(FREEZE)):
        raise Refused("freeze manifest missing: " + FREEZE)
    if os.path.exists(rel(raw_dir)):
        raise Refused("raw output exists: " + raw_dir)
    listed = freeze_entries(load_json(FREEZE), {})
    bench = load_json(BENCH)
    required = (BENCH, UPLOAD, "%s/run_id=%s/_run-manifest.json" % (a.run_dir, RUN), a.dblp_slice)
    check_freeze(listed, INPUTS, required)
    step("freeze", "OK")

    # ---- input identity
    step("identity", "START")
    up = load_json(UPLOAD)["upload"]["export"]["files"]
    base = "%s/run_id=%s" % (a.run_dir, RUN)
    ident = []
    for d in sorted({"target/spark-graph-p8", "target/spark-graph-p14", a.run_dir}):
        c = Counter()
        for e in up:
            p = "%s/run_id=%s/export/%s" % (d, RUN, e["key"])
            if not os.path.isfile(rel(p)):
                c["missing"] += 1
            else:
                c["match" if sha(p) == e["sha256"] else "mismatch"] += 1
        ident.append((d, "upload record export sha256", len(up), c["match"], c["mismatch"], c["missing"]))
        print("RESULT identity %s files=%d match=%d mismatch=%d missing=%d"
              % (d, len(up), c["match"], c["mismatch"], c["missing"]))
    pkg = "target/package-data/%s/data-index.json" % RUN
    if os.path.isfile(rel(pkg)):
        note_input(APPROVAL)
        with open(rel(APPROVAL), encoding="utf-8") as f:
            want = re.search(r"^data_index_sha256: (\w{64})$", f.read(), re.M).group(1)
        got = note_input(pkg)
        ident.append((pkg, "approval data_index_sha256", 1, int(got == want), int(got != want), 0))
        idx = freeze_entries(load_json(pkg), {})
        by_key, c = {e["key"]: e["sha256"] for e in up}, Counter()
        for p, digests in idx.items():
            for k in [p[m.end():] for m in re.finditer(r"export/", p)]:
                if k in by_key:
                    c["match" if digests == {by_key[k]} else "mismatch"] += 1
        ident.append((pkg, "index entries with an upload-record key", sum(c.values()), c["match"], c["mismatch"], 0))
    else:
        ident.append((pkg, "approval data_index_sha256", 1, 0, 0, 1))
    served = [r for r in ident if r[0] == a.run_dir][0]
    if served[3] != len(up):
        raise Refused("%s does not hold exactly the uploaded files" % a.run_dir)
    run_manifest = load_json(base + "/_run-manifest.json")
    h_root = run_manifest["spec"]["hadoopRunRoot"]
    h_files = {f["path"]: f["sha256"].replace("sha256:", "")
               for f in run_manifest["resolved"]["inputFiles"] if f["root"] == "hadoop"}
    step("identity", "OK")

    # ---- load
    step("load", "START")
    keys = sorted(e["key"] for e in up)
    nep = {e["tableName"]: e["rowCount"] for e in load_json(base + "/export/manifests/neptune.json")["entries"]}

    def table(name):
        return load_csv([base + "/export/" + k for k in keys if k.startswith(name + "/")], nep[name])

    def lines(prefix):
        out = []
        for k in keys:
            if k.startswith(prefix):
                out += load_jsonl(base + "/export/" + k)
        return out

    kinds = ["researcher", "work", "venue", "institution", "topic"]
    nodes = {k: table("neptune/nodes/" + k) for k in kinds}
    etypes = ["authored", "coauthored-with", "has-topic", "published-in"]
    edges = {t: table("neptune/edges/" + t) for t in etypes}
    ids = {k: {r[":ID"] for r in nodes[k]} for k in kinds}
    res_name = {r[":ID"]: r["name:String"] for r in nodes["researcher"]}
    res_norm = {r[":ID"]: r["normalizedName:String"] for r in nodes["researcher"]}
    year_of = {r[":ID"]: int(r["year:Int"]) if r["year:Int"] else None for r in nodes["work"]}
    work_name = {r[":ID"]: r["name:String"] for r in nodes["work"]}
    authors_of = defaultdict(set)
    for r in edges["authored"]:
        authors_of[r[":END_ID"]].add(r[":START_ID"])
    summary = load_json(base + "/_run-summary.json")
    bounds = {w["name"]: (w["startYear"], w["endYear"]) for w in summary["windows"]}
    jedges = {w: lines("load/dynamodb/coauthor-edges/windowName=%s/" % w) for w in bounds}
    community_of = {w: {r["researcherId"]: r["communityId"]
                        for r in lines("load/dynamodb/community-membership/windowName=%s/" % w)}
                    for w in ("2015-2026",)}
    windows = {w: Window(authors_of, year_of, lo, hi) for w, (lo, hi) in bounds.items()}
    step("load", "OK")

    # ---- integrity
    step("integrity", "START")
    rows = []  # group, check, window, count, denominator, rate, note

    def add(group, check, win, n, d, note=""):
        rows.append((group, check, win, n, d, rate(n, d), note))
        print("RESULT %s %s %s %d/%d %s" % (group, check, win, n, d, rate(n, d)))

    ref = {"authored": ("researcher", "work"), "coauthored-with": ("researcher", "researcher"),
           "has-topic": ("work", "topic"), "published-in": ("work", "venue")}
    for t in etypes:
        for col, kind in zip((":START_ID", ":END_ID"), ref[t]):
            add("referential", "%s %s without %s node" % (t, col, kind), "all",
                sum(1 for r in edges[t] if r[col] not in ids[kind]), len(edges[t]))
    all_ids = [r[":ID"] for k in kinds for r in nodes[k]]
    for k in kinds:
        add("duplicate", "%s node id" % k, "all", dup_count(r[":ID"] for r in nodes[k]), len(nodes[k]))
    add("duplicate", "node id across kinds", "all", dup_count(all_ids), len(all_ids))
    all_edges = [r[":ID"] for t in etypes for r in edges[t]]
    add("duplicate", "edge id across types", "all", dup_count(all_edges), len(all_edges))
    for t in ("authored", "has-topic", "published-in"):
        add("duplicate", "%s (start, end)" % t, "all",
            dup_count((r[":START_ID"], r[":END_ID"]) for r in edges[t]), len(edges[t]))
    for w in sorted(bounds):
        sub = [r for r in edges["coauthored-with"] if r["window:String"] == w]
        add("duplicate", "coauthor undirected key (Neptune csv)", w,
            dup_count(tuple(sorted((r[":START_ID"], r[":END_ID"]))) for r in sub), len(sub))
        add("duplicate", "coauthor undirected key (DynamoDB json)", w,
            dup_count(tuple(sorted((r["researcherA"], r["researcherB"]))) for r in jedges[w]), len(jedges[w]))
        add("consistency", "self loops", w, sum(1 for r in sub if r[":START_ID"] == r[":END_ID"]), len(sub))
        c = {tuple(sorted((r[":START_ID"], r[":END_ID"]))): (int(r["jointPublicationCount:Long"]), float(r["weight:Double"])) for r in sub}
        j = {tuple(sorted((r["researcherA"], r["researcherB"]))): (r["jointPublicationCount"], float(r["weight"])) for r in jedges[w]}
        allk = set(c) | set(j)
        add("consistency", "Neptune and DynamoDB edges differ (key, count, or weight)", w,
            sum(1 for k in allk if c.get(k) != j.get(k)), len(allk))
        rec = windows[w].edges()
        allk = set(rec) | set(j)
        bad = [k for k in allk if rec.get(k) != (j[k][0] if k in j else None)]
        add("recomputation", "edges recomputed from AUTHORED differ from exported", w, len(bad), len(allk),
            "missing in export %d; extra in export %d; count differs %d" % (
                sum(1 for k in bad if k not in j), sum(1 for k in bad if k not in rec),
                sum(1 for k in bad if k in j and k in rec)))
        lo, hi = bounds[w]
        s = [0, 0, 0]
        for e in jedges[w]:
            ws = [x for x in e["representativeWorkIds"] if x in ids["work"]]
            both = [x for x in ws if {e["researcherA"], e["researcherB"]} <= authors_of.get(x, set())]
            inw = [x for x in both if year_of[x] is not None and lo <= year_of[x] <= hi]
            s = [s[0] + bool(ws), s[1] + bool(both), s[2] + bool(inw)]
        for lab, n in zip(("S1 existing work", "S2 both authored it", "S3 and year in window"), s):
            add("edge-support", lab, w, n, len(jedges[w]))
        add("recomputation", "weight equals joint publication count", w,
            sum(1 for v in j.values() if same(v[0], v[1])), len(j))
    seen_s = {t: {r[":START_ID"] for r in edges[t]} for t in etypes}
    seen_e = {t: {r[":END_ID"] for r in edges[t]} for t in etypes}
    touched = set().union(*seen_s.values(), *seen_e.values())
    orph = {"researcher": ids["researcher"] - seen_s["authored"], "work": ids["work"] - seen_e["authored"],
            "venue": ids["venue"] - seen_e["published-in"], "topic": ids["topic"] - seen_e["has-topic"],
            "institution": ids["institution"] - touched}
    for k in kinds:
        add("orphan", k, "all", len(orph[k]), len(ids[k]), "; ".join(sorted(orph[k])[:5]) if k != "institution"
            else "the export has no institution edge type")
    add("orphan", "any kind", "all", sum(len(v) for v in orph.values()), len(all_ids))
    in_edge = {x for r in jedges["all-years"] for x in (r["researcherA"], r["researcherB"])}
    add("isolated", "researcher without a coauthor edge (not an orphan)", "all-years",
        len(ids["researcher"] - in_edge), len(ids["researcher"]))
    viol = summary["violations"]
    vt = [t for t in summary.get("tables", []) if isinstance(t, dict) and t.get("name") == "integrity-violations"]
    for k in sorted(viol):
        rows.append(("recorded", "integrity-violations " + k, "all", viol[k], "", "n/a",
                     "_run-summary.json; the table itself is Parquet and was not read"))
    cv = summary["contractValidation"]
    add("recorded", "contract validation errors (sampled rows)", "all",
        sum(v["errors"] for v in cv.values()), sum(v["sampled"] for v in cv.values()), "_run-summary.json")
    for vp in VERIFY:
        for c in load_json(vp)["result"]["checks"]:
            if c["store"] == "neptune":
                rows.append(("recorded", "neptune verify " + c["check"], "all", int(c["ok"]), 1,
                             rate(int(c["ok"]), 1), os.path.basename(vp) + ": " + c["line"]))
    verts, nedges = len(all_ids), len(all_edges)
    rows.append(("recorded", "local export vertices", "all", verts, "", "n/a", "compare neptune verify vertex-count"))
    rows.append(("recorded", "local export edges", "all", nedges, "", "n/a", "compare neptune verify edge-count"))
    for s in load_json(LOAD)["result"]["stores"]:
        if s["store"] == "neptune":
            rows.append(("recorded", "neptune load rejected", "all", s["rejected"], s["expected"],
                         rate(s["rejected"], s["expected"]), os.path.basename(LOAD)))
    step("integrity", "OK")

    # ---- provenance audit
    step("provenance", "START")
    source_of, mentions_of = defaultdict(list), defaultdict(list)
    for p in sorted(h_files):
        if p.startswith("j07-export/works/"):
            full = h_root + "/" + p
            if note_input(full) != h_files[p]:
                raise Refused("Hadoop input differs from the Spark run manifest: " + p)
            for w in load_jsonl(full):
                source_of[w["workId"]].append({"source": w["source"], "id": w["sourceRecordId"]})
                mentions_of[w["workId"]] += w["authors"]
    ordered = sorted(jedges["all-years"], key=lambda e: e["edgeId"])
    sample = sorted(random.Random(SEED).sample(ordered, min(SAMPLE, len(ordered))), key=lambda e: e["edgeId"])
    traced = [(e,) + audit_edge(e, ids["work"], authors_of, source_of) for e in sample]
    wanted = {s["id"] for _, w, _ in traced if w for s in source_of[w] if s["source"] == "DBLP"}
    if note_input(a.dblp_slice) != SLICE_SHA:
        raise Refused("DBLP slice sha256 differs from the Hadoop run manifest input")
    with open(a.dblp_slice, encoding="iso-8859-1") as f:
        found = slice_records(f.read(), wanted)
    prov = []
    for e, w, why in traced:
        ra, rb, ok = e["researcherA"], e["researcherB"], w is not None
        src = sorted(source_of[w], key=lambda s: (s["source"], s["id"])) if w else []
        recs = [found.get(s["id"]) for s in src if s["source"] == "DBLP"]
        key_found = year_ok = "n/a"
        names_listed = "n/a"
        ma = mention_for(ra, res_norm.get(ra, ""), mentions_of[w]) if w else (None, "none")
        mb = mention_for(rb, res_norm.get(rb, ""), mentions_of[w]) if w else (None, "none")
        if recs:
            key_found = "yes" if all(recs) else "no"
            if all(recs):
                year_ok = "yes" if any(x["year"] == year_of[w] for x in recs) else "no"
                listed_a = {n for x in recs for n in x["authors"]}
                names_listed = "yes" if ma[0] in listed_a and mb[0] in listed_a else "no"
            else:
                ok, why = False, "DBLP key not found in the slice"
        elif w:
            why = "no DBLP source; source record id taken from the Hadoop work record, file not searched"
        prov.append((e["edgeId"], ra, rb, w or "", "|".join("%s:%s" % (s["source"], s["id"]) for s in src),
                     key_found, year_ok, ma[1], mb[1], names_listed, "PASS" if ok else "FAIL", why))
    bits = [int(r[10] == "PASS") for r in prov]
    lo, hi = bootstrap(bits)
    wl, wh = wilson(sum(bits), len(bits))
    print("RESULT provenance pass=%d of %d bootstrap95=[%s,%s] wilson95=[%s,%s]"
          % (sum(bits), len(bits), lo, hi, wl, wh))
    nm = [int(r[9] == "yes") for r in prov if r[9] != "n/a"]
    for group, check, k, n, ci in (
            ("provenance", "sampled edges traced to a source record", sum(bits), len(bits), bootstrap(bits)),
            ("provenance", "both researchers' source names in the DBLP record (extra check)", sum(nm), len(nm), bootstrap(nm))):
        x, y = wilson(k, n)
        rows.append((group, check, "all-years", k, n, rate(k, n),
                     "bootstrap 95%% CI [%s, %s]; Wilson 95%% CI [%s, %s]; seed %d" % (ci[0], ci[1], x, y, SEED)))
    step("provenance", "OK")

    # ---- gold recomputation
    step("recompute", "START")
    names = defaultdict(list)
    for r, n in res_norm.items():
        names[name_key(n)].append(r)
    gold = recompute(bench["questions"], windows, names, community_of)
    for scope in ("yes", "no"):
        c = Counter(r[7] for r in gold if r[1] == scope)
        print("RESULT gold subset=%s MATCH=%d MISMATCH=%d NOT_RECOMPUTABLE=%d"
              % (scope, c["MATCH"], c["MISMATCH"], c["NOT_RECOMPUTABLE"]))
    q04 = [q for q in bench["questions"] if q["id"] == "q04"][0]
    subj = q04["resolution"][0]["researcherIds"][0]
    w = windows["2015-2026"]
    lo_y, hi_y = bounds["2015-2026"]
    order = sorted(w.adj[subj], key=lambda r: (-w.adj[subj][r], r))
    coauth = []
    for r in order:
        ws = sorted(x for x in authors_of if {subj, r} <= authors_of[x]
                    and year_of.get(x) is not None and lo_y <= year_of[x] <= hi_y)
        n = w.adj[subj][r]
        coauth.append((1 + sum(1 for o in order if w.adj[subj][o] > n), r, res_name[r], n,
                       "|".join(ws), "|".join(work_name[x] for x in ws)))
    for c in coauth[:5]:
        print("RESULT mengying-zhao 2015-2026 competition-rank=%d %s %s joint=%d" % c[:4])
    step("recompute", "OK")

    # ---- suites
    step("suites", "START")
    note_input(CHECK06)
    with open(rel(CHECK06), encoding="utf-8", errors="replace") as f:
        text = re.sub(r"\x1b\[[0-9;]*m|\[\d+m", "", f.read())
    suites = {}
    for m in re.finditer(r"Test run scholarchain\.spark\.(\w+) finished: (\d+) failed, (\d+) ignored, (\d+) total", text):
        suites[m.group(1)] = tuple(int(x) for x in m.groups()[1:])
    srows = []
    for area, suite, name in TESTS:
        path = SUITE_DIR + suite + ".scala"
        note_input(path)
        with open(rel(path), encoding="utf-8") as f:
            body = f.read()
        res = suites.get(suite)
        srows.append((area, path, name, "yes" if '"%s"' % name in body else "no",
                      "yes" if name in text else "no", len(re.findall(r"\btest\(\s*s?\"", body)),
                      res[2] if res else "n/a", res[0] if res else "n/a", res[1] if res else "n/a"))
    step("suites", "OK")

    # ---- write
    checked = check_freeze(listed, INPUTS, required)
    step("write", "START")
    os.makedirs(rel(raw_dir))
    inv = [(p, INPUTS[p]) for p in sorted(INPUTS)]
    for p, d in inv:
        print("INPUT %s %s" % (d, p))
    print("RESULT inputs listed in the freeze manifest and matching: %d of %d" % (checked, len(inv)))
    outs = []

    def raw(name, obj):
        p = raw_dir + "/" + name
        write_json(rel(p), obj)
        outs.append(p)

    def derived(name, head, data):
        p = RESULTS + "/" + name
        write_csv(rel(p), head, data)
        outs.append(p)

    raw("inputs.json", {"run": RUN, "runDir": a.run_dir, "seed": SEED, "inputs": dict(inv), "identity": ident})
    raw("integrity.json", {"rows": rows, "violationTable": vt})
    raw("provenance.json", {"rows": prov, "dblpRecords": found})
    raw("recompute.json", {"gold": gold, "mengyingZhaoCoauthors20152026": coauth})
    raw("suites.json", {"tests": srows, "sparkSuites": suites})
    derived("p16-graph-identity.csv", ["subject", "compared_with", "files", "match", "mismatch", "missing"], ident)
    derived("p16-graph-integrity.csv", ["group", "check", "window", "count", "denominator", "rate", "note"], rows)
    derived("p16-graph-provenance.csv",
            ["edge_id", "researcher_a", "researcher_b", "work_id", "source_records", "dblp_key_found", "year_equal",
             "mention_a_by", "mention_b_by", "both_names_in_dblp_record", "result", "reason"], prov)
    derived("p16-graph-gold-recompute.csv",
            ["question", "in_subset", "field", "researcher_or_name", "window", "gold", "recomputed", "status", "reason"], gold)
    derived("p16-graph-mengying-zhao-coauthors.csv",
            ["rank", "researcher_id", "name", "joint_publications_2015_2026", "work_ids", "titles"], coauth)
    derived("p16-graph-suites.csv",
            ["area", "file", "test", "name_in_file", "name_in_check_06", "tests_in_file", "suite_total",
             "suite_failed", "suite_ignored"], srows)
    for p in outs:
        print("OUTPUT %s %s" % (sha(p), p))
    print("RESULT graph evaluation: single run; only sampled provenance has a CI")
    step("write", "OK")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except Refused as e:
        print("REFUSED " + str(e), file=sys.stderr)
        sys.exit(4)
