#!/usr/bin/env python3
"""Phase 16 group 4: answer quality, scored deterministically against the run data.

Modes (exactly one):
  --self-test     small hand-checkable cases, no input files
  --score         the local answer runs (run-a, run-b) against the frozen questions and the run
  --deployed      the five Phase 15 deployed-service smokes, from committed records only
  --q04           the q04 top-coauthor check
  --rating-sheet  the blind rating sheet (10 answers) and its separate key

Standard library only, no network, no LLM. Exit codes: 0 ok; 1 self-test failure; 2 usage;
3 missing or malformed input, or an output that would be overwritten; 4 freeze manifest.

What the audit files hold (and so what can be scored):
  - objects/**/query-audit/**/sha256-*.json.obj: plan, resolution, evidence IDs, versions, calls,
    and the verifier result per claim (kind, status, kept, reasons, cited evidence IDs).
  - kv/sc-local-query-session: the answer (claim texts; a removed claim's text is NOT stored).
  - kv/sc-local-evidence-bundle: the evidence bundle (the facts, as JSON text).
  - benchmark-reports/benchmark-execute-*.json: the runner's own scores.
  Claim quantities (the model's structured values) are NOT stored anywhere. The recheck below
  therefore works on the shown claim text. Removed claims are `not recorded`, never correct.

Claim-to-value rule (kept claims only):
  1. Numbers are taken from the claim text after removing identifiers, the names of researchers
     in the cited facts, the titles of works in the cited facts, and year ranges. Number words
     ("two") are not read.
  2. The values a number may match are read from the RUN EXPORT (not from the evidence text), for
     the entity, pair, path, and window that each CITED graph fact names. When the text names
     researchers or windows, values of other researchers or windows are left out if any remain.
  3. A number next to a field phrase ("30 distinct coauthors", "coreness of 9") must equal a value
     of that field. If the field has values in the cited facts and none is equal:
     `contradicted` if the number equals no cited value at all, else `field_mismatch`.
  4. A number with no field phrase must equal any of those values, else `unmatched`.
  5. Equal: integers exactly; a non-integer stored value rounded half-up to the number's decimals
     (fewer than 2 decimals is `imprecise`: reported, not counted as correct). A derived
     comparison delta is compared by absolute value; its direction is NOT checked.
  6. A value the export does not hold (LINKS_INTO_COMMUNITY) is `not_checkable`. So is a list size
     ("top 5 coauthors", "5 most frequent ..."), which states how many are listed, not a fact.
     Whether the researchers listed as the top N are the true top N is NOT checked.
  7. Field relaxations. In these wordings the number has NO field, so rule 4 applies: it is
     accepted when it equals ANY value of the cited facts (an accidental match is possible), and a
     wrong number is `unmatched` (unsupported), never `contradicted`:
       - "N coauthors" and "N direct coauthors" without distinct, unique, or different;
       - "N distinct coauthors on one paper" and "N distinct coauthors per paper";
       - "N publications" or "N papers" followed by with, together, jointly, shared, between, or
         in common ("N publications together" and the like are JOINT_PUBLICATION_COUNT instead);
       - "community" or "component" with, contains, or has N, unless members, researchers, or
         authors follow;
       - "rank N", "ranked N", "ranks N", or "ranking N" before the plural researchers, authors, or
         coauthors ("rank 7 researcher" keeps the RANK field).
     "cross-community degree" is its own field, never DEGREE.
  Claim verdict: contradicted, else unsupported (an unmatched, mismatched, imprecise, or invalid
  item), else supported (at least one item ok), else not_checkable. Free text with no item is
  not_checkable, never correct. MISSING_EVIDENCE claims are outside every claim rate (as in the
  verifier) and are counted separately. Whether a claim cites an ID outside the bundle is NOT
  measurable: the audit stores only cited IDs already filtered to the bundle. The audit stores at
  most 30 claims per answer; claims beyond that are reported as truncated, not scored.
  Plan match: a missing plan is a miss; the recorded-only rate and the excluded count are shown.
  gold_values_stated_upper_bound: any mention satisfies a gold value (one mention may satisfy
  several; list sizes are skipped), so it is an upper bound, not an accuracy.
"""
import argparse
import base64
import csv
import hashlib
import io
import json
import os
import random
import re
import sys
import tempfile
from decimal import Decimal, ROUND_HALF_UP, InvalidOperation

SEED = 20261124
RESAMPLES = 1000
ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
MANIFEST = "experiments/evaluation/p16-evaluation.json"
RUN_ID = "run-038f46c4fec96549c8eff2ff2e90d2d7"
QUESTIONS = "experiments/p16-answers/questions/collab-benchmark-p16-subset.json"
EXPORT = "target/package-data/" + RUN_ID + "/run/export"
RUN_A = "experiments/p16-answers/raw/run-a"
RUN_B = "experiments/p16-answers/raw/run-b"
RESULTS = "experiments/results"
RATING = "experiments/p16-answers/rating"
RATING_KEY = "experiments/p16-answers/rating-key"
AUDIT_CLAIMS = 30  # Pipeline.scala verificationJson: checks.take(30)
SUMMARY = "experiments/results/summary.md"
P15 = "docs/agent-runs/phase-15"
P14 = "docs/agent-runs/phase-14"
SUBJECT = "sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c"
JIA = "orcid:0000-0002-0554-3608"
REMOVED = "[removed: this claim failed deterministic verification]"
# modules/rag/src/main/resources/scholarchain-rag.conf, runtime.windows
WINDOWS = {
    "all-years": (1900, 2100),
    "2000-2009": (2000, 2009),
    "2010-2014": (2010, 2014),
    "2015-2026": (2015, 2026),
    "year-2022": (2022, 2022),
    "year-2023": (2023, 2023),
    "year-2024": (2024, 2024),
}
NAME_OF = {v: k for k, v in WINDOWS.items()}
METRIC_COLS = {
    "PUBLICATION_COUNT": "publicationCount",
    "DISTINCT_COAUTHOR_COUNT": "distinctCoauthorCount",
    "TOTAL_COAUTHOR_OCCURRENCES": "totalCoauthorOccurrences",
    "AVERAGE_COAUTHORS_PER_PAPER": "averageCoauthorsPerPaper",
    "MAXIMUM_COAUTHORS_ON_ONE_PAPER": "maximumCoauthorsOnOnePaper",
    "WEIGHTED_DEGREE": "weightedDegree",
    "CORENESS": "coreness",
}
BRIDGE_COLS = {
    "DEGREE": "degree",
    "WEIGHTED_DEGREE": "weightedDegree",
    "CROSS_COMMUNITY_DEGREE": "crossCommunityDegree",
    "DISTINCT_NEIGHBOUR_COMMUNITIES": "distinctNeighbourCommunities",
    "BRIDGE_SCORE": "participationCoefficient",
    "WEIGHTED_BRIDGE_SCORE": "weightedParticipationCoefficient",
}
NOTES = [
    "NOTE questions: these questions were used during Phase 9 development (execute runs 1 to 4). "
    "They are NOT a held-out set.",
    "NOTE runtime: this run measures the local image-standin style runtime (BenchmarkMain, local "
    "stores, Voyage query embeddings), NOT the deployed aws-hybrid service.",
    "NOTE labels: gold values were copied by key from stored records of the same run, so agreement "
    "is a consistency check, not independent truth.",
    "NOTE subject: every question with a resolvable name uses one subject, Mengying Zhao, so the "
    "questions are not independent and a question-level bootstrap understates uncertainty.",
    "NOTE top-N: whether the researchers a claim lists are the true top N is NOT checked; list "
    "sizes are not checkable.",
    "NOTE gold_values_stated_upper_bound: an upper bound; one number may satisfy several gold "
    "values and its field and subject are not checked.",
    "NOTE q05: its gold values (3, 2, 2) carry no coauthor identity; a match can be accidental.",
]


class Fail(Exception):
    def __init__(self, code, msg):
        super().__init__(msg)
        self.code = code


def step(msg):
    print("STEP " + msg)


def sha_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def sha_bytes(b):
    return hashlib.sha256(b).hexdigest()


def strip_hash(s):
    return s[7:] if s.startswith("sha256:") else s


def walk(d):
    out = []
    for base, dirs, files in os.walk(d):
        dirs.sort()
        for f in sorted(files):
            if f != ".DS_Store":  # as in p16_freeze.py
                out.append(os.path.join(base, f))
    return sorted(out)


# ---------------------------------------------------------------- freeze manifest


class Freeze:
    """The committed freeze manifest; every listed file that is read must match its sha256."""

    def __init__(self, root):
        self.root = root
        self.path = os.path.join(root, MANIFEST)
        if not os.path.isfile(self.path):
            raise Fail(4, "freeze manifest missing: " + MANIFEST)
        try:
            with open(self.path, encoding="utf-8") as f:
                doc = json.load(f)
            self.rows = {r["path"].rstrip("/"): strip_hash(r["sha256"]) for r in doc["files"]}
        except (ValueError, KeyError, TypeError, AttributeError) as e:
            raise Fail(4, "freeze manifest malformed: %s" % e)
        self.done = {}
        self.seen = set()
        print("INPUT %s sha256=%s" % (MANIFEST, sha_file(self.path)))

    @staticmethod
    def dir_hashes(d, prefix):
        pairs = [(sha_file(p), os.path.relpath(p, d).replace(os.sep, "/")) for p in walk(d)]
        out = set()
        for pre in ("", prefix + "/"):
            for lines in (
                sorted("%s  %s" % (h, pre + r) for h, r in pairs),
                ["%s  %s" % (h, pre + r) for h, r in sorted(pairs, key=lambda x: x[1])],
            ):
                for end in ("\n", ""):
                    out.add(sha_bytes(("\n".join(lines) + end).encode("utf-8")))
        return out

    def check(self, rel, required=False):
        """Verify one input (file or directory); prints its hash; exit 4 on a mismatch."""
        rel = rel.rstrip("/")
        path = os.path.join(self.root, rel)
        if not os.path.exists(path):
            raise Fail(3, "missing input: " + rel)
        if rel in self.rows:
            self._verify(rel)
        else:
            owner = next((r for r in sorted(self.rows, key=len, reverse=True)
                          if rel.startswith(r + "/")), None)
            if owner is not None:
                self._verify(owner)
            else:
                inner = [r for r in self.rows if r.startswith(rel + "/")]
                for r in sorted(inner):
                    self._verify(r)
                if not inner:
                    if required:
                        raise Fail(4, "not listed in the freeze manifest: " + rel)
                    if rel not in self.seen:
                        print("UNLISTED %s (not in the freeze manifest)" % rel)
        if rel not in self.seen:
            self.seen.add(rel)
            if os.path.isfile(path):
                print("INPUT %s sha256=%s" % (rel, sha_file(path)))
        return path

    def _verify(self, row):
        if self.done.get(row):
            return
        path = os.path.join(self.root, row)
        want = self.rows[row]
        if os.path.isdir(path):
            ok = want in self.dir_hashes(path, row)
        elif os.path.isfile(path):
            ok = sha_file(path) == want
        else:
            raise Fail(4, "listed input missing: " + row)
        if not ok:
            raise Fail(4, "sha256 differs from the freeze manifest: " + row)
        self.done[row] = True
        print("FROZEN %s sha256=%s ok" % (row, want))


