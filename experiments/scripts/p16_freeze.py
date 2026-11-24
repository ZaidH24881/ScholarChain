#!/usr/bin/env python3
"""Phase 16 P0-a: freeze manifest and question subset (work order 01b, human rulings 5 and 6).

Owner: experiment-engineer. Run only by the human. Python 3.9 or newer, standard library only, no
network. The only child process is read-only git (rev-parse, ls-files, log, status).

  python3 -I -B experiments/scripts/p16_freeze.py --self-test
  python3 -I -B experiments/scripts/p16_freeze.py                  write subset and manifest
  python3 -I -B experiments/scripts/p16_freeze.py --check          verify the manifest, write nothing
  python3 -I -B experiments/scripts/p16_freeze.py --force-rebuild  replace an existing manifest;
      refused when Phase 16 raw output exists, unless --allow-after-raw REASON (recorded) is given

Every field except created_utc and the git fields follows from file contents alone. Label counts
are counts, not judgements: a hash mismatch is reported and not explained.

Directory digest: for every regular file under the directory (recursive, .DS_Store ignored) the line
"<sha256>  <path relative to the directory, forward slashes>" and a newline; the lines are sorted as
whole lines; the digest is the sha256 of the concatenated UTF-8 text.

Exit codes: 0 ok; 1 self-test failure or error; 2 usage; 4 refused or check failed.
"""

import argparse
import datetime as dt
import gzip
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
import zlib
from collections import Counter

SEED = 20261124
RESAMPLES = 1000
MANIFEST = "experiments/evaluation/p16-evaluation.json"
SOURCE = "prompts/benchmark/collab-benchmark-v2.json"
SUBSET = "experiments/p16-answers/questions/collab-benchmark-p16-subset.json"
SUBSET_IDS = "q01 q03 q04 q05 q06 q07 q08 q10 q14 q15 q17 q19 q20 q21 q22".split()
RUN = "run-038f46c4fec96549c8eff2ff2e90d2d7"
GOLD = "modules/entity-resolution/gold/"
QUEUE = GOLD + "review-queue-v4.tsv"
LABELS = GOLD + "review-queue-v4.labeling.tsv"
FROZEN = GOLD + "review-queue-v4.frozen"
P05 = "docs/agent-runs/phase-05/"
CORRECTIONS = P05 + "label-corrections.md"
JOINED_PRE = "target/er-eval-v4/review-queue-v4.joined.tsv"
JOINED_POST = "target/er-eval-v4-corrected/review-queue-v4.joined.tsv"
D_DIR = "experiments/d-query-load/raw/d-query-load-20261124t053839z-efed1b81a3dd"
E_DIR = "experiments/e-retrieval-modes/raw/e-retrieval-modes-20261124t202535z-da95dc40575f"
F_DIR = "experiments/f-failure-recovery/raw/f-failure-recovery-20261124t100254z-29f2de7b2c5e"
P14 = "target/spark-graph-p14/run_id=" + RUN
P8 = "target/spark-graph-p8/run_id=" + RUN
PKG = "target/package-data/" + RUN
REL = "releases/load-runs/dev-" + RUN
SLICE = ("/Users/zaidhaidry/scholarchain-data/dblp/snapshot_date=2026-11-01/"
         "dblp-2026-11-01.head-8388608.slice.xml")
DIR_RULE = ("sha256 of the concatenated UTF-8 lines '<sha256>  <path relative to the directory, forward "
            "slashes>\\n', one per regular file (recursive, .DS_Store ignored), sorted as whole lines")
SECRET = re.compile(r"(\.tfstate|\.tfplan|(^|/)\.env|(^|/)\.?secrets?/|\.pem$|\.key$|(^|/)\.aws/|id_rsa)", re.I)
ROW_KEYS = ("same", "different", "unsure", "unlabelled")


class Refused(Exception):
    pass


def step(msg):
    print("STEP " + msg, flush=True)


def sha_bytes(b):
    return hashlib.sha256(b).hexdigest()


def sha_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def guard(path):
    if SECRET.search(path):
        raise Refused("secret-like or Terraform path, not read: " + path)


def dir_digest(d):
    """(digest, number of files) under DIR_RULE."""
    lines = []
    for base, dirs, names in os.walk(d):
        dirs.sort()
        for n in sorted(names):
            p = os.path.join(base, n)
            if n == ".DS_Store" or not os.path.isfile(p):
                continue
            guard(p)
            r = os.path.relpath(p, d).replace(os.sep, "/")
            lines.append("%s  %s\n" % (sha_file(p), r))
    return sha_bytes("".join(sorted(lines)).encode("utf-8")), len(lines)