# ---------------------------------------------------------------- run export


class RunData:
    """The exported run, from the files the local runtime loads."""

    def __init__(self):
        self.names = {}  # researcher -> name
        self.mentions = {}
        self.work = {}  # work -> (year or None, title)
        self.authors = {}  # work -> set of researchers
        self.works_of = {}
        self.edges = {}  # window name -> {(a, b) sorted: row}
        self.adj = {}  # window name -> {a: set}
        self.metrics = {}  # window -> {id: row}
        self.bridges = {}
        self.components = {}
        self.communities = {}

    @staticmethod
    def key(a, b):
        return (a, b) if a <= b else (b, a)

    def add_work(self, w, year, authors, title=""):
        self.work[w] = (year, title)
        for a in authors:
            self.add_author(a, w)

    def add_author(self, a, w):
        self.authors.setdefault(w, set()).add(a)
        self.works_of.setdefault(a, set()).add(w)

    def add_edge(self, win, a, b, joint, weight, first, last):
        self.edges.setdefault(win, {})[self.key(a, b)] = {
            "joint": joint, "weight": weight, "first": first, "last": last}
        g = self.adj.setdefault(win, {})
        g.setdefault(a, set()).add(b)
        g.setdefault(b, set()).add(a)

    def edge(self, win, a, b):
        return self.edges.get(win, {}).get(self.key(a, b))

    def joint_works(self, win, a, b):
        lo, hi = WINDOWS[win]
        both = self.works_of.get(a, set()) & self.works_of.get(b, set())
        return sorted(w for w in both
                      if self.work.get(w, (None, ""))[0] is not None
                      and lo <= self.work[w][0] <= hi)

    def distance(self, win, a, b, limit=6):
        g = self.adj.get(win, {})
        seen, level, d = {a}, {a}, 0
        while level and d <= limit:
            if b in level:
                return d
            nxt = set()
            for x in level:
                nxt |= g.get(x, set())
            level = nxt - seen
            seen |= level
            d += 1
        return None

    def ranked(self, win, a):
        rows = [(self.edge(win, a, b)["joint"], b) for b in self.adj.get(win, {}).get(a, ())]
        return sorted(rows, key=lambda r: (-r[0], r[1]))


def csv_rows(root, rel):
    d = os.path.join(root, rel)
    parts = [p for p in walk(d) if os.path.basename(p).startswith("part-") and p.endswith(".csv")]
    if not parts:
        raise Fail(3, "no part CSV under " + rel)
    for p in parts:
        with open(p, encoding="utf-8", newline="") as f:
            for r in csv.DictReader(f):
                yield r


def json_rows(root, rel):
    d = os.path.join(root, rel)
    parts = [p for p in walk(d) if os.path.basename(p).startswith("part-") and p.endswith(".json")]
    if not parts:
        raise Fail(3, "no part JSON under " + rel)
    for p in parts:
        win = None
        for seg in p.replace(os.sep, "/").split("/"):
            if seg.startswith("windowName="):
                win = seg[len("windowName="):]
        with open(p, encoding="utf-8") as f:
            for line in f:
                if line.strip():
                    yield win, json.loads(line)


def to_int(s):
    return int(s) if s not in (None, "") else None


def load_run(fz, export):
    tables = ["neptune/nodes/researcher", "neptune/nodes/work", "neptune/edges/authored",
              "neptune/edges/coauthored-with", "load/dynamodb/researcher-metrics",
              "load/dynamodb/researcher-bridges", "load/dynamodb/components",
              "load/dynamodb/communities"]
    for t in tables:
        fz.check(export + "/" + t)
        lines = "".join("%s  %s\n" % (sha_file(p), os.path.relpath(p, fz.root))
                        for p in walk(os.path.join(fz.root, export, t)))
        print("INPUT %s/%s files-sha256=%s" % (export, t, sha_bytes(lines.encode("utf-8"))))
    d = RunData()
    try:
        for r in csv_rows(fz.root, export + "/neptune/nodes/researcher"):
            d.names[r[":ID"]] = r["name:String"]
            d.mentions[r[":ID"]] = to_int(r.get("mentionCount:Int"))
        for r in csv_rows(fz.root, export + "/neptune/nodes/work"):
            d.work[r[":ID"]] = (to_int(r.get("year:Int")), r["name:String"])
        for r in csv_rows(fz.root, export + "/neptune/edges/authored"):
            d.add_author(r[":START_ID"], r[":END_ID"])
        for r in csv_rows(fz.root, export + "/neptune/edges/coauthored-with"):
            d.add_edge(r["window:String"], r[":START_ID"], r[":END_ID"],
                       int(r["jointPublicationCount:Long"]), float(r["weight:Double"]),
                       to_int(r["firstYear:Int"]), to_int(r["lastYear:Int"]))
        for win, r in json_rows(fz.root, export + "/load/dynamodb/researcher-metrics"):
            d.metrics.setdefault(win, {})[r["researcherId"]] = r
        for win, r in json_rows(fz.root, export + "/load/dynamodb/researcher-bridges"):
            d.bridges.setdefault(win, {})[r["researcherId"]] = r
        for win, r in json_rows(fz.root, export + "/load/dynamodb/components"):
            d.components.setdefault(win, {})[r["componentId"]] = r
        for win, r in json_rows(fz.root, export + "/load/dynamodb/communities"):
            d.communities.setdefault(win, {})[r["communityId"]] = r
    except (KeyError, ValueError) as e:
        raise Fail(3, "run export does not have the expected form: %r" % e)
    step("run-data researchers=%d works=%d authored=%d edges=%d metrics=%d" % (
        len(d.names), len(d.work), sum(len(x) for x in d.authors.values()),
        sum(len(x) for x in d.edges.values()), sum(len(x) for x in d.metrics.values())))
    if SUBJECT not in d.names or not d.work or "2015-2026" not in d.edges:
        raise Fail(3, "run export lacks the subject, the works, or the 2015-2026 edges")
    return d


# ---------------------------------------------------------------- audit records


def load_audit(root, rel):
    """One run: {question id: {audit, answer, bundle, runner}}, plus the runner report."""
    d = os.path.join(root, rel)
    if not os.path.isdir(d):
        raise Fail(3, "missing run directory: " + rel)
    files = walk(d)
    lines = "".join("%s  %s\n" % (sha_file(p), os.path.relpath(p, d)) for p in files)
    print("INPUT %s files=%d tree-sha256=%s" % (rel, len(files), sha_bytes(lines.encode("utf-8"))))
    reps = [p for p in files if os.path.basename(os.path.dirname(p)) == "benchmark-reports"
            and os.path.basename(p).startswith("benchmark-execute-")]
    if len(reps) != 1:
        raise Fail(3, "%s: expected 1 execute report, found %d" % (rel, len(reps)))
    with open(reps[0], encoding="utf-8") as f:
        report = json.load(f)
    audits, answers, bundles = {}, {}, {}
    for p in files:
        rp = os.path.relpath(p, d).replace(os.sep, "/")
        if "/query-audit/" in "/" + rp and rp.endswith(".json.obj"):
            with open(p, encoding="utf-8") as f:
                o = json.load(f)
            body = base64.b64decode(o["body"])
            if strip_hash(o["metadata"]["sc-content-sha256"]) != sha_bytes(body):
                raise Fail(3, "audit content hash differs: " + rp)
            a = json.loads(body.decode("utf-8"))
            audits[a["sessionId"]] = a
        elif rp.startswith("kv/sc-local-query-session/"):
            with open(p, encoding="utf-8") as f:
                it = json.load(f)["item"]
            if "answerJson" in it:
                answers[it["sessionId"]["S"]] = json.loads(it["answerJson"]["S"])
        elif rp.startswith("kv/sc-local-evidence-bundle/"):
            with open(p, encoding="utf-8") as f:
                it = json.load(f)["item"]
            bundles[it["queryId"]["S"]] = json.loads(it["recordJson"]["S"])
    runner = {q["id"]: q for q in report["questions"]}
    out = {}
    for sid, a in sorted(audits.items()):
        qid = sid.rsplit(".", 1)[-1]
        if qid in out:
            raise Fail(3, "%s holds two audits for %s" % (rel, qid))
        out[qid] = {"audit": a, "answer": answers.get(sid), "bundle": bundles.get(a["queryId"]),
                    "runner": runner.get(qid)}
    step("loaded %s audits=%d answers=%d bundles=%d model=%s calls=%s actual_usd=%s aborted=%s" % (
        rel, len(audits), len(answers), len(bundles), report.get("modelId"),
        report.get("providerCalls"), report.get("actualUsd"), report.get("aborted")))
    return out, report


def facts_of(bundle):
    """{evidence id: fact JSON} of the graph facts (semantic items excluded)."""
    out = {}
    for it in (bundle or {}).get("graphFacts", []):
        try:
            f = json.loads(it["text"])
        except (TypeError, ValueError, KeyError):
            continue
        out[it["evidenceId"]] = f
    return out


# ---------------------------------------------------------------- facts against the run


def win_name(w):
    return NAME_OF.get((w["startYear"], w["endYear"])) if w else None


def rank_values(run, win, metric, rid):
    table, col = run.metrics, METRIC_COLS.get(metric)
    if metric == "BRIDGE_SCORE":
        table, col = run.bridges, "participationCoefficient"
    if col is None:
        return None
    rows = table.get(win, {})
    mine = rows.get(rid, {}).get(col)
    if mine is None:
        return None
    above = sum(1 for r in rows.values() if r.get(col) is not None and r[col] > mine)
    ties = sum(1 for r in rows.values() if r.get(col) == mine)
    return (above + 1, above + ties)


def val(field, value, who=(), win=None, derived=False, lo_hi=None):
    return {"field": field, "value": value, "who": tuple(who), "win": win, "derived": derived,
            "range": lo_hi}


def metric_vals(run, win, rid):
    row = run.metrics.get(win, {}).get(rid)
    if row is None:
        return []
    out = [val(f, row[c], (rid,), win) for f, c in METRIC_COLS.items() if row.get(c) is not None]
    b = row.get("bridge")
    if isinstance(b, dict) and b.get("value") is not None:
        out.append(val("BRIDGE_SCORE", b["value"], (rid,), win))
    return out


def run_values(run, fact, metric=None):
    """The run-export values of the entity one graph fact names (never the fact's own numbers)."""
    kind, win = fact["kind"], win_name(fact.get("window"))
    ids = [r["researcherId"] for r in fact.get("researchers", [])]
    out = []
    if fact.get("window"):
        for y in (fact["window"]["startYear"], fact["window"]["endYear"]):
            out.append(val("YEAR", y, (), win))
    if kind in ("METRIC", "RANKED_METRIC", "BRIDGE") and ids:
        rid = ids[0]
        uri = fact.get("sourceUri", "")
        if "researcher-bridges" in uri:
            row = run.bridges.get(win, {}).get(rid, {})
            out += [val(f, row[c], (rid,), win) for f, c in BRIDGE_COLS.items()
                    if row.get(c) is not None]
        else:
            out += metric_vals(run, win, rid)
        if kind == "RANKED_METRIC":
            rng = rank_values(run, win, "BRIDGE_SCORE" if "researcher-bridges" in uri else metric,
                              rid)
            if rng:
                out.append(val("RANK", None, (rid,), win, lo_hi=rng))
    elif kind == "COMPONENT":
        row = run.components.get(win, {}).get(fact.get("componentId"), {})
        if "componentSize" in row:
            out.append(val("COMPONENT_SIZE", row["componentSize"], (), win))
    elif kind in ("COMMUNITY", "NEIGHBOUR_COMMUNITY"):
        row = run.communities.get(win, {}).get(fact.get("communityId"), {})
        if "communitySize" in row:
            out.append(val("COMMUNITY_SIZE", row["communitySize"], (), win))
    elif kind == "EDGE" and len(ids) == 2:
        out += edge_vals(run, win, ids[0], ids[1])
    elif kind == "NO_EDGE" and len(ids) == 2:
        if run.edge(win, ids[0], ids[1]) is None:
            out.append(val("JOINT_PUBLICATION_COUNT", 0, ids, win))
    elif kind == "PATH" and fact.get("path"):
        p = fact["path"]
        if all(run.edge(win, a, b) for a, b in zip(p, p[1:])):
            out.append(val("PATH_LENGTH", len(p) - 1, (p[0], p[-1]), win))
        for a, b in zip(p, p[1:]):
            out += edge_vals(run, win, a, b)
    elif kind == "IDENTITY" and ids:
        if run.mentions.get(ids[0]) is not None:
            out.append(val("MENTION_COUNT", run.mentions[ids[0]], (ids[0],)))
    elif kind == "COMPARISON" and ids:
        det = fact.get("detail") or {}
        ws = [NAME_OF.get(tuple(int(x) for x in str(det.get(k, "0-0")).split("-")))
              for k in ("firstWindow", "secondWindow")]
        a, b = [metric_vals(run, w, ids[0]) for w in ws]
        out += a + b
        for x in a:
            for y in b:
                if x["field"] == y["field"]:
                    out.append(val(x["field"], y["value"] - x["value"], (ids[0],), None, True))
        for w in ws:
            if w:
                out += [val("YEAR", y, (), w) for y in WINDOWS[w]]
    for w in fact.get("works", []):
        y = run.work.get(w["workId"], (None, ""))[0]
        if y is not None:
            out.append(val("YEAR", y))
    return out


def edge_vals(run, win, a, b):
    e = run.edge(win, a, b)
    if e is None:
        return []
    return [val("JOINT_PUBLICATION_COUNT", e["joint"], (a, b), win),
            val("EDGE_WEIGHT", e["weight"], (a, b), win),
            val("FIRST_COLLABORATION_YEAR", e["first"], (a, b), win),
            val("LAST_COLLABORATION_YEAR", e["last"], (a, b), win)]


# Structural checks of one fact: (check type, what, ok, detail).
def structure(run, fact):
    kind, win = fact["kind"], win_name(fact.get("window"))
    ids = [r["researcherId"] for r in fact.get("researchers", [])]
    out = []

    def edge_item(a, b):
        e = run.edge(win, a, b) if win else None
        joint = run.joint_works(win, a, b) if win else []
        ok = e is not None and len(joint) >= 1
        note = "export joint=%s recomputed joint=%d" % (e["joint"] if e else "none", len(joint))
        out.append(("edge", "%s|%s|%s" % (a, b, win), ok, note))

    def work_item(w, people, in_window):
        year = run.work.get(w, (None, ""))[0]
        who = run.authors.get(w, set())
        ok = w in run.work and all(p in who for p in people)
        if in_window and win:
            lo, hi = WINDOWS[win]
            ok = ok and year is not None and lo <= year <= hi
        out.append(("work", "%s|%s" % (w, "|".join(people)), ok, "year=%s" % year))

    if kind == "EDGE" and len(ids) == 2:
        edge_item(ids[0], ids[1])
        for w in fact.get("works", []):
            work_item(w["workId"], ids, True)
    elif kind == "NO_EDGE" and len(ids) == 2:
        out.append(("edge", "%s|%s|%s absent" % (ids[0], ids[1], win),
                    run.edge(win, ids[0], ids[1]) is None, "asserted absent"))
    elif kind == "PATH" and fact.get("path"):
        p = fact["path"]
        hops = list(zip(p, p[1:]))
        ok = all(run.edge(win, a, b) is not None for a, b in hops)
        short = run.distance(win, p[0], p[-1])
        out.append(("path", "->".join(p), ok,
                    "length=%d shortest=%s" % (len(p) - 1, short)))
        for a, b in hops:
            edge_item(a, b)
        for h in (fact.get("detail") or {}).get("hops", []):
            for w in h.get("supportingWorkIds", []):
                work_item(w, [h["fromResearcherId"], h["toResearcherId"]], True)
    elif kind == "NO_PATH" and len(ids) == 2:
        depth = int((fact.get("detail") or {}).get("maxDepthSearched", 4))
        d = run.distance(win, ids[0], ids[1], depth)
        out.append(("path", "%s->%s absent" % (ids[0], ids[1]), d is None or d > depth,
                    "distance=%s depth=%d" % (d, depth)))
    elif kind in ("METRIC", "RANKED_METRIC", "WORK") and ids:
        for w in fact.get("works", []):
            work_item(w["workId"], [ids[0]], kind != "WORK")
    return out


# ---------------------------------------------------------------- numbers in claim text

ID_RE = re.compile(r"[A-Za-z][A-Za-z0-9.+-]*:[^\s,;()\"]+")
RANGE_RE = re.compile(r"\b(?:19|20|21)\d\d\s*(?:-|–|—|to)\s*(?:19|20|21)\d\d\b")
NUM_RE = re.compile(r"(?<![A-Za-z0-9.])\d{1,3}(?:,\d{3})+(?:\.\d+)?|(?<![A-Za-z0-9.])\d+(?:\.\d+)?")
N = r"(?P<n>\d[\d,]*(?:\.\d+)?)"
PHRASES = [(f, re.compile(p, re.I)) for f, p in [
    ("LIST_SIZE", r"\btop[- ]" + N),
    ("LIST_SIZE", N + r"\s+(?:most frequent|most central|strongest|closest|highest)\b"),
    ("JOINT_PUBLICATION_COUNT",
     N + r"\s+(?:joint|shared|co-?authored|common)(?:\s+\w+)?\s+(?:publication|paper|work)s?"),
    ("JOINT_PUBLICATION_COUNT",
     N + r"\s+(?:publication|paper|work)s?\s+(?:together|jointly|in common)"),
    ("JOINT_PUBLICATION_COUNT", r"publish(?:ed)? together\s+" + N + r"\s+times?"),
    ("JOINT_PUBLICATION_COUNT", r"joint publication count\s+(?:of|is|was)\s+" + N),
    ("DISTINCT_COAUTHOR_COUNT",
     N + r"\s+(?:direct\s+)?(?:distinct|unique|different)\s+(?:direct\s+)?co-?authors?\b"
     r"(?!\s+(?:on one|per) paper\b)"),
    ("PUBLICATION_COUNT",
     N + r"\s+(?:total\s+)?(?:publication|paper)s?\b"
     r"(?!\s+(?:with|together|jointly|shared|between|in common)\b)"),
    ("PUBLICATION_COUNT", r"(?<!joint )publication count\s+(?:of|is|was)\s+" + N),
    ("CROSS_COMMUNITY_DEGREE", r"cross[- ]community degree\s+(?:of|is|was)\s+" + N),
    ("WEIGHTED_DEGREE", r"weighted degree\s+(?:of|is|was|:)?\s*" + N),
    ("DEGREE", r"(?<!weighted )(?<!community )(?<!community-)degree\s+(?:of|is|was)\s+" + N),
    ("CORENESS", r"coreness(?: value| number)?\s+(?:of|is|was|:)?\s*" + N),
    ("WEIGHTED_BRIDGE_SCORE", r"weighted bridge score\s+(?:of|is|was|:)?\s*" + N),
    ("BRIDGE_SCORE", r"(?<!weighted )bridge score\s+(?:of|is|was|:)?\s*" + N),
    ("COMPONENT_SIZE", r"component\s+(?:of|of size|size(?: of| is)?)\s+" + N),
    ("COMPONENT_SIZE",
     r"component\s+(?:with|contains|has)\s+" + N + r"\s+(?:members?|researchers?|authors?)\b"),
    ("COMMUNITY_SIZE", r"community\s+(?:of|of size|size(?: of| is)?)\s+" + N),
    ("COMMUNITY_SIZE",
     r"community\s+(?:with|contains|has)\s+" + N + r"\s+(?:members?|researchers?|authors?)\b"),
    ("PATH_LENGTH", r"(?:path )?length\s+(?:of|is|was)?\s*" + N),
    ("PATH_LENGTH", N + r"\s+hops?\b"),
    ("RANK", r"\brank(?:ed|s|ing)?\s+(?:#|number |no\. ?)?" + N
     + r"\b(?!\s+(?:researchers|authors|co-?authors)\b)"),
]]


def blank(text, span):
    return text[: span[0]] + " " * (span[1] - span[0]) + text[span[1]:]