# ---------------------------------------------------------------- what is listed

def plan(root):
    """Rows to list: (path, kind, required, role, provenance, llm_assisted, llm_reason)."""
    rows = []

    def add(path, role, prov, llm, why, required=True, kind="file"):
        rows.append((path, kind, required, role, prov, llm, why))

    gen = "fixed question templates; gold values copied by key from the stored records of the same run (plan.md)"
    gen_llm = "values are from a deterministic generator (plan.md); the generator and spec were written by an agent"
    for n in ("spec-v1.json", "spec-v1.md", "spec-v2.json", "spec-v2.md", "v1.json", "v2.json"):
        add("prompts/benchmark/collab-benchmark-" + n, "question" if n[0] == "v" else "question-spec", gen, None, gen_llm)
    add(SUBSET, "question", "15 questions selected before any answer run (plan.md), values identical to " + SOURCE,
        None, gen_llm)
    for n in ("json", "md"):
        add("prompts/smoke/retrieval-smoke-spec-v1." + n, "question-spec", "retrieval smoke specification", None,
            "not established")
    q_prov = "review queue sampled from blocked candidates; v4 was built under er-v2 (WO 01 report)"
    q_why = "LLM use in building the queue is not established here; the queue is not a label"
    for i in (1, 2, 3, 4):
        add(GOLD + "review-queue-v%d.tsv" % i, "gold-queue", q_prov, None, q_why)
        add(GOLD + "review-queue-v%d.provenance.json" % i, "gold-design", q_prov, None, q_why)
    add(FROZEN, "gold-hash-record", "hashes recorded for queue v4; predates the labels (WO 01 report)", False,
        "hash list only")
    lab_why = "human-only is a statement in LABELING-GUIDE.md and the phase 5 records; this script cannot check it"
    add(LABELS, "label", "human labels, phase 5; whether corrected values are committed: see label_counts", False, lab_why)
    add(GOLD + "LABELING-GUIDE.md", "label-guide", "labelling instructions and the human-only statement", None,
        "document, not a label")
    add(CORRECTIONS, "label-correction", "five corrections of 2026-11-17, made after the first evaluation", False,
        "an agent named the rows as possible errors and the human decided (phase-05/work-order-32-report.md)")
    add(P05 + "human-label-counts.txt", "label-count-record", "counts before the corrections (WO 01 report)", False,
        "count record")
    for i in (1, 2):
        add(P05 + "adjudication-run%d" % i, "prediction", "LLM adjudication decisions, run %d; never used as labels" % i,
            True, "LLM adjudicator output", kind="dir")
    for n in ("er-v3", "er-v4"):
        d = {"er-v3": "slice-er-v3-adjv2", "er-v4": "exp-a-er-v4-adjv2"}[n]
        for part in ("researcher-decisions/part-00000.jsonl", "work-decisions/part-00000.jsonl"):
            add("target/er-decisions/%s/%s" % (d, part), "prediction", n + " decisions", True,
                "policy decisions; some rows reuse LLM adjudication v2")
        add("target/er-decisions/" + d, "prediction", n + " exported decisions, reused adjudication v2", True,
            "policy decisions; some rows reuse LLM adjudication v2", kind="dir")
    for p, t in ((JOINED_PRE, "before"), (JOINED_POST, "after")):
        add(p, "label-joined", "queue joined with labels, %s the corrections by directory name" % t, False, lab_why, False)

    meas, none = "Phase 15 measurement", "measured data"
    for n in ("d-query-load", "d-query-load-100", "e-retrieval-modes", "f-failure-recovery"):
        add("experiments/manifests/%s.json" % n, "experiment-manifest", "Phase 15 experiment manifest", None,
            "manifest written by an agent")
    for d, req in ((D_DIR, "requests.jsonl.gz"), (F_DIR, "requests.jsonl")):
        for n in (req, "phases.json", "ecs-services.jsonl", "scaling-activities.json"):
            add(d + "/" + n, "raw-input", meas, False, none)
        m = os.path.join(root, d, "metrics")
        names = sorted(os.listdir(m)) if os.path.isdir(m) else []
        cpu = [n for n in names if n.endswith("-CPUUtilization-Average.json")]
        if not cpu:
            raise Refused("no CPUUtilization metric file under " + d)
        for n in cpu:
            add(d + "/metrics/" + n, "raw-input", meas, False, none)
    for n in ("actions.jsonl", "ecs-service-events.json"):
        add(F_DIR + "/" + n, "raw-input", meas, False, none)
    add(E_DIR + "/image-standin.txt", "raw-input", meas + " (local image-standin)", False, none)
    for d in (D_DIR, E_DIR, F_DIR):
        add(d, "raw-input", meas + ", whole run directory", False, none, kind="dir")
    for n in ("http-load-phases.csv", "scaling-events.csv", "recovery.csv", "cost.csv", "retrieval-summary.csv", "summary.md"):
        add("experiments/results/" + n, "derived-reference", "Phase 15 derived result, for comparison only",
            None if n == "summary.md" else False, "agent-written text" if n == "summary.md" else "derived by derive.py")

    run = "served run " + RUN
    det = "pipeline output; entity decisions may include reused LLM adjudication"
    add(REL + ".upload-20261124T030516Z.json", "raw-input", run + ", upload record", False, "script record")
    for n in (".json", ".verify-20261124T081823Z.json", ".verify-20261124T082112Z.json"):
        add(REL + n, "raw-input", run + ", load or verify record", False, "script record", False)
    add("releases/approvals/dev-load-%s.md" % RUN, "raw-input", run + ", human approval record", False, "human record", False)
    add(P14 + "/_run-manifest.json", "raw-input", run, True, det)
    add(P14 + "/_run-summary.json", "raw-input", run, True, det, False)
    add(P14 + "/export/manifests/neptune.json", "raw-input", run, True, det, False)
    add(P14 + "/export", "raw-input", run + ", local export", True, det, False, "dir")
    add(P8 + "/export", "raw-input", run + ", Phase 8 local export", True, det, False, "dir")
    for p in graph_files(root):
        add(p, "raw-input", run + ", file read by p16_graph.py", True, det, False)
    add(PKG + "/data-index.json", "raw-input", run + ", packaged data index", False, "script record", False)
    for n in ("run", "store", "er"):
        add(PKG + "/" + n, "raw-input", run + ", packaged data read by p16_answers.py", True, det, True, "dir")
    add("modules/rag/src/main/resources/scholarchain-rag.conf", "configuration", "runtime configuration", None,
        "written in agent work orders")
    p15 = "docs/agent-runs/phase-15"
    full = os.path.join(root, p15)
    smokes = [n for n in (sorted(os.listdir(full)) if os.path.isdir(full) else [])
              if re.match(r"^smoke-(answer|explain)-.*\.json$", n) and os.path.isfile(os.path.join(full, n))]
    if not smokes:
        raise Refused("no smoke-answer or smoke-explain record under " + p15)
    for n in smokes:
        add(p15 + "/" + n, "prediction", "Phase 15 deployed-service smoke record", True,
            "record of the deployed system, whose answers use an LLM")
    p14 = "docs/agent-runs/phase-14/"
    add(p14 + "human-rulings.md", "reference-document", "read by p16_answers.py --q04 (review finding M2)", None,
        "not established")
    add(p14 + "stage-d-answer-3.json", "prediction", "read by p16_answers.py --q04 (review finding M2)", True,
        "record of a system answer, which uses an LLM")
    add(p15 + "/smoke-evidence-deploy", "prediction", "Phase 15 deployed-service smoke evidence", None,
        "contents not read by this work order", False, "dir")
    for p, role in (("docs/agent-runs/phase-15/check-06-output.txt", "test-record"),
                    ("modules/spark/src/test/scala/scholarchain/spark/PipelineSuite.scala", "test-source"),
                    ("modules/spark/src/test/scala/scholarchain/spark/ConnectedComponentsSuite.scala", "test-source"),
                    ("modules/spark/src/test/scala/scholarchain/spark/GraphAlgorithmsSuite.scala", "test-source")):
        add(p, role, "known small-graph suites and their recorded results", None, "suites written by an agent", False)
    add(SLICE, "raw-input", "DBLP slice, outside the repository", False, "source data")

    for d in ("prompts/runtime", "prompts/schemas"):
        full = os.path.join(root, d)
        if not os.path.isdir(full):
            raise Refused("required directory missing: " + d)
        for n in sorted(os.listdir(full)):
            if n not in (".gitkeep", ".DS_Store") and os.path.isfile(os.path.join(full, n)):
                add(d + "/" + n, "prompt", "runtime prompt or schema", True, "written in agent work orders")
    for p, c in sorted(Counter(r[0] for r in rows).items()):
        if c > 1:
            raise Refused("path planned twice: " + p)
    return sorted(rows)


def graph_files(root):
    """Export keys and Hadoop files that p16_graph.py reads, from the two records that name them."""
    with open(need(root, REL + ".upload-20261124T030516Z.json"), encoding="utf-8") as f:
        keys = [e["key"] for e in json.load(f)["upload"]["export"]["files"]]
    pre = ("neptune/nodes/", "neptune/edges/", "load/dynamodb/coauthor-edges/",
           "load/dynamodb/community-membership/windowName=2015-2026/")
    out = {P14 + "/export/" + k for k in keys if k.startswith(pre)}
    with open(need(root, P14 + "/_run-manifest.json"), encoding="utf-8") as f:
        doc = json.load(f)
    for e in doc["resolved"]["inputFiles"]:
        if e["root"] == "hadoop" and e["path"].startswith("j07-export/works/"):
            out.add(doc["spec"]["hadoopRunRoot"] + "/" + e["path"])
    return sorted(out)


def need(root, rel):
    guard(rel)
    p = os.path.join(root, rel)
    if not os.path.isfile(p):
        raise Refused("required file missing: " + rel)
    return p


# ---------------------------------------------------------------- subset

def subset_bytes(text):
    doc = json.loads(text)
    by_id = {}
    for q in doc["questions"]:
        if q["id"] in by_id:
            raise Refused("duplicate question id " + q["id"])
        by_id[q["id"]] = q
    missing = [i for i in SUBSET_IDS if i not in by_id]
    if missing:
        raise Refused("questions missing from the source: " + " ".join(missing))
    sub = dict(doc)
    sub["questions"] = [q for q in doc["questions"] if q["id"] in SUBSET_IDS]
    out = json.dumps(sub, indent=2, ensure_ascii=False) + "\n"
    if canon(json.loads(out)["questions"]) != canon([by_id[q["id"]] for q in sub["questions"]]):
        raise Refused("subset values differ from the source after writing")
    return out.encode("utf-8")