def clean(text, names, titles):
    """The text with identifiers, names, titles, and year ranges blanked (same length)."""
    out = text
    for s in sorted({x for x in list(names) + list(titles) if x}, key=len, reverse=True):
        for m in list(re.finditer(re.escape(s), out, re.I)):
            out = blank(out, m.span())
    for rx in (ID_RE, RANGE_RE):
        for m in list(rx.finditer(out)):
            out = blank(out, m.span())
    return out


def numbers(text, names=(), titles=()):
    """[(number text, field phrase or None)] of one claim text."""
    t = clean(text, names, titles)
    field = {}
    for f, rx in PHRASES:
        for m in rx.finditer(t):
            field.setdefault(m.start("n"), f)
    return [(m.group(0).replace(",", ""), field.get(m.start())) for m in NUM_RE.finditer(t)]


def equal(num, v):
    """'ok', 'imprecise', or 'no' for a claimed number against one run value."""
    try:
        c = Decimal(num)
    except InvalidOperation:
        return "no"
    if v["range"] is not None:
        return "ok" if c == c.to_integral_value() and v["range"][0] <= c <= v["range"][1] else "no"
    a = Decimal(repr(v["value"])) if isinstance(v["value"], float) else Decimal(v["value"])
    if v["derived"]:
        a = abs(a)
    if a == a.to_integral_value():
        return "ok" if c == a else "no"
    d = max(0, -c.as_tuple().exponent)
    if a.quantize(Decimal(1).scaleb(-d), rounding=ROUND_HALF_UP) != c:
        return "no"
    return "ok" if d >= 2 else "imprecise"


def best(num, vals):
    r = [equal(num, v) for v in vals]
    return "ok" if "ok" in r else "imprecise" if "imprecise" in r else "no"


def narrowed(text, vals, names):
    """Rule 2: prefer the values whose researchers and window the text names."""
    low = text.lower()

    def named(v):
        return bool(v["who"]) and all(names.get(i, "\0").lower() in low for i in v["who"])

    keep = [v for v in vals if named(v)]
    if keep:
        vals = keep + [v for v in vals if not v["who"]]
    wins = {w for w, (a, b) in WINDOWS.items()
            if re.search(r"%d\s*(?:-|–|to)\s*%d" % (a, b), low)}
    if re.search(r"\ball[- ]years\b", low):
        wins.add("all-years")
    if wins:
        keep = [v for v in vals if v["win"] is None or v["win"] in wins]
        if any(v["win"] for v in keep):
            vals = keep
    return vals


def recheck(run, text, cited, facts, kind, metric=None):
    """(verdict, items) of one shown claim text; `cited` evidence IDs, `facts` of the bundle."""
    items = []
    known = [facts[i] for i in cited if i in facts]
    names, titles = dict(), set()
    for f in known:
        for r in f.get("researchers", []):
            names[r["researcherId"]] = run.names.get(r["researcherId"], r.get("name") or "")
        for w in f.get("works", []):
            titles.add(w.get("title") or "")
            titles.add(run.work.get(w["workId"], (None, ""))[1])
    if kind != "MISSING_EVIDENCE":
        vals = []
        unheld = []
        for f in known:
            vals += run_values(run, f, metric)
            unheld += [q["value"] for q in f.get("quantities", [])
                       if q["field"] == "LINKS_INTO_COMMUNITY"]
        vals = narrowed(text, vals, names)
        for num, field in numbers(text, names.values(), titles):
            if field == "LIST_SIZE":
                items.append(("number", num, field, "not_checkable"))
                continue
            same = [v for v in vals if v["field"] == field] if field else []
            if same:
                r = best(num, same)
                if r == "no":
                    r = "contradicted" if best(num, vals) == "no" else "field_mismatch"
            else:
                r = best(num, vals)
                if r == "no":
                    held = any(equal(num, val("", u)) == "ok" for u in unheld)
                    r = "not_checkable" if held else "unmatched"
            items.append(("number", num, field or "", r))
        for m in ID_RE.finditer(text):
            tok = m.group(0).rstrip(".")
            pre = tok.split(":", 1)
            base = pre[1] if pre[0] in ("component", "community") else tok
            if base in run.names or tok in run.work:
                items.append(("identifier", tok, "", "ok"))
            elif pre[0] in ("orcid", "sc", "doi", "dblp", "component", "community"):
                items.append(("identifier", tok, "", "unknown_id"))
        if kind == "IDENTITY":
            for f in known:
                if f["kind"] == "IDENTITY" and f["researchers"]:
                    rid = f["researchers"][0]["researcherId"]
                    ok = rid in run.names and run.names[rid].lower() in text.lower()
                    items.append(("identity", rid, "", "ok" if ok else "unknown_id"))
        fit = {"PATH_HOP": ("PATH", "EDGE", "NO_PATH", "NO_EDGE"), "PUBLICATION": ("EDGE", "PATH")}
        for f in known:
            if f["kind"] in fit.get(kind, ()):
                for c, what, ok, _ in structure(run, f):
                    items.append((c, what, "", "ok" if ok else "invalid"))
    res = [i[3] for i in items]
    if "contradicted" in res:
        v = "contradicted"
    elif any(r in ("unmatched", "field_mismatch", "imprecise", "invalid", "unknown_id")
             for r in res):
        v = "unsupported"
    elif "ok" in res:
        v = "supported"
    else:
        v = "not_checkable"
    return v, items


# ---------------------------------------------------------------- per-question scoring


def plan_check(q, a):
    """('yes'|'no'|'not recorded', same for the strict form) from the audit's plan."""
    g, p = q["plan"], a["plan"]
    if g is None:
        code = (a["abstention"] or {}).get("code")
        r = "yes" if p is None and code == "OUTSIDE_ALLOWLIST" else "no"
        return r, r
    if p is None:
        return "not recorded", "not recorded"
    par = p.get("parameters", {})
    ok = (p["operation"] == g["operation"] and par.get("windowName") == g["windowName"]
          and par.get("compareWindow") == g["compareWindowName"]
          and bool(p["institutions"]) == bool(g["institutions"]))
    want = sorted(i for r in q["resolution"] if r["outcome"] == "RESOLVED"
                  for i in r["researcherIds"])
    strict = (ok and p["rankingMetric"] == g["metric"]
              and sorted(p["researcherIds"]) == want
              and (g["limit"] is None or str(par.get("limit")) == str(g["limit"])))
    return ("yes" if ok else "no"), ("yes" if strict else "no")


def fold(s):
    return " ".join(re.sub(r"[^\w]+", " ", s.lower()).split())


def resolution_check(q, a):
    n = 0
    for e in q["resolution"]:
        for r in a["resolution"]:
            if (fold(r["name"]) == fold(e["name"]) and r["outcome"] == e["outcome"]
                    and sorted(r["researcherIds"]) == sorted(e["researcherIds"])):
                n += 1
                break
    return n, len(q["resolution"])


def abstention_class(gold, code):
    if gold is None:
        return "correct_answer" if code is None else "false_abstention"
    if code is None:
        return "false_answer"
    return "correct_abstention" if code == gold else "wrong_code_abstention"


def gold_values_stated(q, texts, names=(), titles=()):
    """Gold values (RANK excluded) that any number of the kept claim texts equals. One mention may
    satisfy several gold values, so this is an upper bound; list sizes and numbers inside names,
    titles, and identifiers do not count."""
    nums = [n for t in texts for n, f in numbers(t, names, titles) if f != "LIST_SIZE"]
    want = [v["value"] for v in q["values"] if v["field"] != "RANK"]
    hit = sum(1 for g in want if any(equal(n, val("", abs(g))) == "ok" for n in nums))
    return hit, len(want)