def canon(v):
    return json.dumps(v, sort_keys=True)


# ---------------------------------------------------------------- labels

def read_tsv(path):
    with open(path, encoding="utf-8", newline="") as f:
        lines = [x.rstrip("\r") for x in f.read().split("\n")]
    lines = [x for x in lines if x]
    head = lines[0].split("\t") if lines else []
    out = []
    for i, x in enumerate(lines[1:]):
        cells = x.split("\t")
        if len(cells) > len(head):
            raise Refused("%s row %d has more cells than the header" % (path, i + 2))
        out.append({k: v.strip() for k, v in zip(head, cells + [""] * (len(head) - len(cells)))})
    return out


def parse_corrections(text):
    """{pair_id: (old, new)} from table rows whose second cell is a pair id."""
    out = {}
    for line in text.split("\n"):
        c = [x.strip() for x in line.strip().strip("|").split("|")]
        if len(c) >= 4 and c[1].startswith("erp:"):
            if c[1] in out:
                raise Refused("correction listed twice: " + c[1])
            out[c[1]] = (c[2], c[3])
    return out


def count_labels(rows):
    """rows: (label, split, entity_type)."""
    out = {}
    for label, split, entity in rows:
        name = label or "unlabelled"
        if name not in ROW_KEYS:
            name = "other:" + name
        for g in ("all", "split=" + split, "entity=" + entity, "split=%s entity=%s" % (split, entity)):
            out.setdefault(g, Counter()).update([name])
    return {g: dict([(k, c.get(k, 0)) for k in ROW_KEYS] + [(k, c[k]) for k in sorted(c) if k not in ROW_KEYS]
                    + [("total", sum(c.values()))])
            for g, c in sorted(out.items())}


def label_section(root):
    queue = {r["pair_id"]: r for r in read_tsv(need(root, QUEUE))}
    lab = read_tsv(need(root, LABELS))
    with open(need(root, CORRECTIONS), encoding="utf-8") as f:
        corr = parse_corrections(f.read())
    values = {}
    for r in lab:
        if r["pair_id"] in values:
            raise Refused("duplicate label row " + r["pair_id"])
        values[r["pair_id"]] = r["label"]
    if set(values) != set(queue):
        raise Refused("queue and labelling file hold different pair ids")
    if set(corr) - set(values):
        raise Refused("a correction names a pair that is not in the labelling file")

    def where(pid):
        return queue[pid]["split"], queue[pid]["entity_type"]

    out = {"committed_labeling_tsv": count_labels([(values[p],) + where(p) for p in sorted(values)])}
    undone = {p: (corr[p][0] if p in corr else v) for p, v in values.items()}
    out["committed_with_corrections_undone"] = count_labels([(undone[p],) + where(p) for p in sorted(undone)])
    for key, rel in (("joined_before_corrections", JOINED_PRE), ("joined_after_corrections", JOINED_POST)):
        p = os.path.join(root, rel)
        if os.path.isfile(p):
            jr = read_tsv(p)
            out[key] = count_labels([(r["label"], r["split"], r["entity_type"]) for r in jr])
            jv = {r["pair_id"]: r["label"] for r in jr}
            out[key + "_vs_committed"] = {
                "pairs_only_in_joined": len(set(jv) - set(values)),
                "pairs_only_in_committed": len(set(values) - set(jv)),
                "labels_differ": sum(1 for x in jv if x in values and jv[x] != values[x])}
        else:
            out[key] = "file not present"
    out["corrections"] = {
        "count": len(corr),
        "committed_holds_new_value": sum(1 for p, (o, n) in corr.items() if values[p] == n),
        "committed_holds_old_value": sum(1 for p, (o, n) in corr.items() if values[p] == o),
        "rows": [{"pair_id": p, "old": corr[p][0], "new": corr[p][1], "committed": values[p],
                  "split": where(p)[0], "entity_type": where(p)[1]} for p in sorted(corr)]}
    return out


def frozen_section(root):
    """Key names avoid the pair path+sha256: p16_graph.py reads every such pair as a listed file."""
    out = []
    with open(need(root, FROZEN), encoding="utf-8") as f:
        for line in f:
            if not line.strip():
                continue
            want, name = line.split(None, 1)
            name = name.strip()
            guard(name)
            p = os.path.join(root, name)
            got = sha_file(p) if os.path.isfile(p) else "missing"
            out.append({"name": name, "recorded": want, "actual": got, "equal": got == want})
    if LABELS not in [r["name"] for r in out]:
        raise Refused("the frozen record does not name " + LABELS)
    return sorted(out, key=lambda r: r["name"])


# ---------------------------------------------------------------- git and rows

def git(root, *args):
    env = dict(os.environ, GIT_OPTIONAL_LOCKS="0")
    r = subprocess.run(["git", "--literal-pathspecs"] + list(args), cwd=root, env=env, stdout=subprocess.PIPE,
                       stderr=subprocess.PIPE)
    if r.returncode != 0:
        raise Refused("git %s failed: %s" % (args[0], r.stderr.decode("utf-8", "replace").strip()))
    return r.stdout.decode("utf-8", "replace")


def json_rows(path, name):
    """A .json file is one JSON document, or JSON Lines (one object per non-empty line; an empty file has none).

    A file with a single object is read as a document."""
    try:
        with open(path, encoding="utf-8") as f:
            doc = json.load(f)
    except (ValueError, RecursionError):
        doc = None
    else:
        if isinstance(doc, dict) and isinstance(doc.get("questions"), list):
            return len(doc["questions"]), "questions"
        return None, "not counted"
    n = 0
    try:
        with open(path, encoding="utf-8") as f:
            for line in f:
                if line.strip():
                    if not isinstance(json.loads(line), dict):
                        raise ValueError("not an object")
                    n += 1
    except (ValueError, RecursionError):
        raise Refused("neither JSON nor JSON Lines: " + name)
    return n, "JSON Lines objects"


def raw_outputs(root):
    """Phase 16 raw output that a rebuilt manifest would no longer match.

    run.json or inputs.json (the group scripts' input record) or a run-a or run-b directory under
    experiments/p16-*/raw."""
    out, base = [], os.path.join(root, "experiments")
    for g in sorted(os.listdir(base)) if os.path.isdir(base) else []:
        if not g.startswith("p16-"):
            continue
        for d, dirs, names in os.walk(os.path.join(base, g, "raw")):
            dirs.sort()
            for n in [x for x in names if x in ("run.json", "inputs.json")] + [x for x in dirs if x in ("run-a", "run-b")]:
                out.append(os.path.relpath(os.path.join(d, n), root).replace(os.sep, "/"))
    return sorted(out)


def rebuild_gate(root, force, reason):
    """Raw output already present (list), or a refusal unless a reason was given."""
    found = raw_outputs(root) if force else []
    if found and not reason:
        raise Refused("raw output exists, --force-rebuild needs --allow-after-raw: " + "; ".join(found))
    return found


def row_count(path, name):
    """(rows, unit)."""
    low = name.lower()
    if low.endswith((".tsv", ".csv", ".jsonl", ".jsonl.gz")):
        n = 0
        try:
            with (gzip.open(path, "rb") if low.endswith(".gz") else open(path, "rb")) as f:
                for line in f:
                    n += 1 if line.strip() else 0
        except (OSError, EOFError, zlib.error) as e:
            raise Refused("unreadable %s: %s" % (name, type(e).__name__))
        head = low.endswith((".tsv", ".csv"))
        return max(0, n - 1) if head else n, "non-empty lines without header" if head else "non-empty lines"
    if low.endswith(".json"):
        return json_rows(path, name)
    with open(path, "rb") as f:
        return sum(1 for _ in f), "lines"