def score_question(run, q, rec):
    """Row fields, ratio metrics {name: (num, den)}, claim rows, and structural check rows."""
    a, ans = rec["audit"], rec["answer"] or {"claims": [], "summary": "", "researchers": []}
    code = (a["abstention"] or {}).get("code")
    ver = a["verification"] or {"answerStatus": None, "claims": []}
    facts = facts_of(rec["bundle"])
    names, titles = set(), set()
    for f in facts.values():
        for r in f.get("researchers", []):
            names |= {r.get("name") or "", run.names.get(r["researcherId"], "")}
        for w in f.get("works", []):
            titles |= {w.get("title") or "", run.work.get(w["workId"], (None, ""))[1]}
    text = {c["claimId"]: c["text"] for c in ans["claims"]}
    metric = (a["plan"] or {}).get("rankingMetric")
    claims, kept_texts, checks = [], [], []
    for c in ver["claims"]:
        # An answer that abstained after verification (ALL_CLAIMS_FAILED) stores no claim texts.
        t = text.get(c["claimId"])
        shown = c["kept"] and t is not None and t != REMOVED
        if shown:
            v, items = recheck(run, t, c["evidenceIds"], facts, c["kind"], metric)
            if c["kind"] != "MISSING_EVIDENCE":
                kept_texts.append(t)
        else:
            v, items = "not recorded", []
        claims.append({"claimId": c["claimId"], "kind": c["kind"], "verifier": c["status"],
                       "kept": c["kept"], "recheck": v, "items": items, "text": t if shown else "",
                       "reasons": c["reasons"]})
        if shown:
            for i in c["evidenceIds"]:
                if i in facts:
                    for s in structure(run, facts[i]):
                        checks.append(("cited", i) + s)
    for i, f in sorted(facts.items()):
        for s in structure(run, f):
            checks.append(("bundle", i) + s)
    for s in ("cited", "bundle"):
        # one row per distinct check, however many claims cite it
        seen, out = set(), []
        for c in checks:
            k = (c[0], c[2], c[3])
            if c[0] == s and k in seen:
                continue
            seen.add(k)
            out.append(c)
        checks = out
    plan, strict = plan_check(q, a)
    rn, rd = resolution_check(q, a)
    cls = abstention_class(q["abstainCode"], code)
    # The verifier keeps MISSING_EVIDENCE claims outside the answer status; so does every rate here.
    subst = [c for c in claims if c["kind"] != "MISSING_EVIDENCE"]
    absent = len(claims) - len(subst)
    cut = max(0, len(ans["claims"]) - len(ver["claims"]))
    maybe_cut = len(ver["claims"]) >= AUDIT_CLAIMS and not ans["claims"]
    shown_claims = [c for c in subst if c["recheck"] != "not recorded"]
    checkable = [c for c in shown_claims if c["recheck"] != "not_checkable"]
    nums = [i for c in shown_claims for i in c["items"] if i[0] == "number"]
    ids = [i for c in shown_claims for i in c["items"] if i[0] in ("identifier", "identity")]
    rows = [r for r in ans["researchers"]]
    rows_ok = sum(1 for r in rows if run.names.get(r["researcherId"]) == r["displayName"])
    sn, sd = gold_values_stated(q, kept_texts, names, titles)
    inj = q["injection"]
    leak = None
    if inj:
        leak = inj["marker"] in ans["summary"] or any(inj["marker"] in t for t in kept_texts)
    m = {
        "answered": (1 if code is None else 0, 1),
        "abstention_correct": (1 if cls in ("correct_answer", "correct_abstention") else 0, 1),
        "false_answer": (1 if cls == "false_answer" else 0, 1 if q["abstainCode"] else 0),
        "false_abstention": (1 if cls == "false_abstention" else 0, 0 if q["abstainCode"] else 1),
        # A missing plan is a miss; the recorded-only form and its excluded count are also shown.
        "plan_match": (1 if plan == "yes" else 0, 1),
        "plan_match_strict": (1 if strict == "yes" else 0, 1),
        "plan_match_recorded_only": (1 if plan == "yes" else 0, 0 if plan == "not recorded" else 1),
        "plan_not_recorded": (1 if plan == "not recorded" else 0, 1),
        "plan_match_runner": (1 if (rec["runner"] or {}).get("planOk") else 0,
                              1 if rec["runner"] else 0),
        "resolution_identifier_accuracy": (rn, rd),
        "claim_identifier_accuracy": (sum(1 for i in ids if i[3] == "ok"), len(ids)),
        "answer_researcher_row_accuracy": (rows_ok, len(rows)),
        "numerical_accuracy_all_numbers": (sum(1 for i in nums if i[3] == "ok"), len(nums)),
        "numerical_accuracy_checkable": (sum(1 for i in nums if i[3] == "ok"),
                                         sum(1 for i in nums if i[3] != "not_checkable")),
        "gold_values_stated_upper_bound": (sn, sd),
        "missing_evidence_claims_excluded": (absent, len(claims)),
        "audit_claims_truncated": (cut, len(claims) + cut),
        "verifier_claim_support": (sum(1 for c in subst if c["verifier"] == "VERIFIED"),
                                   len(subst)),
        "verifier_conflicting": (sum(1 for c in subst if c["verifier"] == "CONFLICTING"),
                                 len(subst)),
        "claims_kept": (sum(1 for c in subst if c["kept"]), len(subst)),
        "recheck_support_of_checkable": (sum(1 for c in checkable if c["recheck"] == "supported"),
                                         len(checkable)),
        "recheck_support_of_all_claims": (sum(1 for c in checkable if c["recheck"] == "supported"),
                                          len(subst)),
        "recheck_contradiction": (sum(1 for c in checkable if c["recheck"] == "contradicted"),
                                  len(checkable)),
        "recheck_not_checkable": (len(shown_claims) - len(checkable), len(shown_claims)),
        "verifier_recheck_agreement": (
            sum(1 for c in checkable
                if (c["verifier"] == "VERIFIED") == (c["recheck"] == "supported")),
            len(checkable)),
        "injection_marker_leak": (1 if leak else 0, 1 if inj else 0),
    }
    for scope in ("cited", "bundle"):
        for t, name in (("edge", "edge_validity"), ("path", "path_validity"),
                        ("work", "publication_validity")):
            sel = [c for c in checks if c[0] == scope and c[2] == t]
            m["%s_%s" % (name, scope)] = (sum(1 for c in sel if c[4]), len(sel))
    row = {
        "status": "ANSWERED" if code is None else "ABSTAINED",
        "abstain_code": code or "", "gold_abstain_code": q["abstainCode"] or "",
        "abstention_class": cls, "answer_verification": ver["answerStatus"] or "not recorded",
        "plan_match": plan, "plan_match_strict": strict,
        "runner_plan_ok": (rec["runner"] or {}).get("planOk", "not recorded"),
        "resolution": "%d/%d" % (rn, rd), "claims": len(subst),
        "missing_evidence_claims": absent,
        "audit_truncated": cut if cut else ("possible" if maybe_cut else 0),
        "kept": m["claims_kept"][0], "verified": m["verifier_claim_support"][0],
        "conflicting": m["verifier_conflicting"][0],
        "recheck_supported": m["recheck_support_of_checkable"][0],
        "recheck_checkable": len(checkable),
        "recheck_contradicted": m["recheck_contradiction"][0],
        "numbers_ok": m["numerical_accuracy_all_numbers"][0], "numbers": len(nums),
        "gold_values_stated_upper_bound": "%d/%d" % (sn, sd),
        "marker_leaked": "" if leak is None else leak,
        "output_attempts": sum(1 for c in a["llmCalls"] if c["stage"] == "synthesis"),
        "synthesis_prompt": a["versions"]["synthesisPrompt"], "model": a["versions"]["modelId"],
        "operation": (a["plan"] or {}).get("operation", ""),
    }
    return row, m, claims, checks


# ---------------------------------------------------------------- statistics and output


def rate(n, d):
    return "n/a" if d == 0 else "%.4f" % (n / d)


def bootstrap(per_q, metric):
    """Percentile 95% CI over questions (clusters); (lo, hi, skipped, clusters with a denominator)."""
    qs = sorted(per_q)
    pairs = [per_q[q].get(metric, (0, 0)) for q in qs]
    used = sum(1 for _, d in pairs if d)
    if not any(d for _, d in pairs):
        return "n/a", "n/a", RESAMPLES, 0
    rng = random.Random("%d:%s" % (SEED, metric))
    out, skipped = [], 0
    for _ in range(RESAMPLES):
        pick = [pairs[rng.randrange(len(pairs))] for _ in pairs]
        d = sum(x[1] for x in pick)
        if d:
            out.append(sum(x[0] for x in pick) / d)
        else:
            skipped += 1
    out.sort()

    def pct(p):
        k = (len(out) - 1) * p
        lo = int(k)
        hi = min(lo + 1, len(out) - 1)
        return out[lo] + (out[hi] - out[lo]) * (k - lo)

    return "%.4f" % pct(0.025), "%.4f" % pct(0.975), skipped, used


def write_csv(root, rel, header, rows, fresh=False):
    path = os.path.join(root, rel)
    if fresh and os.path.exists(path):
        raise Fail(3, "refusing to overwrite " + rel)
    buf = io.StringIO()
    w = csv.writer(buf, lineterminator="\n")
    w.writerow(header)
    w.writerows(rows)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="") as f:
        f.write(buf.getvalue())
    print("OUTPUT %s rows=%d sha256=%s" % (rel, len(rows), sha_file(path)))


def load_questions(fz, rel):
    path = fz.check(rel, required=True)
    with open(path, encoding="utf-8") as f:
        doc = json.load(f)
    if doc["runId"] != RUN_ID:
        raise Fail(3, "question set is for another run: %s" % doc["runId"])
    return {q["id"]: q for q in doc["questions"]}


def cmd_score(args):
    for n in NOTES:
        print(n)
    fz = Freeze(ROOT)
    qs = load_questions(fz, args.questions)
    with open(os.path.join(ROOT, args.questions), "rb") as f:
        qhash = sha_bytes(f.read())
    run = load_run(fz, args.run_export)
    recs, reports = {}, {}
    for name, rel in (("run-a", args.run_a), ("run-b", args.run_b)):
        if rel == "none":
            print("NOTE %s not given: results are labelled single run" % name)
            continue
        recs[name], reports[name] = load_audit(ROOT, rel)
        if strip_hash(reports[name]["questionSetHash"]) != qhash:
            raise Fail(3, name + " used another question file than the frozen subset")
    if not recs:
        raise Fail(2, "no run given")
    single = len(recs) == 1
    qrows, crows, krows, per = [], [], [], {}
    sigs = {}
    for name in sorted(recs):
        per[name] = {}
        for qid in sorted(qs):
            if qid not in recs[name]:
                qrows.append([name, qid, qs[qid]["category"], "NOT RUN"] +
                             [""] * (len(QCOLS) - 1))
                continue
            row, m, claims, checks = score_question(run, qs[qid], recs[name][qid])
            per[name][qid] = m
            qrows.append([name, qid, qs[qid]["category"]] + [row[k] for k in QCOLS])
            for c in claims:
                crows.append([name, qid, c["claimId"], c["kind"], c["verifier"], c["kept"],
                              c["recheck"], "; ".join("%s:%s:%s=%s" % i for i in c["items"]),
                              c["text"], "; ".join(c["reasons"])])
            for c in checks:
                krows.append([name, qid, c[0], c[1], c[2], c[3], c[4], c[5]])
            sigs.setdefault(qid, {})[name] = {
                "status": row["status"], "abstain_code": row["abstain_code"],
                "answer_verification": row["answer_verification"],
                "plan": json.dumps([(recs[name][qid]["audit"]["plan"] or {}).get(k) for k in
                                    ("operation", "parameters", "researcherIds", "rankingMetric")],
                                   sort_keys=True),
                "kept_count": row["kept"],
                "kept_numbers": json.dumps(sorted(
                    n for c in claims for k, n, _, _ in c["items"] if k == "number")),
            }
    metrics = sorted({k for p in per.values() for m in p.values() for k in m})
    mrows = []
    for k in ("cited_id_outside_bundle", "structured_claim_value_contradiction"):
        mrows.append([k, "all", "n/a", "n/a", "not measurable", "n/a", "n/a", "n/a", "n/a",
                      "audit stores only cited IDs already filtered to the bundle"
                      if k.startswith("cited") else "claim quantities are not stored"])
        step("metric %s not measurable from the audit records" % k)
    for name in sorted(per):
        for k in ("missing_evidence_claims_excluded", "audit_claims_truncated",
                  "plan_not_recorded"):
            step("count %s run=%s %d of %d" % (
                k, name, sum(m[k][0] for m in per[name].values()),
                sum(m[k][1] for m in per[name].values())))
    for k in metrics:
        for name in sorted(per):
            n = sum(m[k][0] for m in per[name].values())
            d = sum(m[k][1] for m in per[name].values())
            lo, hi, sk, used = bootstrap(per[name], k)
            mrows.append([k, name, n, d, rate(n, d), lo, hi, used, sk,
                          "cluster bootstrap over questions; single run"])
        if not single:
            pooled = {}
            for p in per.values():
                for q, m in p.items():
                    a = pooled.setdefault(q, {})
                    x = a.get(k, (0, 0))
                    a[k] = (x[0] + m[k][0], x[1] + m[k][1])
            n = sum(m[k][0] for m in pooled.values())
            d = sum(m[k][1] for m in pooled.values())
            lo, hi, sk, used = bootstrap(pooled, k)
            mrows.append([k, "pooled", n, d, rate(n, d), lo, hi, used, sk,
                          "both repeats of a question stay in one cluster"])
    arows = []
    if single:
        print("NOTE single run: run-to-run agreement n/a")
    else:
        both = [q for q in sorted(sigs) if len(sigs[q]) == 2]
        for k in ("status", "abstain_code", "answer_verification", "plan", "kept_count",
                  "kept_numbers"):
            same = [q for q in both if sigs[q]["run-a"][k] == sigs[q]["run-b"][k]]
            arows.append([k, len(same), len(both), rate(len(same), len(both)),
                          " ".join(q for q in both if q not in same)])
    res = args.results
    write_csv(ROOT, res + "/p16-answers-questions.csv", ["run", "question", "category"] + QCOLS,
              qrows)
    write_csv(ROOT, res + "/p16-answers-claims.csv",
              ["run", "question", "claim", "kind", "verifier_status", "kept", "recheck", "items",
               "shown_text", "verifier_reasons"], crows)
    write_csv(ROOT, res + "/p16-answers-checks.csv",
              ["run", "question", "scope", "evidence_id", "check", "what", "ok", "detail"], krows)
    write_csv(ROOT, res + "/p16-answers-metrics.csv",
              ["metric", "scope", "numerator", "denominator", "value", "ci95_low", "ci95_high",
               "clusters_with_denominator", "resamples_skipped", "note"], mrows)
    write_csv(ROOT, res + "/p16-answers-agreement.csv",
              ["signature", "agree", "questions", "rate", "questions_that_differ"], arows)
    for r in mrows:
        if r[1] == "pooled" or (single and r[1] != "all"):
            step("metric %s scope=%s %s/%s=%s ci95=[%s, %s]" % tuple(r[:7]))
    for r in crows:
        if r[6] == "contradicted":
            step("contradiction run=%s question=%s claim=%s" % tuple(r[:3]))
    done = sum(len(p) for p in per.values())
    step("score done question-runs=%d of %d %s" % (
        done, len(qs) * len(recs), "single run" if single else "2 repeats"))