def measure(root, rel, kind):
    """sha256 and size of one row, or None when it is absent."""
    guard(rel)
    p = os.path.join(root, rel)
    if kind == "dir":
        if not os.path.isdir(p):
            return None
        digest, n = dir_digest(p)
        return (digest, n, "files") if n else None
    if not os.path.isfile(p):
        return None
    return (sha_file(p),) + row_count(p, rel)


def build(root):
    sub = subset_bytes(open_text(root, SOURCE))
    planned = plan(root)
    absent = [r[0] for r in planned if r[2] and r[0] != SUBSET
              and not (os.path.isdir if r[1] == "dir" else os.path.isfile)(os.path.join(root, r[0]))]
    if absent:
        raise Refused("required inputs missing: " + "; ".join(absent))
    files, missing, repo = [], [], []
    for path, kind, required, role, prov, llm, why in planned:
        if path == SUBSET:
            m = (sha_bytes(sub), len(SUBSET_IDS), "questions")
        else:
            m = measure(root, path, kind)
        if m is None:
            if required:
                raise Refused("required input missing or empty: " + path)
            missing.append(path)
            print("MISSING optional %s" % path)
            continue
        row = {"path": path, "kind": kind, "sha256": m[0], "rows": m[1], "rows_unit": m[2], "role": role,
               "provenance": prov, "llm_assisted": llm, "llm_reason": why, "in_git": False, "last_commit": None}
        inside = not os.path.isabs(path) or os.path.abspath(path).startswith(os.path.abspath(root) + os.sep)
        if inside:
            repo.append(path)
            tracked = [x for x in git(root, "ls-files", "-z", "--", path).split("\0") if x]
            if kind == "dir":
                row["tracked_files"] = len(tracked)
                row["in_git"] = len(tracked) == m[1]
            else:
                row["in_git"] = bool(tracked)
            if tracked:
                row["last_commit"] = git(root, "log", "-1", "--format=%H", "--", path).strip() or None
        files.append(row)
        print("INPUT sha256=%s path=%s" % (m[0], path))
    status = [x for x in git(root, "status", "--porcelain", "--untracked-files=all", "--",
                             *[p for p in repo if p != SUBSET]).splitlines() if x]
    frozen = frozen_section(root)
    doc = {
        "schema_version": "scholarchain.p16-evaluation/1",
        "created_utc": dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "git_head": git(root, "rev-parse", "HEAD").strip(),
        "tree_clean": not status,
        "tree_status": status,
        "tree_rule": "git status --porcelain of the listed repository paths, without the question subset that this "
                     "script writes; ignored paths (target/) do not appear; in_git is as of created_utc",
        "seed": SEED,
        "resamples": RESAMPLES,
        "directory_rule": DIR_RULE,
        "llm_assisted_rule": "true or false as recorded in the cited sources; null means not established or not "
                             "applicable; see llm_reason",
        "script_sha256": sha_file(os.path.abspath(__file__)),
        "files": files,
        "optional_missing": missing,
        "label_counts": label_section(root),
        "frozen_record": frozen,
        "committed_labeling_equals_frozen_record": [r["equal"] for r in frozen if r["name"] == LABELS][0],
    }
    return sub, doc


def open_text(root, rel):
    with open(need(root, rel), encoding="utf-8") as f:
        return f.read()


def dump(doc):
    return (json.dumps(doc, indent=1, sort_keys=True, ensure_ascii=False) + "\n").encode("utf-8")


def report(doc):
    for key, val in sorted(doc["label_counts"].items()):
        if isinstance(val, dict) and "all" in val:
            for g in sorted(val):
                print("LABELS %s %s %s" % (key, g, " ".join("%s=%s" % kv for kv in val[g].items())))
        elif key != "corrections":
            print("LABELS %s %s" % (key, val))
    c = doc["label_counts"]["corrections"]
    print("LABELS corrections count=%d committed_new=%d committed_old=%d"
          % (c["count"], c["committed_holds_new_value"], c["committed_holds_old_value"]))
    for r in doc["frozen_record"]:
        print("FROZEN %s recorded=%s actual=%s %s" % (r["name"], r["recorded"], r["actual"],
                                                      "EQUAL" if r["equal"] else "MISMATCH"))