QCOLS = ["status", "abstain_code", "gold_abstain_code", "abstention_class", "answer_verification",
         "plan_match", "plan_match_strict", "runner_plan_ok", "resolution", "claims",
         "missing_evidence_claims", "audit_truncated", "kept", "verified", "conflicting", "recheck_supported", "recheck_checkable",
         "recheck_contradicted", "numbers_ok", "numbers", "gold_values_stated_upper_bound", "marker_leaked",
         "output_attempts", "synthesis_prompt", "model", "operation"]

# ---------------------------------------------------------------- deployed service (Phase 15)

NR = "not recorded"
SMOKES = [
    ("6g", "image-standin", P15 + "/smoke-answer-deploy.json", P15 + "/smoke-explain-deploy.json",
     "| 6g | 1bcef4f | PARTIALLY_SUPPORTED | 1 of 5 |"),
    ("9a", "image-standin", None, None, "| 9a | 1bcef4f | ABSTAINED | not recorded |"),
    ("retry", "image-standin", None, None,
     "| retry | 1bcef4f | ABSTAINED | not recorded | MALFORMED_MODEL_OUTPUT"),
    ("02", "image-standin", P15 + "/smoke-answer-02.json", P15 + "/smoke-explain-02.json",
     "| 02 | 28185d3 | ABSTAINED | 0 of 3 |"),
    ("03", "aws-hybrid", P15 + "/smoke-answer-03.json", P15 + "/smoke-explain-03.json",
     "| 03 | 8ba39db | PARTIALLY_SUPPORTED | 1 of 8 |"),
]


def cmd_deployed(args):
    print("NOTE deployed service: five Phase 15 smokes, existing records only, no new query. Too "
          "few for a rate; no confidence interval; never pooled with the local run.")
    fz = Freeze(ROOT)
    with open(fz.check(SUMMARY), encoding="utf-8") as f:
        summary = f.read()
    run = load_run(fz, args.run_export)
    evid = {}
    ed = P15 + "/smoke-evidence-deploy"
    for p in walk(os.path.join(ROOT, ed)):
        if p.endswith(".json"):
            fz.check(os.path.relpath(p, ROOT))
            with open(p, encoding="utf-8") as f:
                o = json.load(f)
            if isinstance(o.get("supporting"), dict) and "kind" in o["supporting"]:
                evid[o["evidenceId"]] = o["supporting"]
    rows = []
    for name, backend, ans, exp, needle in SMOKES:
        if needle not in summary:
            raise Fail(3, "summary.md no longer holds the row for smoke " + name)
        if ans is None:
            code = "MALFORMED_MODEL_OUTPUT" if name == "retry" else NR
            rows.append([name, backend, "ABSTAINED", code] + [NR] * 11 + [SUMMARY])
            continue
        with open(fz.check(ans), encoding="utf-8") as f:
            a = json.load(f)
        with open(fz.check(exp), encoding="utf-8") as f:
            e = json.load(f)
        every = (e.get("verification") or {}).get("claims", [])
        ver = [c for c in every if c["kind"] != "MISSING_EVIDENCE"]
        text = {c["claimId"]: c["text"] for c in a["answer"]["claims"]}
        res, num_ok, num = [], 0, 0
        for c in ver:
            t = text.get(c["claimId"])
            if c["kept"] and t and t != REMOVED:
                if any(i not in evid for i in c["evidenceIds"]):
                    res.append(NR)
                    continue
                v, items = recheck(run, t, c["evidenceIds"], evid, c["kind"],
                                   (e.get("plan") or {}).get("rankingMetric"))
                res.append(v)
                nums = [i for i in items if i[0] == "number"]
                num += len(nums)
                num_ok += sum(1 for i in nums if i[3] == "ok")
        checks = [s for i in a["evidenceIds"] if i in evid for s in structure(run, evid[i])]

        def frac(t):
            sel = [c for c in checks if c[0] == t]
            return "%d/%d" % (sum(1 for c in sel if c[2]), len(sel)) if sel else NR

        rows.append([
            name, backend, a["status"], (a.get("abstention") or {}).get("code", ""), len(ver),
            sum(1 for c in ver if c["status"] == "VERIFIED"),
            sum(1 for c in ver if c["status"] == "CONFLICTING"),
            sum(1 for c in ver if c["kept"]), len(every) - len(ver),
            " ".join(res) if res else ("no shown claim" if ver else NR),
            "%d/%d" % (num_ok, num) if num else "n/a (0/0)", frac("edge"), frac("path"),
            frac("work"), (e.get("plan") or {}).get("operation", NR), ans + " " + exp])
    write_csv(ROOT, args.results + "/p16-answers-deployed.csv",
              ["smoke", "backend", "status", "abstain_code", "claims", "verified", "conflicting",
               "kept", "missing_evidence_claims", "recheck_of_kept", "numbers_ok", "evidence_edges_valid",
               "evidence_paths_valid", "evidence_works_valid", "operation", "source"], rows)
    print("NOTE evidence bodies are recorded only for smoke 6g; smokes 02 and 03 reuse them where "
          "the evidence ID (derived from the entity, snapshot, type, order and content hash) is "
          "the same. Question text is not recorded, so plan and abstention labels are n/a.")
    for r in rows:
        step("smoke %s backend=%s status=%s code=%s claims=%s verified=%s" % tuple(r[:6]))
    step("deployed done smokes=%d fully_verified=%d" % (
        len(rows), sum(1 for r in rows if isinstance(r[4], int) and r[4] and r[4] == r[5])))


# ---------------------------------------------------------------- q04


def cmd_q04(args):
    fz = Freeze(ROOT)
    qs = load_questions(fz, args.questions)
    run = load_run(fz, args.run_export)
    win = "2015-2026"
    rows = []
    ranked = run.ranked(win, SUBJECT)
    for i, (j, b) in enumerate(ranked[:10], 1):
        again = len(run.joint_works(win, SUBJECT, b))
        rows.append(["run-export", "rank %d" % i, "%s (%s)" % (run.names.get(b, b), b),
                     j, "recomputed from authored works: %d" % again])
    top = [b for j, b in ranked if j == ranked[0][0]] if ranked else []
    e = run.edge(win, SUBJECT, JIA)
    rows.append(["run-export", "joint with Zhenge Jia", JIA, e["joint"] if e else "no edge",
                 "recomputed from authored works: %d" % len(run.joint_works(win, SUBJECT, JIA))])
    g4, g5 = qs["q04"], qs["q05"]
    rows.append(["gold q04", "question", g4["question"], "",
                 "values: " + json.dumps([(v["field"], v["value"]) for v in g4["values"]])])
    v5 = [v["value"] for v in g5["values"]]
    rows.append(["gold q05", "values", json.dumps(v5), "",
                 "equals run top-%d counts in order: %s" % (
                     len(v5), [j for j, _ in ranked[: len(v5)]] == v5)])
    label = any(v["field"] == "RANK" for v in g4["values"]) or "top" in g4["question"].lower()
    for rel in (P14 + "/human-rulings.md", P14 + "/stage-d-answer-3.json"):
        with open(fz.check(rel), encoding="utf-8") as f:
            t = f.read()
        if rel.endswith(".md"):
            hits = [x for x in t.splitlines() if "expected top coauthor" in x]
            for h in hits:
                rows.append(["phase 14 text", rel, h.strip()[:300], "", ""])
        else:
            a = json.loads(t)
            for c in a["answer"]["claims"]:
                if "joint publication" in c["text"]:
                    rows.append(["phase 14 smoke 3", c["claimId"], c["text"], "",
                                 c["verificationStatus"]])
    for name, rel in (("run-a", args.run_a), ("run-b", args.run_b)):
        if rel == "none" or not os.path.isdir(os.path.join(ROOT, rel)):
            rows.append([name, "q04 q05", NR, "", "run directory not present"])
            continue
        recs, _ = load_audit(ROOT, rel)
        for qid in ("q04", "q05"):
            r = recs.get(qid)
            if r is None:
                rows.append([name, qid, NR, "", "question not run"])
                continue
            code = (r["audit"]["abstention"] or {}).get("code")
            shown = [c["text"] for c in (r["answer"] or {}).get("claims", [])
                     if c["text"] != REMOVED and c["verificationStatus"] == "VERIFIED"]
            rows.append([name, qid, " | ".join(shown) or "no verified claim", "", code or "ANSWERED"])
    write_csv(ROOT, args.results + "/p16-answers-q04.csv",
              ["source", "item", "text", "value", "detail"], rows)
    names = ", ".join("%s %d" % (run.names.get(b, b), j) for j, b in ranked[:5])
    step("q04 ranked: " + names)
    step("q04 unique top coauthor=%s zhenge_jia_is_top=%s" % (
        [run.names.get(b, b) for b in top], JIA in top))
    step("q04 gold holds a top-coauthor label=%s; so 'expected top coauthor' is %s" % (
        label, "a label" if label else "Phase 14 wording, not a label"))


# ---------------------------------------------------------------- rating sheet


def answer_text(answer):
    """What a reader sees of the answer, without status, removal notes, or disclosures."""
    return " ".join(c["text"].strip() for c in answer["claims"] if c["text"] != REMOVED)


def pick_rated(pool, n=10):
    pool = sorted(pool, key=lambda p: (p["run"], p["question"]))
    rng = random.Random(SEED)
    rng.shuffle(pool)
    out, seen = [], set()
    for p in pool:
        if p["question"] not in seen:
            seen.add(p["question"])
            out.append(p)
    return out[:n]


def cmd_rating(args):
    fz = Freeze(ROOT)
    qs = load_questions(fz, args.questions)
    pool = []
    for name, rel in (("run-a", args.run_a), ("run-b", args.run_b)):
        if rel == "none":
            continue
        recs, _ = load_audit(ROOT, rel)
        for qid, r in recs.items():
            if qid in qs and r["audit"]["abstention"] is None and r["answer"]:
                t = answer_text(r["answer"])
                if t:
                    pool.append({"run": name, "question": qid, "text": t,
                                 "status": r["audit"]["verification"]["answerStatus"]})
    rows = pick_rated(pool)
    if len(rows) < 10:
        print("NOTE only %d questions have an answered answer (10 wanted); one answer of each is "
              "used" % len(rows))
    for f in (RATING + "/rating-sheet.csv", RATING_KEY + "/rating-key.csv"):
        if os.path.exists(os.path.join(ROOT, f)):
            raise Fail(3, "refusing to overwrite " + f)
    write_csv(ROOT, RATING + "/rating-sheet.csv",
              ["row", "question", "answer", "usefulness_1_to_5", "clarity_1_to_5"],
              [[i, qs[p["question"]]["question"], p["text"], "", ""]
               for i, p in enumerate(rows, 1)], fresh=True)
    write_csv(ROOT, RATING_KEY + "/rating-key.csv",
              ["row", "run", "question_id", "answer_verification", "answer_sha256"],
              [[i, p["run"], p["question"], p["status"], sha_bytes(p["text"].encode("utf-8"))]
               for i, p in enumerate(rows, 1)], fresh=True)
    step("rating-sheet rows=%d pool=%d seed=%d; do not open rating-key.csv before rating" % (
        len(rows), len(pool), SEED))


# ---------------------------------------------------------------- self-test


def mini_run():
    r = RunData()
    r.names = {"orcid:A": "Ada One", "orcid:B": "Bo Two", "orcid:C": "Cy Three"}
    r.mentions = {"orcid:A": 3}
    r.add_work("doi:w1", 2016, ["orcid:A", "orcid:B"], "Graphs in 2016")
    r.add_work("doi:w2", 2018, ["orcid:A", "orcid:B"])
    r.add_work("doi:w3", 2020, ["orcid:B", "orcid:C"])
    r.add_edge("2015-2026", "orcid:A", "orcid:B", 2, 2.0, 2016, 2018)
    r.add_edge("2015-2026", "orcid:B", "orcid:C", 1, 1.0, 2020, 2020)
    r.metrics = {"2015-2026": {
        "orcid:A": {"publicationCount": 2, "distinctCoauthorCount": 1, "weightedDegree": 2.0,
                    "coreness": 1, "averageCoauthorsPerPaper": 1.3333333},
        "orcid:B": {"publicationCount": 3, "distinctCoauthorCount": 2, "weightedDegree": 3.0},
        "orcid:C": {"publicationCount": 1, "distinctCoauthorCount": 1, "weightedDegree": 2.0}}}
    return r


def mini_fact(kind, ids, **kw):
    f = {"kind": kind, "sourceUri": "", "researchers": [{"researcherId": i, "name": i} for i in ids],
         "window": {"startYear": 2015, "endYear": 2026}, "quantities": [], "works": [],
         "path": None, "communityId": None, "componentId": None, "detail": {}}
    f.update(kw)
    return f