def write_mode(root, force, reason):
    target, spath = os.path.join(root, MANIFEST), os.path.join(root, SUBSET)
    if os.path.lexists(target) and not force:
        raise Refused("manifest exists (use --force-rebuild): " + MANIFEST)
    found = rebuild_gate(root, force, reason)
    step("build")
    sub, doc = build(root)
    if found:
        doc["rebuilt_after_raw"] = {"reason": reason, "raw_present": found}
        print("STEP WARNING manifest rebuilt after raw output: %s" % reason)
    if os.path.lexists(spath):
        with open(spath, "rb") as f:
            if f.read() != sub:
                raise Refused("subset exists and differs: " + SUBSET)
    else:
        os.makedirs(os.path.dirname(spath), exist_ok=True)
        with open(spath, "xb") as f:
            f.write(sub)
    data = dump(doc)
    os.makedirs(os.path.dirname(target), exist_ok=True)
    with open(target, "wb" if force else "xb") as f:
        f.write(data)
    report(doc)
    print("STEP tree clean=%s entries=%d" % (doc["tree_clean"], len(doc["tree_status"])))
    print("STEP manifest files=%d optional_missing=%d single run" % (len(doc["files"]), len(doc["optional_missing"])))
    print("OUTPUT sha256=%s path=%s" % (sha_bytes(sub), SUBSET))
    print("OUTPUT sha256=%s path=%s" % (sha_bytes(data), MANIFEST))
    return 0


def check_mode(root):
    p = os.path.join(root, MANIFEST)
    if not os.path.isfile(p):
        raise Refused("manifest missing: " + MANIFEST)
    with open(p, encoding="utf-8") as f:
        doc = json.load(f)
    print("INPUT sha256=%s path=%s" % (sha_file(p), MANIFEST))
    bad = 0
    for r in doc["files"]:
        m = measure(root, r["path"], r["kind"])
        state = "MISSING" if m is None else "OK" if m[0] == r["sha256"] else "DIFFERS"
        bad += state != "OK"
        print("CHECK %s sha256=%s path=%s" % (state, m[0] if m else "none", r["path"]))
    listed = {r["path"] for r in doc["files"]} | set(doc["optional_missing"])
    for x in sorted({r[0] for r in plan(root)} ^ listed):
        bad += 1
        print("CHECK PLAN_DIFFERS path=%s" % x)
    with open(need(root, SUBSET), "rb") as f:
        same = f.read() == subset_bytes(open_text(root, SOURCE))
    facts = [("subset", same), ("label_counts", label_section(root) == doc["label_counts"]),
             ("frozen_record", frozen_section(root) == doc["frozen_record"]),
             ("seed_resamples_rule", (doc["seed"], doc["resamples"], doc["directory_rule"]) == (SEED, RESAMPLES, DIR_RULE))]
    for name, ok in facts:
        bad += not ok
        print("CHECK %s %s" % ("OK" if ok else "DIFFERS", name))
    report(doc)
    print("STEP check files=%d problems=%d" % (len(doc["files"]), bad))
    return 4 if bad else 0


# ---------------------------------------------------------------- self-test