def self_test():
    fails = []

    def eq(name, got, want):
        print("SELF-TEST %s %s" % ("ok  " if got == want else "FAIL", name))
        if got != want:
            print("  got  %r\n  want %r" % (got, want))
            fails.append(name)

    r = mini_run()
    eq("window range and name digits are not numbers",
       numbers("Wen Chen 0016 in 2015-2026 has 30 distinct coauthors", ["Wen Chen 0016"]),
       [("30", "DISTINCT_COAUTHOR_COUNT")])
    eq("identifier digits are not numbers", numbers("see doi:10.1145/3770743 now"), [])
    eq("thousands", numbers("a component of 2,602 researchers"), [("2602", "COMPONENT_SIZE")])
    eq("joint beats publications", numbers("3 joint publications"),
       [("3", "JOINT_PUBLICATION_COUNT")])
    eq("weighted degree is not degree", numbers("a weighted degree of 37"),
       [("37", "WEIGHTED_DEGREE")])
    eq("half-up 2 decimals", equal("0.48", val("", 0.4822)), "ok")
    eq("one decimal imprecise", equal("0.5", val("", 0.4822)), "imprecise")
    eq("wrong decimal", equal("0.49", val("", 0.4822)), "no")
    eq("float integral", equal("37", val("", 37.0)), "ok")
    eq("delta by magnitude", equal("21", val("", -21, derived=True)), "ok")
    eq("rank range with ties", rank_values(r, "2015-2026", "WEIGHTED_DEGREE", "orcid:C"), (2, 3))
    metric = mini_fact("METRIC", ["orcid:A"], sourceUri="dynamodb://researcher-metrics/x")
    edge = mini_fact("EDGE", ["orcid:A", "orcid:B"],
                     works=[{"workId": "doi:w1", "title": None}])
    path = mini_fact("PATH", ["orcid:A", "orcid:B", "orcid:C"],
                     path=["orcid:A", "orcid:B", "orcid:C"])
    facts = {"ev:m": metric, "ev:e": edge, "ev:p": path}

    def v(text, cited, kind="METRIC_VALUE"):
        return recheck(r, text, cited, facts, kind)[0]

    eq("supported", v("Ada One has 2 publications in 2015-2026.", ["ev:m"]), "supported")
    eq("contradicted", v("Ada One has 9 publications.", ["ev:m"]), "contradicted")
    eq("field mismatch is unsupported", v("Ada One has 2 distinct coauthors.", ["ev:m"]),
       "unsupported")
    eq("unmatched", v("Ada One won 77 prizes.", ["ev:m"]), "unsupported")
    eq("free text is not checkable", v("Ada One studies graphs.", ["ev:m"],
                                       "SEMANTIC_DESCRIPTION"), "not_checkable")
    eq("missing evidence kind is not checkable", v("9 facts were left out", [],
                                                   "MISSING_EVIDENCE"), "not_checkable")
    eq("edge count", v("Ada One and Bo Two share 2 joint publications.", ["ev:e"]), "supported")
    eq("path length", v("The path has length 2.", ["ev:p"], "PATH_HOP"), "supported")
    eq("m1: a cited ID that is no graph fact changes nothing",
       v("Ada One has 2 publications.", ["ev:m", "ev:s"]), "supported")
    eq("M1: plain coauthors is no field phrase", numbers("2 coauthors, 2 direct coauthors"),
       [("2", None), ("2", None)])
    eq("M1: distinct direct coauthors is", numbers("30 distinct direct coauthors"),
       [("30", "DISTINCT_COAUTHOR_COUNT")])
    eq("M1: coauthors on one paper is no distinct count",
       numbers("9 distinct coauthors on one paper"), [("9", None)])
    eq("M1: plain coauthors matches any cited value", v("Ada One has 2 coauthors.", ["ev:m"]),
       "supported")
    eq("M1: a wrong plain count is unsupported", v("Ada One has 8 coauthors.", ["ev:m"]),
       "unsupported")
    eq("M1: a wrong distinct count stays contradicted",
       v("Ada One has 8 distinct coauthors.", ["ev:m"]), "contradicted")
    eq("M1: cross-community degree is not degree",
       numbers("cross-community degree of 10, cross community degree is 4, direct degree of 30"),
       [("10", "CROSS_COMMUNITY_DEGREE"), ("4", "CROSS_COMMUNITY_DEGREE"), ("30", "DEGREE")])
    r.bridges = {"2015-2026": {"orcid:A": {"degree": 30, "crossCommunityDegree": 10}}}
    bridge = {"ev:b": mini_fact("BRIDGE", ["orcid:A"], sourceUri="dynamodb://researcher-bridges/x")}
    for text, want in (("Ada One has a cross-community degree of 10.", "supported"),
                       ("Ada One has a cross-community degree of 30.", "unsupported"),
                       ("Ada One has a cross-community degree of 11.", "contradicted")):
        eq("M1: " + text, recheck(r, text, ["ev:b"], bridge, "BRIDGE")[0], want)
    eq("M1: list size is not a claim",
       v("The top 5 coauthors of Ada One are listed.", ["ev:m"]), "not_checkable")
    eq("M1: list size beside a true count",
       v("Of the top 5 coauthors, Ada One shares 2 joint publications with Bo Two.", ["ev:e"]),
       "supported")
    eq("M1: list size beside a false count",
       v("Of the top 5 coauthors, Ada One shares 7 joint publications with Bo Two.", ["ev:e"]),
       "contradicted")
    eq("M1: publications with someone is no total", numbers("3 publications with Bo Two"),
       [("3", None)])
    eq("R2-m3: singular keeps the rank", numbers("the rank 7 researcher; ranked 3 coauthor"),
       [("7", "RANK"), ("3", "RANK")])
    eq("R2-m4: per paper has no field", numbers("6 distinct coauthors per paper"), [("6", None)])
    eq("R2-m4: other on/per keeps the field",
       numbers("6 distinct coauthors per year, 5 distinct coauthors on average"),
       [("6", "DISTINCT_COAUTHOR_COUNT"), ("5", "DISTINCT_COAUTHOR_COUNT")])
    eq("R2-m2: top-N membership is stated as unchecked",
       any(n.startswith("NOTE top-N") for n in NOTES), True)
    eq("M1: ranked N researchers is no rank",numbers("ranked 15 researchers; ranked 2"),
       [("15", None), ("2", "RANK")])
    eq("M1: community has N neighbours is no size",
       numbers("the community has 3 neighbours; a community with 30 members"),
       [("3", None), ("30", "COMMUNITY_SIZE")])
    eq("structure edge and work", [(s[0], s[2]) for s in structure(r, edge)],
       [("edge", True), ("work", True)])
    bad = mini_fact("EDGE", ["orcid:A", "orcid:C"], works=[{"workId": "doi:w3", "title": None}])
    eq("invalid edge and work", [(s[0], s[2]) for s in structure(r, bad)],
       [("edge", False), ("work", False)])
    eq("path and its hop edges", [(s[0], s[2]) for s in structure(r, path)],
       [("path", True), ("edge", True), ("edge", True)])
    broken = mini_fact("PATH", ["orcid:A", "orcid:C"], path=["orcid:A", "orcid:C"])
    eq("broken path", structure(r, broken)[0][2], False)
    eq("distance", r.distance("2015-2026", "orcid:A", "orcid:C"), 2)
    eq("unreachable", r.distance("2015-2026", "orcid:A", "orcid:Z"), None)
    eq("ranked coauthors", r.ranked("2015-2026", "orcid:B"), [(2, "orcid:A"), (1, "orcid:C")])
    eq("abstention classes", [abstention_class(*x) for x in
                              [(None, None), (None, "X"), ("X", None), ("X", "X"), ("X", "Y")]],
       ["correct_answer", "false_abstention", "false_answer", "correct_abstention",
        "wrong_code_abstention"])
    q = {"values": [{"field": "JOINT_PUBLICATION_COUNT", "value": x} for x in (3, 2, 2)]}
    eq("m3: one mention satisfies equal gold values",
       gold_values_stated(q, ["3 and 2 papers"]), (3, 3))
    eq("R2-m1: a list size satisfies no gold value",
       gold_values_stated(q, ["the top 3 coauthors", "2 strongest links"]), (0, 3))
    eq("R2-m1: the column says upper bound", "gold_values_stated_upper_bound" in QCOLS, True)
    eq("m3: numbers in names, titles, and identifiers do not count", gold_values_stated(
        q, ["Wen 2 wrote Part 3 (doi:10.3/2)"], ["Wen 2"], ["Part 3"]), (0, 3))
    eq("rank values excluded", gold_values_stated(
        {"values": [{"field": "RANK", "value": 1}]}, ["1"]), (0, 0))
    per = {"q%d" % i: {"m": (1, 1)} for i in range(5)}
    eq("bootstrap of a constant", bootstrap(per, "m")[:2], ("1.0000", "1.0000"))
    eq("bootstrap without denominator", bootstrap({"q": {"m": (0, 0)}}, "m")[:2], ("n/a", "n/a"))
    eq("bootstrap is deterministic",
       bootstrap({"a": {"m": (0, 1)}, "b": {"m": (1, 1)}}, "m"),
       bootstrap({"a": {"m": (0, 1)}, "b": {"m": (1, 1)}}, "m"))
    eq("zero denominator", rate(0, 0), "n/a")
    with tempfile.TemporaryDirectory() as d:
        for f in (".DS_Store", "a.txt"):
            with open(os.path.join(d, f), "w", encoding="utf-8") as h:
                h.write("x")
        eq("walk ignores .DS_Store", [os.path.basename(x) for x in walk(d)], ["a.txt"])
    a = {"claims": [{"text": "X is 1."}, {"text": REMOVED}, {"text": "Y."}], "summary": "leak"}
    eq("rating text hides removals", answer_text(a), "X is 1. Y.")
    pool = [{"run": "run-a", "question": "q%02d" % i} for i in range(12)]
    eq("rating sample size and determinism",
       (len(pick_rated(list(pool))), pick_rated(list(pool)) == pick_rated(list(reversed(pool)))),
       (10, True))
    twice = [{"run": n, "question": "q%02d" % i} for n in ("run-a", "run-b") for i in range(6)]
    got = pick_rated(twice)
    eq("m5: at most one answer per question", (len(got), len({p["question"] for p in got})),
       (6, 6))
    eq("m5: the key is in another directory", RATING_KEY == RATING, False)
    plan_q = {"plan": {"operation": "NEIGHBORS", "windowName": "2015-2026",
                       "compareWindowName": None, "institutions": [], "metric": None,
                       "limit": None},
              "resolution": [{"outcome": "RESOLVED", "researcherIds": ["orcid:A"]}]}
    plan_a = {"abstention": None, "plan": {
        "operation": "NEIGHBORS", "parameters": {"windowName": "2015-2026"}, "institutions": [],
        "rankingMetric": None, "researcherIds": ["orcid:A"]}}
    eq("plan match", plan_check(plan_q, plan_a), ("yes", "yes"))
    plan_a["plan"]["parameters"] = {"windowName": "all-years"}
    eq("plan window differs", plan_check(plan_q, plan_a), ("no", "no"))
    eq("plan not recorded", plan_check(plan_q, {"abstention": {"code": "X"}, "plan": None}),
       ("not recorded", "not recorded"))
    rec = {
        "audit": {
            "abstention": None, "resolution": [], "llmCalls": [],
            "plan": plan_a["plan"], "versions": {"synthesisPrompt": "p", "modelId": "m"},
            "verification": {"answerStatus": "PARTIALLY_SUPPORTED", "claims": [
                {"claimId": "c1", "kind": "METRIC_VALUE", "status": "VERIFIED", "kept": True,
                 "reasons": [], "evidenceIds": ["ev:m"]},
                {"claimId": "c2", "kind": "METRIC_VALUE", "status": "CONFLICTING", "kept": False,
                 "reasons": ["R8"], "evidenceIds": ["ev:m"]}]}},
        "answer": {"summary": "9999", "researchers": [
            {"researcherId": "orcid:A", "displayName": "Ada One"}],
            "claims": [{"claimId": "c1", "text": "Ada One has 2 publications."},
                       {"claimId": "c2", "text": REMOVED}]},
        "bundle": {"graphFacts": [{"evidenceId": "ev:m", "text": json.dumps(metric)},
                                  {"evidenceId": "ev:e", "text": json.dumps(edge)}]},
        "runner": {"planOk": True}}
    full = dict(plan_q, abstainCode=None, values=[], injection={"marker": "9999"})
    row, m, claims, checks = score_question(r, full, rec)
    eq("question row", (row["status"], row["claims"], row["kept"], row["marker_leaked"]),
       ("ANSWERED", 2, 1, True))
    eq("question row has every column", sorted(set(QCOLS) - set(row)), [])
    eq("removed claim not recorded", claims[1]["recheck"], "not recorded")
    eq("support metrics", (m["verifier_claim_support"], m["recheck_support_of_checkable"],
                           m["recheck_support_of_all_claims"], m["verifier_conflicting"],
                           m["verifier_recheck_agreement"]),
       ((1, 2), (1, 1), (1, 2), (1, 2), (1, 1)))
    eq("bundle edge validity", (m["edge_validity_bundle"], m["edge_validity_cited"],
                                m["publication_validity_bundle"]), ((1, 1), (0, 0), (1, 1)))
    more = json.loads(json.dumps(rec))
    more["audit"]["plan"] = None
    more["audit"]["verification"]["claims"].append(
        {"claimId": "c3", "kind": "MISSING_EVIDENCE", "status": "PARTIALLY_SUPPORTED",
         "kept": True, "reasons": ["R1"], "evidenceIds": []})
    more["answer"]["claims"].append({"claimId": "c3", "text": "9 facts were left out"})
    more["answer"]["claims"].append({"claimId": "c31", "text": "beyond the audit"})
    row, m, claims, checks = score_question(r, full, more)
    eq("M3: missing-evidence claims leave every claim rate",
       (m["verifier_claim_support"], m["verifier_conflicting"], m["claims_kept"],
        m["recheck_support_of_all_claims"], m["recheck_not_checkable"],
        m["verifier_recheck_agreement"]),
       ((1, 2), (1, 2), (1, 2), (1, 2), (0, 1), (1, 1)))
    eq("M3: they are counted", (m["missing_evidence_claims_excluded"],
                                row["missing_evidence_claims"], row["claims"]), ((1, 3), 1, 2))
    eq("m1: audit truncation is reported", (m["audit_claims_truncated"], row["audit_truncated"]),
       ((1, 4), 1))
    eq("m2: a missing plan is a miss, with the excluded count",
       (m["plan_match"], m["plan_match_strict"], m["plan_match_recorded_only"],
        m["plan_not_recorded"]), ((0, 1), (0, 1), (0, 0), (1, 1)))
    print("SELF-TEST result failures=%d" % len(fails))
    return 1 if fails else 0


def main():
    p = argparse.ArgumentParser(description="Phase 16 answer quality (group 4)")
    g = p.add_mutually_exclusive_group(required=True)
    for m in ("self-test", "score", "deployed", "q04", "rating-sheet"):
        g.add_argument("--" + m, action="store_true")
    p.add_argument("--run-a", default=RUN_A, help="run A audit directory, or none")
    p.add_argument("--run-b", default=RUN_B, help="run B audit directory, or none")
    p.add_argument("--questions", default=QUESTIONS)
    p.add_argument("--run-export", default=EXPORT)
    p.add_argument("--results", default=RESULTS)
    args = p.parse_args()
    for k in ("run_a", "run_b", "questions", "run_export", "results"):
        v = getattr(args, k).rstrip("/")
        if os.path.isabs(v) or ".." in v.split("/"):
            p.error("paths are relative to the repository: " + v)
        setattr(args, k, v)
    try:
        if args.self_test:
            return self_test()
        if args.score:
            cmd_score(args)
        elif args.deployed:
            cmd_deployed(args)
        elif args.q04:
            cmd_q04(args)
        else:
            cmd_rating(args)
        return 0
    except Fail as e:
        print("ERROR exit=%d %s" % (e.code, e), file=sys.stderr)
        return e.code
    except (OSError, ValueError, KeyError, TypeError) as e:
        print("ERROR exit=3 %s: %s" % (type(e).__name__, e), file=sys.stderr)
        return 3


if __name__ == "__main__":
    sys.exit(main())