def self_test():
    def eq(what, got, want):
        if got != want:
            raise AssertionError("%s: got %r, want %r" % (what, got, want))

    def refused(f, *a):
        try:
            f(*a)
        except Refused:
            return True
        return False

    with tempfile.TemporaryDirectory() as t:
        os.makedirs(os.path.join(t, "d", "s"))
        for n, b in (("d/z", b"a"), ("d/s/y", b"b"), ("d/.DS_Store", b"junk")):
            with open(os.path.join(t, n), "wb") as f:
                f.write(b)
        # sha256("b") = 3e23... sorts before sha256("a") = ca97..., so the line of s/y comes first.
        want = ("3e23e8160039594a33894f6564e1b1348bbd7a0088d42c4acb73eeaed59c009d  s/y\n"
                "ca978112ca1bbdcafac231b39a23dc4da786eff8147c4e72b9807785afee48bb  z\n")
        eq("directory rule", dir_digest(os.path.join(t, "d")), (sha_bytes(want.encode()), 2))
        eq("directory row", measure(t, "d", "dir"), (sha_bytes(want.encode()), 2, "files"))
        eq("missing file", measure(t, "none", "file"), None)
        with open(os.path.join(t, "x.tsv"), "w") as f:
            f.write("pair_id\tlabel\nerp:1\tsame\nerp:2\t\n")
        eq("tsv rows", measure(t, "x.tsv", "file")[1], 2)
        eq("read tsv", read_tsv(os.path.join(t, "x.tsv")),
           [{"pair_id": "erp:1", "label": "same"}, {"pair_id": "erp:2", "label": ""}])
        # B1: JSON Lines in a .json file, and files that are neither.
        for n, b, want_rows in (("doc.json", b'{"a":\n1}', (None, "not counted")),
                                ("q.json", b'{"questions":[1,2]}', (2, "questions")),
                                ("lines.json", b'{"a":1}\n\n{"a":2}\n', (2, "JSON Lines objects")),
                                ("empty.json", b"", (0, "JSON Lines objects"))):
            with open(os.path.join(t, n), "wb") as f:
                f.write(b)
            eq("rows " + n, measure(t, n, "file")[1:], want_rows)
        for n, b in (("text.json", b"hello\n"), ("half.json", b'{"a":1}\n{"a":\n'), ("list.json", b"[1]\n[2]\n"),
                     ("bytes.json", b"\xff\xfe\x00"), ("bad.jsonl.gz", b"not gzip")):
            with open(os.path.join(t, n), "wb") as f:
                f.write(b)
            eq("refused " + n, refused(measure, t, n, "file"), True)
        # m6: a rebuild after raw output is refused unless a reason is given.
        eq("no raw yet", rebuild_gate(t, True, None), [])
        os.makedirs(os.path.join(t, "experiments", "p16-er", "raw", "l1"))
        os.makedirs(os.path.join(t, "experiments", "p16-x", "other", "run-a"))
        eq("empty raw directory", rebuild_gate(t, True, None), [])
        with open(os.path.join(t, "experiments", "p16-er", "raw", "l1", "run.json"), "w") as f:
            f.write("{}")
        os.makedirs(os.path.join(t, "experiments", "p16-answers", "raw", "run-b"))
        eq("rebuild refused", refused(rebuild_gate, t, True, None), True)
        eq("rebuild with a reason", rebuild_gate(t, True, "r"),
           ["experiments/p16-answers/raw/run-b", "experiments/p16-er/raw/l1/run.json"])
        eq("first write is not gated", rebuild_gate(t, False, None), [])
        with open(os.path.join(t, "d", "a.tfstate"), "w") as f:
            f.write("x")
        eq("state refused", refused(dir_digest, os.path.join(t, "d")), True)
    for p in ("a/x.tfplan", ".env", "a/.env.local", "a/secrets/b", "k.pem"):
        eq("guard " + p, refused(guard, p), True)
    eq("guard allows", refused(guard, QUEUE), False)
    src = {"format": "f", "runId": "r", "questions": [{"id": "q%02d" % i, "v": 0.1 * i} for i in range(1, 25)]}
    sub = json.loads(subset_bytes(json.dumps(src)).decode())
    eq("subset ids", [q["id"] for q in sub["questions"]], SUBSET_IDS)
    eq("subset size", len(SUBSET_IDS), 15)
    eq("subset fields", list(sub), list(src))
    eq("subset values", sub["questions"][0], src["questions"][0])
    short = dict(src, questions=src["questions"][:5])
    eq("subset missing", refused(subset_bytes, json.dumps(short)), True)
    eq("corrections", parse_corrections("| # | pair | old | new |\n|---|---|---|---|\n| 1 | erp:a | same | different |\n"),
       {"erp:a": ("same", "different")})
    c = count_labels([("same", "test", "WORK"), ("", "test", "WORK"), ("odd", "calibration", "WORK")])
    eq("counts", c["split=test"], {"same": 1, "different": 0, "unsure": 0, "unlabelled": 1, "total": 2})
    eq("other", c["all"]["other:odd"], 1)
    print("STEP self-test passed")
    return 0


def main(argv):
    ap = argparse.ArgumentParser(prog="p16_freeze.py")
    ap.add_argument("--root", default=os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
    mode = ap.add_mutually_exclusive_group()
    mode.add_argument("--self-test", action="store_true")
    mode.add_argument("--check", action="store_true")
    mode.add_argument("--force-rebuild", action="store_true")
    ap.add_argument("--allow-after-raw", metavar="REASON",
                    help="with --force-rebuild: rebuild although raw output exists; the reason goes into the manifest")
    a = ap.parse_args(argv)
    reason = None
    if a.allow_after_raw is not None:
        reason = a.allow_after_raw.strip()
        if not a.force_rebuild or not reason:
            ap.error("--allow-after-raw needs --force-rebuild and a non-empty reason")
    if a.self_test:
        return self_test()
    return check_mode(a.root) if a.check else write_mode(a.root, a.force_rebuild, reason)


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except Refused as e:
        print("REFUSED " + str(e), file=sys.stderr)
        sys.exit(4)
    except AssertionError as e:
        print("STEP self-test FAILED " + str(e), file=sys.stderr)
        sys.exit(1)
    except (OSError, EOFError, ValueError, KeyError, TypeError, AttributeError) as e:
        print("REFUSED unreadable or unexpected input: %s: %s" % (type(e).__name__, e), file=sys.stderr)
        sys.exit(4)
