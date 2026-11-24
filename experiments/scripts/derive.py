#!/usr/bin/env python3
"""Derive Phase 15 tables and plots from raw experiment data (P15-R3, P15-R5).

Owner: experiment-engineer. Run only by the human. Python 3.9 or newer, standard library only, no
network. Reads raw run directories, the pipeline run records, and the Hadoop and Spark summaries;
writes only to --out.

  python3 experiments/scripts/derive.py [--raw-root experiments] [--out experiments/results]
      [--cost-ledger docs/agent-runs/phase-15/cost-ledger.md]
      [--pipeline-runs releases/pipeline-runs]
      [--local-hadoop <dir>] [--local-spark <dir>] [--emr-hadoop <dir>] [--emr-spark <dir>]
  python3 experiments/scripts/derive.py --self-test   (synthetic data in a temporary directory)

Any raw file may also be gzipped (<name>.gz); the plain file wins when both exist.

Pipeline run records (--pipeline-runs, scholarchain.pipeline-run-record/<n>): every record is
listed in pipeline-runs.csv, failed and aborted ones included. The evidence object (since /3) gives
job durations, MapReduce framework counters (shuffle bytes, failed and killed task attempts), and
the job history. A Hadoop duration_ms from a record is the gap between S3 _SUCCESS times (whole
seconds; it includes job submission). A null or absent value stays empty.

ER policy: from evidence.er_policy_version or the Spark _run-manifest.json. When both sides state a
policy and the policies differ, a differing Spark hash is labelled a policy difference instead of a
MISMATCH; the label does not show that the policy caused every difference.

Run directories are <raw-root>/<experiment_id>/raw/<run-id>/. Every directory found is reported,
whatever its status (completed, partial, failed, aborted, no run record). A missing or unreadable
raw file is printed as MISSING and listed in missing.csv; nothing is interpolated or filled in.
Empty CSV cells mean "no value in the raw data".

Experiment E (e-retrieval-modes) is run by the retrieval tool, not by the runner, so a run directory
without run-record.json is expected there and labelled "tool output, no runner record". The tool's
RETRIEVAL_MODES, RETRIEVAL, and RETRIEVAL_RESULT lines are read from .txt files; a row of any status
is kept, with its backend.

runs.csv gives status_reasons: what the run record, phases.json, or the tool output states about why
a run is not completed. A run, graph run, or Hadoop run that does not agree between two files is
listed in missing.csv as RUN MISMATCH. Plot lines break where a sample is missing.

A pipeline record that says its cluster may be running (true or "unknown") or that it is incomplete
is listed at the top of tables.md and printed.

EMR: --emr-hadoop and --emr-spark are directories with the fetched EMR evidence; below each, the
files are found by schemaVersion (hadoop-run-summary-v2, spark-run-summary-v1, load-manifest-*),
and a j07-export directory is used for the Hadoop content hashes. Several EMR attempts below one
directory (for example the failed one and the fallback) are all reported.

Percentiles are nearest-rank. Latency percentiles cover every request that got an HTTP answer
(all statuses; *_2xx columns: 2xx only); requests without an answer are counted as status 0. An
answered request without a latency value stays in the request counts, is left out of the latency
percentiles and plots, and is counted in answered_no_latency and missing.csv.
Output is a function of the input files only: no clock is read. All times are UTC ISO-8601.
"""

import argparse
import collections
import contextlib
import csv
import datetime as dt
import gzip
import hashlib
import io
import json
import math
import os
import re
import sys
import tempfile
import zlib

UTC = dt.timezone.utc
TARGET_CPU = 50.0  # the target-tracking target in Terraform (work order 03)
BUCKET_SECONDS = 10
RUN_ID_RE = re.compile(rb"run-[0-9a-f]{32}")
LOCAL_HADOOP = "target/local-pipeline/run_id=run-725dd1e580431baee4b60d47c123bb71"
LOCAL_SPARK = "target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7"
COLORS = {"graph": "#1f77b4", "evidence": "#2ca02c", "query": "#d62728"}
EXTRA_COLORS = ["#9467bd", "#8c564b", "#e377c2", "#7f7f7f"]

MISSING = []


def missing(run, path, why):
    MISSING.append({"run": run, "file": path, "reason": why})
    print("MISSING %s: %s (%s)" % (run, path, why))


# --- reading ----------------------------------------------------------------------------------


def parse_time(v):
    """A datetime in UTC from an ISO-8601 string or epoch number, or None."""
    if isinstance(v, bool):
        return None
    if isinstance(v, (int, float)):
        return dt.datetime.fromtimestamp(v, UTC)
    if not isinstance(v, str):
        return None
    s = v.strip()
    if s.endswith("Z"):
        s = s[:-1] + "+00:00"
    m = re.match(r"^(.*?)\.(\d+)(.*)$", s)  # Python 3.9 reads only 3 or 6 fraction digits
    if m:
        s = m.group(1) + "." + (m.group(2) + "000000")[:6] + m.group(3)
    m = re.match(r"^(.*[+-]\d\d)(\d\d)$", s)
    if m and "T" in s:
        s = m.group(1) + ":" + m.group(2)
    try:
        t = dt.datetime.fromisoformat(s)
    except ValueError:
        return None
    return (t if t.tzinfo else t.replace(tzinfo=UTC)).astimezone(UTC)


def iso(t):
    if t is None:
        return ""
    return t.strftime("%Y-%m-%dT%H:%M:%S.") + "%03dZ" % (t.microsecond // 1000)


READ_ERRORS = (OSError, EOFError, ValueError, zlib.error)


def actual(path):
    """The plain file, else its gzipped form, else None."""
    for p in (path, path + ".gz"):
        if os.path.isfile(p):
            return p
    return None


def open_text(path):
    if path.endswith(".gz"):
        return gzip.open(path, "rt", encoding="utf-8", errors="replace")
    return open(path, encoding="utf-8", errors="replace")


def logical_names(files):
    """File names without .gz, each once (a plain file and its gzipped form are one file)."""
    return sorted(set(f[:-3] if f.endswith(".gz") else f for f in files))


def read_json(run, path):
    p = actual(path)
    if p is None:
        missing(run, path, "not found")
        return None
    try:
        with open_text(p) as f:
            return json.load(f)
    except READ_ERRORS as e:
        missing(run, p, "unreadable: " + type(e).__name__)
        return None


def read_jsonl(run, path):
    p = actual(path)
    if p is None:
        missing(run, path, "not found")
        return []
    rows = []
    bad = 0
    try:
        with open_text(p) as f:
            for line in f:
                if not line.strip():
                    continue
                try:
                    v = json.loads(line)
                except ValueError:
                    bad += 1
                    continue
                if isinstance(v, dict):
                    rows.append(v)
                else:
                    bad += 1
    except READ_ERRORS as e:  # for example a truncated gzip file: the rows read so far are kept
        missing(run, p, "read stopped after %d row(s): %s" % (len(rows), type(e).__name__))
    if bad:
        missing(run, path, "%d unreadable line(s) not counted" % bad)
    return rows


def first(d, *keys):
    for k in keys:
        if isinstance(d, dict) and d.get(k) is not None:
            return d[k]
    return None


def walk(v):
    """Every dict inside a JSON value."""
    if isinstance(v, dict):
        yield v
        for x in v.values():
            for y in walk(x):
                yield y
    elif isinstance(v, list):
        for x in v:
            for y in walk(x):
                yield y


def percentile(values, p):
    if not values:
        return None
    s = sorted(values)
    return s[max(1, math.ceil(p / 100.0 * len(s))) - 1]


def num(v, digits=2):
    if v is None or v == "":
        return ""
    return ("%." + str(digits) + "f") % v


def short(service):
    """scholarchain-dev-graph -> graph."""
    return str(service).rsplit("/", 1)[-1].rsplit("-", 1)[-1]


# --- writing ----------------------------------------------------------------------------------


def write_csv(out, name, fields, rows):
    with open(os.path.join(out, name), "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=fields, extrasaction="ignore", lineterminator="\n")
        w.writeheader()
        for r in rows:
            w.writerow({k: ("" if r.get(k) is None else r.get(k)) for k in fields})


def md_table(title, fields, rows):
    lines = ["## " + title, ""]
    if not rows:
        return lines + ["No rows: no raw data for this table.", ""]
    lines.append("| " + " | ".join(fields) + " |")
    lines.append("|" + "---|" * len(fields))
    for r in rows:
        cells = ["" if r.get(k) is None else str(r.get(k)) for k in fields]
        lines.append("| " + " | ".join(c.replace("|", "\\|").replace("\n", " ") for c in cells) + " |")
    return lines + [""]


def esc(s):
    return str(s).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace('"', "&quot;")


def color_of(name, names):
    if name in COLORS:
        return COLORS[name]
    return EXTRA_COLORS[sorted(names).index(name) % len(EXTRA_COLORS)]


def segments(pts, max_gap):
    """The sorted points split wherever two neighbours are more than max_gap seconds apart."""
    out = []
    for t, v in sorted(pts):
        if out and (t - out[-1][-1][0]).total_seconds() <= max_gap:
            out[-1].append((t, v))
        else:
            out.append([(t, v)])
    return out


def svg_timeline(path, title, start, end, phases, panels, marks):
    """panels: [(label, unit, {series: [(t, v)]}, step, max_gap)]. No point is drawn that is not in
    data, and no line bridges a gap longer than max_gap seconds (a lone point is a dot)."""
    width, left, right, ph, gap, top = 1100, 70, 20, 150, 45, 60
    height = top + len(panels) * (ph + gap) + 40
    span = max(1.0, (end - start).total_seconds())

    def x(t):
        return left + (width - left - right) * (t - start).total_seconds() / span

    o = ['<svg xmlns="http://www.w3.org/2000/svg" width="%d" height="%d" font-family="sans-serif" font-size="11">' % (width, height),
         '<rect width="100%" height="100%" fill="white"/>',
         '<text x="%d" y="20" font-size="14">%s</text>' % (left, esc(title)),
         '<text x="%d" y="36">UTC, %s to %s; lines break where a sample is missing</text>' % (left, iso(start), iso(end))]
    for i, (label, unit, series, step, max_gap) in enumerate(panels):
        y0 = top + i * (ph + gap)
        yb = y0 + ph
        values = [v for pts in series.values() for _, v in pts]
        vmax = max(values) if values else 1.0
        vmax = vmax * 1.1 if vmax > 0 else 1.0
        o.append('<rect x="%d" y="%d" width="%d" height="%d" fill="none" stroke="#999"/>' % (left, y0, width - left - right, ph))
        o.append('<text x="%d" y="%d">%s (%s)</text>' % (left, y0 - 6, esc(label), esc(unit)))
        for frac in (0.0, 0.5, 1.0):
            yy = yb - ph * frac
            o.append('<text x="%d" y="%.1f" text-anchor="end">%s</text>' % (left - 6, yy + 4, num(vmax * frac)))
        for p in phases:
            if p["start"] is not None and start <= p["start"] <= end:
                o.append('<line x1="%.1f" x2="%.1f" y1="%d" y2="%d" stroke="#bbb" stroke-dasharray="3,3"/>' % (x(p["start"]), x(p["start"]), y0, yb))
                if i == 0:
                    o.append('<text x="%.1f" y="%d" font-size="9" fill="#555">%s</text>' % (x(p["start"]) + 2, y0 + 10, esc(p["name"])))
        for t, text in marks:
            if start <= t <= end:
                o.append('<line x1="%.1f" x2="%.1f" y1="%d" y2="%d" stroke="#ff7f0e"><title>%s</title></line>' % (x(t), x(t), y0, yb, esc(text)))
        if not values:
            o.append('<text x="%d" y="%d" fill="#a00">no raw data</text>' % (left + 10, y0 + ph // 2))
        for k, name in enumerate(sorted(series)):
            pts = series[name]
            if not pts:
                continue
            c = color_of(name, series)
            for part in segments(pts, max_gap):
                coords = []
                for t, v in part:
                    if step and coords:
                        coords.append((x(t), coords[-1][1]))
                    coords.append((x(t), yb - ph * v / vmax))
                if len(part) == 1:
                    o.append('<circle cx="%.1f" cy="%.1f" r="1.5" fill="%s"/>' % (coords[0] + (c,)))
                else:
                    o.append('<polyline fill="none" stroke="%s" stroke-width="1.5" points="%s"/>' % (c, " ".join("%.1f,%.1f" % q for q in coords)))
            o.append('<text x="%d" y="%d" fill="%s">%s</text>' % (width - right - 130 * (len(series) - k), y0 - 6, c, esc(name)))
    yb = height - 30
    for j in range(7):
        t = start + dt.timedelta(seconds=span * j / 6)
        o.append('<text x="%.1f" y="%d" text-anchor="middle">%s</text>' % (x(t), yb, t.strftime("%H:%M:%SZ")))
    o.append("</svg>")
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(o) + "\n")


def svg_latency(path, title, rows):
    """Grouped bars p50, p95, p99 per phase (log scale), from the ALL-routes phase rows."""
    rows = [r for r in rows if r["p50_ms"] != ""]
    width, height, left, top, bottom = 900, 360, 70, 50, 300
    o = ['<svg xmlns="http://www.w3.org/2000/svg" width="%d" height="%d" font-family="sans-serif" font-size="11">' % (width, height),
         '<rect width="100%" height="100%" fill="white"/>',
         '<text x="%d" y="20" font-size="14">%s</text>' % (left, esc(title))]
    if not rows:
        o.append('<text x="%d" y="100" fill="#a00">no raw data</text>' % left)
    else:
        vals = [max(0.1, float(r[k])) for r in rows for k in ("p50_ms", "p95_ms", "p99_ms")]
        lo = math.floor(math.log10(min(vals)))
        hi = max(lo + 1, math.ceil(math.log10(max(vals))))

        def y(v):
            return bottom - (bottom - top) * (math.log10(max(0.1, v)) - lo) / (hi - lo)

        for e in range(lo, hi + 1):
            o.append('<line x1="%d" x2="%d" y1="%.1f" y2="%.1f" stroke="#ddd"/>' % (left, width - 20, y(10.0 ** e), y(10.0 ** e)))
            o.append('<text x="%d" y="%.1f" text-anchor="end">%g ms</text>' % (left - 6, y(10.0 ** e) + 4, 10.0 ** e))
        w = (width - left - 20) / float(len(rows))
        for i, r in enumerate(rows):
            for j, (k, c) in enumerate((("p50_ms", "#1f77b4"), ("p95_ms", "#ff7f0e"), ("p99_ms", "#d62728"))):
                v = float(r[k])
                o.append('<rect x="%.1f" y="%.1f" width="%.1f" height="%.1f" fill="%s"><title>%s %s</title></rect>' % (
                    left + w * i + w * (0.1 + 0.26 * j), y(v), w * 0.24, max(0.0, bottom - y(v)), c, k, r[k]))
            o.append('<text x="%.1f" y="%d" text-anchor="middle">%s</text>' % (left + w * (i + 0.5), bottom + 16, esc(r["phase"] + (" (aborted)" if r["aborted"] else ""))))
            n = "n=%s" % r["requests"] + (" (%d without latency)" % r["answered_no_latency"] if r["answered_no_latency"] else "")
            o.append('<text x="%.1f" y="%d" text-anchor="middle" fill="#555">%s</text>' % (left + w * (i + 0.5), bottom + 30, n))
        o.append('<text x="%d" y="38">blue p50, orange p95, red p99; log scale</text>' % left)
    o.append("</svg>")
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(o) + "\n")


# --- http-load runs ---------------------------------------------------------------------------


def load_phases(run, d, reasons):
    """The phases; what phases.json says went wrong is appended to reasons."""
    doc = read_json(run, os.path.join(d, "phases.json"))
    if doc is None:
        return []
    items = doc.get("phases") if isinstance(doc, dict) else doc
    out = []
    for p in items if isinstance(items, list) else []:
        if isinstance(p, dict):
            out.append({"name": str(p.get("name")), "concurrency": p.get("concurrency"),
                        "start": parse_time(first(p, "start_utc", "start")),
                        "end": parse_time(first(p, "end_utc", "end")),
                        "scheduled_end": parse_time(p.get("scheduled_end_utc")),
                        "aborted": p.get("aborted"), "cap_reached": p.get("cap_reached")})
            if p.get("aborted"):
                reasons.append("phase %s aborted" % p.get("name"))
    if isinstance(doc, dict):
        if doc.get("stopped"):
            reasons.append("load generator stopped: %s" % doc["stopped"])
        if doc.get("cap_event"):
            reasons.append("request cap reached")
        if doc.get("worker_errors"):
            reasons.append("%d load generator worker error(s)" % len(doc["worker_errors"]))
        for name in doc.get("phases_not_run") or []:
            reasons.append("phase %s not run" % name)
            missing(run, "phases.json", "phase %s was not run (stopped: %s)" % (name, doc.get("stopped")))
        if doc.get("cap_event"):
            missing(run, "phases.json", "request cap reached: " + json.dumps(doc["cap_event"], sort_keys=True))
        for e in doc.get("worker_errors") or []:
            missing(run, "phases.json", "load generator worker error: %s" % e)
    return out


def phase_rows(run, exp, phases, reqs):
    rows = []
    errors = []
    by = collections.defaultdict(list)
    for r in reqs:
        by[str(r.get("phase"))].append(r)
    for name in sorted(set(by) - set(p["name"] for p in phases)):
        missing(run, "phases.json", "requests name phase %s, which phases.json does not hold" % name)
    for p in phases + [{"name": n, "concurrency": None, "start": None, "end": None}
                       for n in sorted(set(by) - set(q["name"] for q in phases))]:
        sel = by.get(p["name"], [])
        unmeasured = sum(1 for r in sel if r.get("status") and r.get("latency_ms") is None)
        if unmeasured:
            missing(run, "requests.jsonl", "phase %s: %d answered request(s) without latency_ms, not in the latency percentiles and plots" % (
                p["name"], unmeasured))
        dur = (p["end"] - p["start"]).total_seconds() if p["start"] and p["end"] else None
        groups = [("ALL", sel)] + [(rt, [r for r in sel if r.get("route") == rt])
                                   for rt in sorted(set(str(r.get("route")) for r in sel))]
        for route, rs in groups:
            answered = [float(r["latency_ms"]) for r in rs if r.get("status") and r.get("latency_ms") is not None]
            ok = [r for r in rs if isinstance(r.get("status"), int) and 200 <= r["status"] < 300]
            okl = [float(r["latency_ms"]) for r in ok if r.get("latency_ms") is not None]
            rows.append({"experiment_id": exp, "run_id": run, "phase": p["name"], "concurrency": p["concurrency"],
                         "aborted": p.get("aborted"), "cap_reached": p.get("cap_reached"), "route": route, "start_utc": iso(p["start"]), "end_utc": iso(p["end"]),
                         "duration_s": num(dur, 1), "requests": len(rs), "ok_2xx": len(ok),
                         "failed": len(rs) - len(ok),
                         "error_rate": num((len(rs) - len(ok)) / float(len(rs)), 5) if rs else "",
                         "throughput_rps": num(len(rs) / dur) if dur else "",
                         "throughput_2xx_rps": num(len(ok) / dur) if dur else "",
                         "p50_ms": num(percentile(answered, 50)), "p95_ms": num(percentile(answered, 95)),
                         "p99_ms": num(percentile(answered, 99)),
                         "max_ms": num(max(answered) if answered else None),
                         "p50_2xx_ms": num(percentile(okl, 50)), "p95_2xx_ms": num(percentile(okl, 95)),
                         "p99_2xx_ms": num(percentile(okl, 99)), "scheduled_end_utc": iso(p.get("scheduled_end")),
                         "answered_no_latency": sum(1 for r in rs if r.get("status") and r.get("latency_ms") is None)})
        cnt = collections.Counter((str(r.get("route")), str(r.get("status")), str(r.get("error"))) for r in sel)
        for (route, status, err), n in sorted(cnt.items()):
            errors.append({"experiment_id": exp, "run_id": run, "phase": p["name"], "route": route,
                           "status": status, "error": "" if err == "None" else err, "requests": n,
                           "share_of_phase": num(n / float(len(sel)), 5)})
    return rows, errors


def query_rows(run, exp, reqs):
    """One row per full query: the answer time includes job polls (2.5 s steps)."""
    out = []
    qs = [r for r in reqs if r.get("route") in ("query", "query-result", "query-replay")]
    qs.sort(key=lambda r: str(r.get("ts_start")))
    current = None
    for r in qs:
        if r.get("route") == "query":
            current = {"experiment_id": exp, "run_id": run, "question": r.get("target"),
                       "start_utc": r.get("ts_start"), "post_status": r.get("status"),
                       "post_latency_ms": r.get("latency_ms"), "polls": 0, "answered": r.get("status") == 200,
                       "answer_seconds": num(float(r["latency_ms"]) / 1000.0, 3)
                       if r.get("status") == 200 and r.get("latency_ms") is not None else "",
                       "replay_status": "", "replay_latency_ms": "", "replay_note": ""}
            out.append(current)
        elif current is None:
            missing(run, "requests.jsonl", "a %s row without a query row" % r.get("route"))
        elif r.get("route") == "query-result":
            current["polls"] += 1
            if r.get("status") == 200 and not current["answered"]:
                a, b = parse_time(current["start_utc"]), parse_time(r.get("ts_end"))
                current["answered"] = True
                current["answer_seconds"] = num((b - a).total_seconds(), 3) if a and b else ""
        else:
            current["replay_status"] = r.get("status")
            current["replay_latency_ms"] = r.get("latency_ms")
            current["replay_note"] = r.get("error")
    return out


def bucket_series(reqs):
    """10 s buckets by ts_end: rps, failed per s, and p95 of answered requests, per service."""
    svc = {"graph-node": "graph", "graph-neighbors": "graph", "evidence": "evidence", "explain": "evidence"}
    n = collections.Counter()
    bad = collections.Counter()
    lat = collections.defaultdict(list)
    for r in reqs:
        s = svc.get(r.get("route"), "query")
        t = parse_time(r.get("ts_end"))
        if t is None:
            continue
        b = int(t.timestamp()) // BUCKET_SECONDS * BUCKET_SECONDS
        n[(s, b)] += 1
        if not (isinstance(r.get("status"), int) and 200 <= r["status"] < 300):
            bad[(s, b)] += 1
        if r.get("status") and r.get("latency_ms") is not None:
            lat[(s, b)].append(float(r["latency_ms"]))
    rps, fail, p95 = collections.defaultdict(list), collections.defaultdict(list), collections.defaultdict(list)
    for (s, b), c in n.items():
        t = dt.datetime.fromtimestamp(b, UTC)
        rps[s].append((t, c / float(BUCKET_SECONDS)))
        fail[s].append((t, bad[(s, b)] / float(BUCKET_SECONDS)))
        if lat[(s, b)]:
            p95[s].append((t, percentile(lat[(s, b)], 95)))
    return rps, fail, p95


TIME_KEYS = ("ts_utc", "ts", "utc", "timestamp", "time_utc", "poll_utc", "polled_utc", "time")


def load_polls(run, d):
    """Rows (t, t_end, service, desired, running, pending) and the failed polls of ecs-services.jsonl.
    t_end is None when the line states no usable poll end (absent, unreadable, or before t)."""
    rows, failed = [], 0
    for line in read_jsonl(run, os.path.join(d, "ecs-services.jsonl")):
        t = parse_time(first(line, *TIME_KEYS))
        t_end = parse_time(line.get("ts_end"))
        if t is None or (t_end is not None and t_end < t):
            t_end = None
        if line.get("error"):
            failed += 1
            missing(run, "ecs-services.jsonl", "failed or incomplete poll at %s" % (iso(t) or "unknown time"))
            if not line.get("services"):
                continue  # an incomplete poll keeps the services it did return
        items = [x for x in walk(line) if first(x, "running", "runningCount", "running_count") is not None]
        if t is None or not items:
            missing(run, "ecs-services.jsonl", "a line without a time or task counts was not used")
            continue
        for x in items:
            name = first(x, "service", "serviceName", "service_name", "name")
            if name is None:
                missing(run, "ecs-services.jsonl", "a task count without a service name was not used")
                continue
            rows.append({"t": t, "t_end": t_end, "service": short(name),
                         "desired": first(x, "desired", "desiredCount", "desired_count"),
                         "running": first(x, "running", "runningCount", "running_count"),
                         "pending": first(x, "pending", "pendingCount", "pending_count")})
    rows.sort(key=lambda r: (r["t"], r["service"]))
    return rows, failed


def load_metrics(run, d):
    """[{namespace, metric, stat, dims, t, value}]. A series whose identity the file does not state
    is kept as metric "unidentified:<file>:<id>"; identities are never guessed."""
    folder = os.path.join(d, "metrics")
    if not os.path.isdir(folder):
        missing(run, folder, "not found")
        return []
    out = []
    for fn in logical_names(os.listdir(folder)):
        if not fn.endswith(".json"):
            continue
        doc = read_json(run, os.path.join(folder, fn))
        if doc is None:
            continue
        if isinstance(doc, dict) and doc.get("ok") is False:
            missing(run, "metrics/" + fn, "the collection read failed")
        ids = {}
        own = None
        for x in walk(doc):
            ident = None
            stat = x.get("MetricStat")
            if isinstance(stat, dict) and isinstance(stat.get("Metric"), dict):
                m = stat["Metric"]
                dims = dict((q.get("Name"), q.get("Value")) for q in m.get("Dimensions") or [])
                ident = (m.get("Namespace"), m.get("MetricName"), stat.get("Stat"), dims)
            elif x.get("namespace") and x.get("metric_name"):
                ident = (x["namespace"], x["metric_name"], x.get("stat"), x.get("dimensions") or {})
            if ident is not None:
                qid = first(x, "Id", "id")
                if qid is not None:
                    ids[str(qid)] = ident
                own = ident if own is None or own == ident else False
        for x in walk(doc):
            if not (isinstance(x.get("Timestamps"), list) and isinstance(x.get("Values"), list)):
                continue
            qid = str(first(x, "Id", "id"))
            ident = ids.get(qid) or (own if own else None)
            if ident is None:
                ident = ("", "unidentified:%s:%s" % (fn, qid), "", {})
                missing(run, "metrics/" + fn, "series %s does not state its metric" % qid)
            if not x["Values"]:
                missing(run, "metrics/" + fn, "no data points: %s %s %s %s" % (
                    ident[0], ident[1], ident[2], json.dumps(ident[3], sort_keys=True)))
            for t, v in zip(x["Timestamps"], x["Values"]):
                pt = parse_time(t)
                if pt is not None:
                    out.append({"namespace": ident[0], "metric": ident[1], "stat": ident[2], "dims": ident[3], "t": pt, "value": v})
    out.sort(key=lambda r: (str(r["namespace"]), str(r["metric"]), str(r["stat"]), json.dumps(r["dims"], sort_keys=True), r["t"]))
    return out


def ecs_series(metrics, metric, stat):
    out = collections.defaultdict(list)
    for m in metrics:
        if m["namespace"] == "AWS/ECS" and m["metric"] == metric and m["stat"] == stat:
            name = m["dims"].get("ServiceName")
            if name:
                out[short(name)].append((m["t"], float(m["value"])))
    return out


def scaling_rows(run, exp, d, phases, polls, cpu, start, end):
    """One row per Application Auto Scaling activity in or after the run window. A row after it has
    in_window False (no poll covers it) and is also counted in missing.csv, as are the activities
    before the window, which get no row.

    scale-out: detection_s = activity start minus the first 1-minute CPU Average above the target
    since the service's previous scaling activity; with no previous one, a minute that begins up to
    60 s before the run window also counts. The target-tracking alarm needs several such minutes.
    scale-in: detection_s = activity start minus the start of the first phase with concurrency 0.
    desired_before comes from the last poll that ended in a second before the activity's own second:
    poll times are whole seconds, so a poll that ended in the activity's second, or later, may have
    read the new count. effect_s = the end of the first other poll with running equal to the set
    count, minus the activity start (late by up to one poll interval; the truncated poll end can make
    it up to 1 s early). A poll without an end uses its start for both rules. effect_note says when
    that happened, and when a negative lag is shown as 0.0."""
    doc = read_json(run, os.path.join(d, "scaling-activities.json"))
    acts = []
    late = []
    early = unreadable = 0
    seen = set()
    for x in walk(doc) if doc is not None else []:
        if x.get("ok") is False:
            missing(run, "scaling-activities.json", "the collection read failed for %s" % x.get("service"))
        if not (x.get("StartTime") and x.get("ResourceId")):
            continue
        aid = x.get("ActivityId") or (x.get("StartTime"), x.get("ResourceId"))
        if aid in seen:
            continue
        seen.add(aid)
        t = parse_time(x.get("StartTime"))
        if t is None:
            unreadable += 1
        elif start is not None and t < start:
            early += 1
        else:
            acts.append((t, x))
            if end is not None and t > end:
                late.append("%s %s" % (short(x["ResourceId"]), iso(t)))
    if unreadable:
        missing(run, "scaling-activities.json", "%d activity(ies) with an unreadable start time not listed" % unreadable)
    if early:
        missing(run, "scaling-activities.json", "%d activity(ies) before the run window (from %s) not listed" % (early, iso(start)))
    if late:
        missing(run, "scaling-activities.json", "%d activity(ies) after the run window (to %s), listed with in_window False: %s" % (
            len(late), iso(end), "; ".join(sorted(late))))
    acts.sort(key=lambda q: (q[0], str(q[1].get("ResourceId"))))
    cool = next((p["start"] for p in phases if p.get("concurrency") == 0 and p["start"]), None)
    rows = []
    last = {}
    for t, x in acts:
        svc = short(x["ResourceId"])
        m = re.search(r"desired count to (\d+)", str(x.get("Description")))
        new = int(m.group(1)) if m else None
        second = t.replace(microsecond=0)
        before = [r for r in polls if r["service"] == svc and (r["t_end"] or r["t"]) < second and r["desired"] is not None]
        old = before[-1]["desired"] if before else None
        cause = str(x.get("Cause") or "")
        kind, basis = "unknown", ""
        if x.get("NotScaledReasons"):
            kind, basis = "not-scaled", "NotScaledReasons"
        elif new is not None and old is not None and new != old:
            kind, basis = ("scale-out" if new > old else "scale-in"), "poll"
        elif "AlarmHigh" in cause:
            kind, basis = "scale-out", "alarm name"
        elif "AlarmLow" in cause:
            kind, basis = "scale-in", "alarm name"
        ref, det = None, None
        if kind == "scale-out":
            since = last.get(svc)
            if since is None and start is not None:
                since = start - dt.timedelta(seconds=60)  # slack only before the first activity
            hits = [q for q, v in sorted(cpu.get(svc, [])) if v > TARGET_CPU and q <= t and (since is None or q >= since)]
            ref = hits[0] if hits else None
        elif kind == "scale-in":
            ref = cool if cool is not None and cool <= t else None
        if ref is not None:
            det = (t - ref).total_seconds()
        eff, notes = None, []
        if new is not None and kind != "not-scaled" and x.get("StatusCode") in (None, "Successful", "InProgress"):
            after = [r for r in polls if r["service"] == svc and (r["t_end"] or r["t"]) >= second and r["running"] == new]
            if after:
                raw = ((after[0]["t_end"] or after[0]["t"]) - t).total_seconds()
                eff = max(0.0, raw)
                if after[0]["t_end"] is None:
                    notes.append("no usable poll end; poll start used")
                if raw < 0:
                    notes.append("raw lag %s s shown as 0.0 (same-second poll or clock offset)" % num(raw, 3))
        ph = [p["name"] for p in phases if p["start"] and p["end"] and p["start"] <= t < p["end"]]
        rows.append({"experiment_id": exp, "run_id": run, "service": svc, "event": kind, "direction_basis": basis,
                     "activity_start_utc": iso(t), "activity_end_utc": iso(parse_time(x.get("EndTime"))),
                     "status": x.get("StatusCode"), "desired_before": old, "desired_after": new,
                     "in_window": None if end is None else t <= end,
                     "phase": ph[0] if ph else "", "reference_utc": iso(ref), "detection_s": num(det, 1),
                     "effect_s": num(eff, 1), "effect_note": "; ".join(notes), "description": x.get("Description"), "cause": cause[:400]})
        if kind in ("scale-out", "scale-in"):
            last[svc] = t
    return rows


def count_change_rows(run, exp, polls):
    rows = []
    prev = {}
    for r in polls:
        key = (r["desired"], r["running"], r["pending"])
        if r["service"] in prev and prev[r["service"]] != key:
            old = prev[r["service"]]
            rows.append({"experiment_id": exp, "run_id": run, "poll_utc": iso(r["t"]), "service": r["service"],
                         "desired_before": old[0], "desired": key[0], "running_before": old[1], "running": key[1],
                         "pending_before": old[2], "pending": key[2]})
        prev[r["service"]] = key
    return rows


def recovery_rows(run, exp, reqs):
    """Per service: first and last failed request and the first 2xx after the last failure."""
    svc = {"graph-node": "graph", "graph-neighbors": "graph", "evidence": "evidence", "explain": "evidence"}
    by = collections.defaultdict(list)
    for r in reqs:
        if r.get("route") in svc:
            by[svc[r["route"]]].append(r)
    out = []
    for s in sorted(by):
        rs = sorted(by[s], key=lambda r: str(r.get("ts_end")))
        bad = [r for r in rs if not (isinstance(r.get("status"), int) and 200 <= r["status"] < 300)]
        after = [r for r in rs if bad and str(r.get("ts_end")) > str(bad[-1].get("ts_end")) and r.get("status") == 200]
        a = parse_time(bad[0].get("ts_end")) if bad else None
        b = parse_time(after[0].get("ts_end")) if after else None
        out.append({"experiment_id": exp, "run_id": run, "service": s, "requests": len(rs), "failed": len(bad),
                    "first_failure_utc": bad[0].get("ts_end") if bad else "",
                    "last_failure_utc": bad[-1].get("ts_end") if bad else "",
                    "first_ok_after_last_failure_utc": iso(b),
                    "failure_window_s": num((b - a).total_seconds(), 1) if a and b else ""})
    return out


def status_reasons(rec, kind):
    """Why a run record is not completed, by the rules of exp_http_status; only what the record states."""
    out = []
    ab = rec.get("aborted")
    if ab:
        out.append("aborted at step %s (exit %s)" % (first(ab, "step"), first(ab, "exit_code")))
    if (rec.get("expectations") or {}).get("stopped_at_deadline"):
        out.append("stopped at max_duration_minutes")
    if rec.get("execution_status") not in (None, "SUCCEEDED"):
        out.append("execution status %s" % rec["execution_status"])
    if kind != "http-load":
        return out
    h = rec.get("http_load")
    if not isinstance(h, dict):
        return out + ["the record has no http_load object"]
    q, lg = h.get("requests") or {}, h.get("loadgen") or {}
    poll, coll = h.get("poller") or {}, h.get("collection") or {}
    if h.get("bound_exceeded"):
        out.append("bound exceeded: %s" % h["bound_exceeded"])
    if q.get("sent") is not None and q.get("ok") != q["sent"]:
        out.append("%s of %s request(s) answered 200 (by status %s)" % (
            q.get("ok"), q["sent"], json.dumps(q.get("by_status"), sort_keys=True)))
    if q.get("malformed"):
        out.append("%s malformed request line(s)" % q["malformed"])
    if q.get("phases_done") != q.get("phases_planned"):
        out.append("%s of %s planned phase(s) ran" % (q.get("phases_done"), q.get("phases_planned")))
    if lg and lg.get("exit_code") != 0:
        out.append("load generator exit code %s" % lg.get("exit_code"))
    if poll.get("polls") == 0:
        out.append("no poll")
    if poll.get("failed_polls"):
        out.append("%s failed poll(s)" % poll["failed_polls"])
    if coll.get("failed_reads"):
        out.append("%s failed collection read(s)" % coll["failed_reads"])
    if h.get("actions_unconfirmed"):
        out.append("%s unconfirmed action(s)" % h["actions_unconfirmed"])
    return out


def http_load_run(run, exp, d, t):
    reasons = []
    phases = load_phases(run, d, reasons)
    reqs = read_jsonl(run, os.path.join(d, "requests.jsonl"))
    polls, failed_polls = load_polls(run, d)
    metrics = load_metrics(run, d)
    events_doc = read_json(run, os.path.join(d, "ecs-service-events.json"))
    for name, doc in (("ecs-service-events.json", events_doc),):
        for x in (doc or {}).get("services") or []:
            if x.get("ok") is False:
                missing(run, name, "the collection read failed for %s" % x.get("service"))
    actions = []
    if actual(os.path.join(d, "actions.jsonl")):
        actions = read_jsonl(run, os.path.join(d, "actions.jsonl"))
    elif exp.startswith("f-"):
        missing(run, os.path.join(d, "actions.jsonl"), "not found")
    for x in actions:
        t["actions"].append({"experiment_id": exp, "run_id": run, "ts_utc": x.get("ts"), "action": x.get("action"),
                             "event": x.get("event"), "service": x.get("service"), "detail": x.get("detail")})
    times = [p["start"] for p in phases if p["start"]] + [p["end"] for p in phases if p["end"]] + [r["t"] for r in polls]
    start, end = (min(times), max(times)) if times else (None, None)
    rows, errors = phase_rows(run, exp, phases, reqs)
    t["phases"] += rows
    t["errors"] += errors
    t["queries"] += query_rows(run, exp, reqs)
    if exp.startswith("f-"):
        t["recovery"] += recovery_rows(run, exp, reqs)
    for r in polls:
        t["tasks"].append({"experiment_id": exp, "run_id": run, "poll_utc": iso(r["t"]), "service": r["service"],
                           "desired": r["desired"], "running": r["running"], "pending": r["pending"]})
    t["changes"] += count_change_rows(run, exp, polls)
    for m in metrics:
        t["metrics"].append({"experiment_id": exp, "run_id": run, "namespace": m["namespace"], "metric": m["metric"],
                             "stat": m["stat"], "dimensions": json.dumps(m["dims"], sort_keys=True),
                             "period_start_utc": iso(m["t"]), "value": m["value"]})
    cpu = ecs_series(metrics, "CPUUtilization", "Average")
    events = scaling_rows(run, exp, d, phases, polls, cpu, start, end)
    t["scaling"] += events
    samples = ecs_series(metrics, "CPUUtilization", "SampleCount")
    for s in sorted(samples):
        for q, v in sorted(samples[s]):
            seen = [r["running"] for r in polls if r["service"] == s and q <= r["t"] < q + dt.timedelta(seconds=60) and r["running"] is not None]
            if seen:
                t["check"].append({"experiment_id": exp, "run_id": run, "service": s, "minute_utc": iso(q),
                                   "sample_count": num(v, 0), "poll_running_min": min(seen), "poll_running_max": max(seen),
                                   "agrees": min(seen) <= v <= max(seen)})
    if start is not None and end > start:
        running = collections.defaultdict(list)
        for r in polls:
            if r["running"] is not None:
                running[r["service"]].append((r["t"], float(r["running"])))
        rps, fail, p95 = bucket_series(reqs)
        inside = dict((s, [q for q in pts if start <= q[0] <= end]) for s, pts in cpu.items())
        marks = [(parse_time(e["activity_start_utc"]), "%s %s" % (e["service"], e["event"])) for e in events]
        for x in actions:
            at = parse_time(x.get("ts"))
            if at is not None:
                marks.append((at, "%s %s" % (x.get("action"), x.get("event"))))
        # The last value is 1.5 sampling periods: one missing sample breaks the line.
        bucket_gap = 1.5 * BUCKET_SECONDS
        panels = [("Running tasks, 15 s poll", "tasks", running, True, 22.5),
                  ("ECS CPUUtilization Average, 60 s", "%", inside, False, 90.0),
                  ("Requests per second, 10 s", "rps", rps, False, bucket_gap),
                  ("Failed requests per second, 10 s", "rps", fail, False, bucket_gap),
                  ("Client p95 latency, 10 s", "ms", p95, False, bucket_gap)]
        svg_timeline(os.path.join(t["out"], "timeline-%s.svg" % run), "%s: %s" % (exp, run), start, end, phases, panels, marks)
        svg_latency(os.path.join(t["out"], "latency-%s.svg" % run), "%s: latency per phase" % run,
                    [r for r in rows if r["route"] == "ALL"])
    else:
        missing(run, "plots", "no timestamps in phases.json or ecs-services.jsonl; no plot")
    return {"requests_recorded": len(reqs), "failed_polls": failed_polls}, reasons


# --- EMR --------------------------------------------------------------------------------------


def find_docs(root, label):
    """[(path, doc)] of the summary and manifest JSON files below root."""
    out = []
    if root is None or not os.path.isdir(root):
        missing(label, str(root), "directory not found")
        return out
    for base, dirs, files in os.walk(root):
        dirs[:] = sorted(x for x in dirs if not x.startswith((".", "part-")))
        for fn in logical_names(files):
            # run-bounded-pipeline.sh keeps the fetched export manifests in export-manifests/.
            if fn.endswith(".json") and not fn.startswith(".") and (
                    "summary" in fn or fn == "_run-manifest.json" or
                    os.path.basename(base) in ("manifests", "export-manifests")):
                p = os.path.join(base, fn)
                doc = read_json(label, p)
                if doc is not None:
                    out.append((p, doc))
    return out


SHUFFLE = "REDUCE_SHUFFLE_BYTES"


def counter_value(counters, name):
    return next((c.get("value") for c in counters or [] if c.get("name") == name), None)


def attempt_counts(counters):
    """Failed and killed task attempts. MapReduce prints no line for a counter it never touched, so
    an absent counter stays empty (not 0)."""
    return {"failed_map_attempts": counter_value(counters, "NUM_FAILED_MAPS"),
            "failed_reduce_attempts": counter_value(counters, "NUM_FAILED_REDUCES"),
            "killed_map_attempts": counter_value(counters, "NUM_KILLED_MAPS"),
            "killed_reduce_attempts": counter_value(counters, "NUM_KILLED_REDUCES")}


def policies_of(docs):
    """{directory: (Spark run ID, ER policy)} from the Spark run manifests."""
    out = {}
    for path, doc in docs:
        if isinstance(doc, dict) and str(doc.get("schemaVersion", "")).startswith("spark-run-manifest"):
            out[os.path.dirname(path)] = (doc.get("runId"), (doc.get("resolved") or {}).get("erPolicyVersion"))
    return out


def policy_for(directory, policies):
    """The ER policy of the nearest run manifest at or above a directory, or None."""
    d = directory
    while True:
        if d in policies:
            return policies[d][1]
        up = os.path.dirname(d)
        if up == d or not up:
            return None
        d = up


def add_counter(label, source, one, key, value):
    """Adds a counter; a second, different value for the same counter is reported, not hidden."""
    if key in one and one[key] != value:
        missing(label, source, "counter %s appears twice (%s, %s); the last is used" % ("/".join(key), one[key], value))
    one[key] = value


def hadoop_jobs(side, docs, t):
    """One (source, run ID, {(job, group, name): value}) per summary, so that two attempts with the
    same run ID are both kept."""
    found = False
    result = []
    for path, doc in docs:
        if not (isinstance(doc, dict) and str(doc.get("schemaVersion", "")).startswith("hadoop-run-summary")):
            continue
        found = True
        one = {}
        for j in doc.get("jobs") or []:
            stats = j.get("stats")
            t["jobs"].append(dict({"side": side, "stage": "hadoop", "run_id": doc.get("runId"), "job": j.get("name"),
                                   "map_tasks": j.get("mapTasks"), "reduce_tasks": j.get("reduceTasks"),
                                   "duration_ms": first(j, "durationMs", "duration_ms", "elapsedMs"),
                                   "shuffle_read_bytes": counter_value(j.get("counters"), SHUFFLE),
                                   "stats": json.dumps(stats, sort_keys=True) if stats else "", "source": path},
                                  **attempt_counts(j.get("counters"))))
            for c in j.get("counters") or []:
                key = (str(j.get("name")), str(c.get("group")), str(c.get("name")))
                add_counter(side, path, one, key, c.get("value"))
                t["counters"].append({"side": side, "run_id": doc.get("runId"), "job": key[0], "group": key[1],
                                      "counter": key[2], "value": c.get("value"), "source": path})
        result.append((path, str(doc.get("runId")), one))
    if not found:
        missing(side, "hadoop run summary", "no hadoop-run-summary file found")
    return result


def spark_rows(side, run_id, policy, st, durations, source, t):
    """Rows of one Spark run from sparkStatistics and the durationMs.* values."""
    st, durations = st or {}, durations or {}
    per = st.get("perLogicalJob") or {}
    t["jobs"].append({"side": side, "stage": "spark", "run_id": run_id, "er_policy": policy, "job": "TOTAL",
                      "duration_ms": durations.get("durationMs.total"), "shuffle_read_bytes": st.get("shuffleReadBytes"),
                      "shuffle_write_bytes": st.get("shuffleWriteBytes"), "stages_failed": st.get("stagesFailed"),
                      "stats": "jobsStarted=%s stagesCompleted=%s" % (st.get("jobsStarted"), st.get("stagesCompleted")) if st else "",
                      "source": source})
    for name in sorted(set(per) | set(k[len("durationMs."):] for k in durations if k.startswith("durationMs.") and k != "durationMs.total")):
        p = per.get(name) or {}
        t["jobs"].append({"side": side, "stage": "spark", "run_id": run_id, "er_policy": policy, "job": name,
                          "duration_ms": durations.get("durationMs." + name), "shuffle_read_bytes": p.get("shuffleReadBytes"),
                          "shuffle_write_bytes": p.get("shuffleWriteBytes"),
                          "stats": "sparkJobs=%s stagesRun=%s" % (p.get("sparkJobs"), p.get("stagesRun")) if p else "", "source": source})


def spark_jobs(side, docs, policies, t):
    found = False
    for path, doc in docs:
        if not (isinstance(doc, dict) and str(doc.get("schemaVersion", "")).startswith("spark-run-summary")):
            continue
        found = True
        stated = policies.get(os.path.dirname(path))
        if stated is not None and stated[0] != doc.get("runId"):
            missing(side, path, "RUN MISMATCH: the summary names %s, the run manifest beside it %s" % (doc.get("runId"), stated[0]))
        spark_rows(side, doc.get("runId"), policy_for(os.path.dirname(path), policies), doc.get("sparkStatistics"), doc, path, t)
    if not found:
        missing(side, "spark run summary", "no spark-run-summary file found")


# Keys that a failed or aborted pipeline record may carry; kept verbatim, never interpreted.
FAILURE_KEYS = ("aborted", "failure", "failed", "failed_step", "step", "reason", "exit_code", "error")


def attention(doc, run):
    """What a reader must not miss in a pipeline record, or "". An absent field says nothing."""
    parts = []
    running = run.get("cluster_may_be_running")
    if running is not None and running is not False:
        parts.append("CLUSTER MAY BE RUNNING%s (cluster %s, name %s, state %s)" % (
            "" if running is True else ": " + str(running), run.get("cluster_id") or "ID unknown",
            run.get("cluster_name") or "unknown", run.get("cluster_state") or "unknown"))
    if doc.get("record_incomplete") is not None and doc["record_incomplete"] is not False:
        parts.append("RECORD INCOMPLETE" + ("" if doc["record_incomplete"] is True else ": " + str(doc["record_incomplete"])))
    return "; ".join(parts)


def pipeline_records(folder, t):
    """Every pipeline run record. Returns [(record file, Hadoop run ID, counters)], {Spark run ID: ER
    policy}, and {stage: set of run IDs}."""
    counters, policies = [], {}
    run_ids, consumed = {"hadoop": set(), "spark": set()}, []
    if not os.path.isdir(folder):
        missing("pipeline runs", folder, "directory not found")
        return counters, policies, run_ids
    names = [f for f in logical_names(os.listdir(folder)) if f.endswith(".json")]
    if not names:
        missing("pipeline runs", folder, "no pipeline run record")
    for fn in names:
        path = os.path.join(folder, fn)
        label = fn[:-len(".json")]
        doc = read_json(label, path)
        if not isinstance(doc, dict) or not str(doc.get("schema_version", "")).startswith("scholarchain.pipeline-run-record/"):
            if doc is not None:
                missing(label, path, "not a pipeline run record")
            t["pipeline"].append({"record": fn, "status": "UNREADABLE RECORD",
                                  "attention": "RECORD UNREADABLE; the cluster state is not known"})
            continue
        run = doc.get("run") if isinstance(doc.get("run"), dict) else {}
        conf = doc.get("configuration") if isinstance(doc.get("configuration"), dict) else {}
        outs = doc.get("outputs") if isinstance(doc.get("outputs"), dict) else {}
        ev = doc.get("evidence") if isinstance(doc.get("evidence"), dict) else None
        stage, rid = doc.get("stage"), run.get("run_id")
        failure = dict((k, doc[k]) for k in FAILURE_KEYS if doc.get(k) is not None)
        failure.update(("run." + k, run[k]) for k in FAILURE_KEYS if run.get(k) is not None)
        policy = (ev or {}).get("er_policy_version")
        t["pipeline"].append({
            "record": fn, "attention": attention(doc, run), "cluster_state": run.get("cluster_state"),
            "cluster_may_be_running": run.get("cluster_may_be_running"), "record_incomplete": doc.get("record_incomplete"),
            "schema_version": doc.get("schema_version"), "stage": stage, "label": run.get("label"), "run_id": rid,
            "run_id_source": run.get("run_id_source"), "run_id_from": run.get("run_id_from"),
            "er_policy": policy, "hadoop_run_id": (ev or {}).get("hadoop_run_id"), "status": first(doc, "status") or first(run, "status"),
            "step_state": run.get("step_state"), "timed_out": run.get("timed_out"),
            "failure": json.dumps(failure, sort_keys=True) if failure else "",
            "release_label": conf.get("release_label"), "applications": conf.get("applications"),
            "core_instance_count": conf.get("core_instance_count"), "cost_bound_usd": conf.get("cost_bound_usd"),
            "cluster_id": run.get("cluster_id"), "step_id": run.get("step_id"),
            "start_utc": doc.get("start_utc"), "end_utc": doc.get("end_utc"), "git_sha": doc.get("git_sha"),
            "inputs_sha256": doc.get("inputs_sha256"), "run_summary_present": outs.get("run_summary_present"),
            "output_present": first(outs, "j07_export_present", "export_manifests_present"),
            "invariant_failure_count": (ev or {}).get("invariant_failure_count"),
            "export_manifests": json.dumps(ev["export_manifests"], sort_keys=True) if (ev or {}).get("export_manifests") else "",
            "evidence": "present" if ev is not None else "MISSING"})
        if rid:
            run_ids.setdefault(str(stage), set()).add(str(rid))
            if run.get("run_id_from") == "none":
                missing(label, path, "run ID %s was given, not confirmed by the run (run_id_from none)" % rid)
        if stage == "spark" and (ev or {}).get("hadoop_run_id"):
            consumed.append((label, path, str(ev["hadoop_run_id"])))
        if ev is None:
            missing(label, path, "no evidence object in the record")
            continue
        if stage == "spark":
            if rid and policy:
                policies[str(rid)] = policy
            for key in ("spark_statistics", "durations_ms", "er_policy_version"):
                if not ev.get(key):
                    missing(label, path, "evidence.%s is empty" % key)
            if ev.get("spark_statistics") or ev.get("durations_ms"):
                spark_rows("emr record", rid, policy, ev.get("spark_statistics"), ev.get("durations_ms"), path, t)
            continue
        one = {}
        for j in ev.get("jobs") or []:
            fc = j.get("framework_counters")
            if fc is None:
                missing(label, path, "no framework counters for %s (shuffle and failed attempts are empty)" % j.get("name"))
            sec = j.get("duration_seconds")
            if sec is None:
                missing(label, path, "no duration for %s" % j.get("name"))
            t["jobs"].append(dict({"side": "emr record", "stage": "hadoop", "run_id": rid, "job": j.get("name"),
                                   "map_tasks": j.get("mapTasks"), "reduce_tasks": j.get("reduceTasks"),
                                   "duration_ms": None if sec is None else sec * 1000,
                                   "shuffle_read_bytes": counter_value(fc, SHUFFLE),
                                   "stats": json.dumps(j["stats"], sort_keys=True) if j.get("stats") else "", "source": path},
                                  **attempt_counts(fc)))
            for c in (j.get("counters") or []) + (fc or []):
                key = (str(j.get("name")), str(c.get("group")), str(c.get("name")))
                add_counter(label, path, one, key, c.get("value"))
                t["counters"].append({"side": "emr record", "run_id": rid, "job": key[0], "group": key[1],
                                      "counter": key[2], "value": c.get("value"), "source": path})
        if not one:
            missing(label, path, "evidence holds no job counters")
        else:
            counters.append((fn, str(rid or ""), one))
        hist = ev.get("job_history")
        if not hist:
            missing(label, path, "no job history (.jhist names)")
        for h in hist or []:
            a, b = h.get("start_ms"), h.get("finish_ms")
            t["history"].append({"record": fn, "run_id": rid, "job_id": h.get("job_id"), "name": h.get("name"), "status": h.get("status"),
                                 "submit_utc": iso(ms_time(h.get("submit_ms"))), "start_utc": iso(ms_time(a)),
                                 "finish_utc": iso(ms_time(b)), "run_ms": b - a if a and b else None,
                                 "maps_finished": h.get("maps"), "reduces_finished": h.get("reduces")})
    for label, path, hid in consumed:
        if hid not in run_ids["hadoop"]:
            missing(label, path, "RUN MISMATCH: the Spark run read Hadoop run %s, which no Hadoop record names" % hid)
    return counters, policies, run_ids


def ms_time(v):
    """A datetime from epoch milliseconds, or None. Zero is not a time (a job that never started)."""
    return parse_time(v / 1000.0) if isinstance(v, (int, float)) and v > 0 else None


def spark_hashes(docs):
    """{directory of the manifests: {(target, table): (rows, logical hash)}}"""
    out = collections.defaultdict(dict)
    for path, doc in docs:
        if isinstance(doc, dict) and str(doc.get("schemaVersion", "")).startswith("load-manifest"):
            for e in doc.get("entries") or []:
                out[os.path.dirname(path)][(str(doc.get("target")), str(e.get("tableName")))] = (e.get("rowCount"), e.get("logicalContentHash"))
    return dict(out)


def data_lines(path):
    with open(path, "rb") as f:
        raw = f.read()
    if path.endswith(".gz"):
        raw = gzip.decompress(raw)
    elif path.endswith(".deflate"):
        raw = zlib.decompress(raw)
    return raw


def j07_tables(root):
    """{j07-export directory: {table directory: (lines, raw hash, hash with run IDs masked)}} below
    root; several attempts stay apart. The hash is over the sorted lines, so part-file layout does not matter. Binary data: the hash
    covers the sorted file hashes and lines is None."""
    tables = {}
    for base, dirs, files in os.walk(root) if root and os.path.isdir(root) else []:
        dirs.sort()
        parts = base.split(os.sep)
        if "j07-export" not in parts:
            continue
        data = sorted(f for f in files if not f.startswith((".", "_")))
        if not data:
            continue
        at = parts.index("j07-export") + 1
        rel = "/".join(parts[at:]) or "."
        one = tables.setdefault(os.sep.join(parts[:at]), {})
        lines, masked, files_h, text = [], [], [], True
        for fn in data:
            raw = data_lines(os.path.join(base, fn))
            files_h.append(hashlib.sha256(raw).hexdigest().encode())
            if b"\x00" in raw:
                text = False
            else:
                lines += raw.splitlines()
                masked += RUN_ID_RE.sub(b"run-MASKED", raw).splitlines()
        if text:
            one[rel] = (len(lines), hashlib.sha256(b"\n".join(sorted(lines))).hexdigest(),
                        hashlib.sha256(b"\n".join(sorted(masked))).hexdigest())
        else:
            one[rel] =(None, hashlib.sha256(b"\n".join(sorted(files_h))).hexdigest(), None)
    return tables


def verdict(a, b):
    if a is None:
        return "missing locally"
    if b is None:
        return "no EMR data"
    return "match" if a == b else "MISMATCH"


def spark_verdict(local, emr, local_policy, emr_policy):
    v = verdict(local, emr)
    if v == "MISMATCH":
        if local_policy and emr_policy and local_policy != emr_policy:
            return "policy difference (%s vs %s)" % (local_policy, emr_policy)
        if not (local_policy and emr_policy):
            return "MISMATCH (ER policy unknown)"
    return v


def emr_tables(a, t):
    rc, rp, recorded = pipeline_records(a.pipeline_runs, t)
    docs = {}
    for side, hroot, sroot in (("local", a.local_hadoop, a.local_spark), ("emr", a.emr_hadoop, a.emr_spark)):
        docs[(side, "h")] = find_docs(hroot, side + " hadoop")
        docs[(side, "s")] = find_docs(sroot, side + " spark")
    lc = hadoop_jobs("local", docs[("local", "h")], t)
    ec = hadoop_jobs("emr", docs[("emr", "h")], t)
    lp, ep = policies_of(docs[("local", "s")]), policies_of(docs[("emr", "s")])
    for where, (rid, policy) in sorted(ep.items()):
        if policy and rp.get(str(rid)) and rp[str(rid)] != policy:
            missing("emr spark", where, "ER policy %s differs from the pipeline record's %s" % (policy, rp[str(rid)]))
    spark_jobs("local", docs[("local", "s")], lp, t)
    spark_jobs("emr", docs[("emr", "s")], ep, t)
    for stage, docs_key, prefix in (("hadoop", "h", "hadoop-run-summary"), ("spark", "s", "spark-run-summary")):
        for path, doc in docs[("emr", docs_key)]:
            if isinstance(doc, dict) and str(doc.get("schemaVersion", "")).startswith(prefix):
                if str(doc.get("runId")) not in recorded[stage]:
                    missing("emr " + stage, path, "RUN MISMATCH: no %s pipeline record names run %s" % (stage, doc.get("runId")))
    for rsrc, rid, rcnt in rc:  # every record and every fetched summary is compared; disagreement is reported
        for esrc, erid, ecnt in ec:
            for key in sorted(set(rcnt) & set(ecnt)) if rid == erid else []:
                if rcnt[key] != ecnt[key]:
                    missing("emr hadoop", rid, "counter %s differs between the record %s and the fetched summary %s" % (
                        "/".join(key), rsrc, esrc))
    local = lc[0][2] if len(lc) == 1 else None
    if len(lc) > 1:
        missing("local hadoop", str(a.local_hadoop), "several local summaries; counters are not compared")
    for source, rid, cnt in ec + rc:
        for key in sorted(set(cnt) | set(local)) if local is not None else []:
            lv, ev = local.get(key), cnt.get(key)
            # Engine counters (shuffle, spill, time) are expected to differ; only ours are compared.
            if key[1].startswith("scholarchain."):
                t["counter_cmp"].append({"emr_run_id": rid, "source": source, "job": key[0], "group": key[1], "counter": key[2],
                                         "local": lv, "emr": ev, "result": verdict(lv, ev)})
    ls, es = spark_hashes(docs[("local", "s")]), spark_hashes(docs[("emr", "s")])
    if len(ls) == 1:
        lwhere, base = next(iter(ls.items()))
        lpol = policy_for(lwhere, lp)
        if lpol is None:
            missing("local spark", lwhere, "no ER policy (Spark _run-manifest.json not found)")
        for where in sorted(es):
            epol = policy_for(where, ep)
            if epol is None:
                missing("emr spark", where, "no ER policy (Spark _run-manifest.json not found)")
            for key in sorted(set(base) | set(es[where])):
                l, e = base.get(key), es[where].get(key)
                t["hashes"].append({"stage": "spark", "emr_source": where, "table": "/".join(key),
                                    "local_er_policy": lpol, "emr_er_policy": epol,
                                    "local_rows": l[0] if l else None, "emr_rows": e[0] if e else None,
                                    "local_hash": l[1] if l else None, "emr_hash": e[1] if e else None,
                                    "result": spark_verdict(l[1] if l else None, e[1] if e else None, lpol, epol),
                                    "masked_result": ""})
    else:
        missing("local spark", str(a.local_spark), "expected one set of load manifests, found %d" % len(ls))
    if not es:
        missing("emr spark", str(a.emr_spark), "no load manifests; Spark logical hashes not compared")
    lj, ej = j07_tables(a.local_hadoop), j07_tables(a.emr_hadoop)
    if not ej:
        missing("emr hadoop", str(a.emr_hadoop), "no j07-export data; Hadoop content not compared")
    if len(lj) > 1:
        missing("local hadoop", str(a.local_hadoop), "several local j07-export directories; Hadoop content not compared")
    lt = next(iter(lj.values())) if len(lj) == 1 else {}
    for where in sorted(ej) if len(lj) <= 1 else []:
        for key in sorted(set(lt) | set(ej[where])):
            l, e = lt.get(key), ej[where].get(key)
            t["hashes"].append({"stage": "hadoop j07", "emr_source": where, "table": key,
                                "local_rows": l[0] if l else None, "emr_rows": e[0] if e else None,
                                "local_hash": l[1] if l else None, "emr_hash": e[1] if e else None,
                                "result": verdict(l[1] if l else None, e[1] if e else None),
                                "masked_result": verdict(l[2], e[2]) if l and e and l[2] and e[2] else ""})


# --- cost -------------------------------------------------------------------------------------


def cost_rows(path):
    """Every table row of the ledger, unchanged, with its section heading; plus the cumulative line."""
    if not os.path.isfile(path):
        missing("cost", path, "not found")
        return []
    rows = []
    section = ""
    with open(path, encoding="utf-8") as f:
        lines = f.read().splitlines()
    for line in lines:
        if line.startswith("#"):
            section = line.lstrip("# ").strip()
        elif line.startswith("CUMULATIVE_AWS_SPEND_USD="):
            rows.append({"section": "cumulative", "cells": line})
        elif line.startswith("|"):
            cells = [c.strip() for c in line.strip("|").split("|")]
            if not all(set(c) <= set("-: ") for c in cells):
                rows.append({"section": section, "cells": " ; ".join(cells)})
    return rows


# --- main -------------------------------------------------------------------------------------


RETRIEVAL_NUMBERS = ("resolutionMatched", "resolutionExpected", "valuesMatched", "valuesExpected", "unitsFound",
                     "unitsBeyondSelf", "unitsExpected", "resolutionMicros", "latencyMicros")
RETRIEVAL_LISTS = ("graphIds", "vectorKeys", "selfHits", "notes")


def number(v):
    """The number, whole floats as int, or None."""
    if isinstance(v, bool) or not isinstance(v, (int, float)):
        return None
    return int(v) if isinstance(v, float) and v.is_integer() else v


def retrieval_row(run, fn, r, head_backend, head_run):
    """One row of the retrieval tool. A row of any status is kept."""
    if head_run and r.get("runId") != head_run:
        missing(run, fn, "RUN MISMATCH: row %s %s says graph run %s, the header says %s" % (
            r.get("questionId"), r.get("mode"), r.get("runId"), head_run))
    v = dict((k, number(r.get(k))) for k in RETRIEVAL_NUMBERS)
    lists = dict((k, r[k] if isinstance(r.get(k), list) else None) for k in RETRIEVAL_LISTS)
    question, mode, status = r.get("questionId"), r.get("mode"), r.get("status")
    absent = [k for k in RETRIEVAL_NUMBERS if v[k] is None] + [k for k in RETRIEVAL_LISTS if lists[k] is None]
    absent += [k for k, x in (("questionId", question), ("mode", mode), ("status", status)) if x is None]
    if absent:
        missing(run, fn, "row %s %s has no usable %s" % (question, mode, ", ".join(absent)))
    backend = r.get("backend") or head_backend
    if head_backend and backend != head_backend:
        missing(run, fn, "row %s %s says backend %s, the header says %s" % (question, mode, backend, head_backend))

    def ms(k):  # the tool writes 0 for a step that a FAILED or UNSUPPORTED row never reached
        return "" if v[k] is None or (v[k] == 0 and status != "OK") else num(v[k] / 1000.0, 3)

    def count(k):
        return None if lists[k] is None else len(lists[k])

    return {"run_id": run, "file": fn, "backend": backend or "UNKNOWN", "graph_run_id": r.get("runId"),
            "question": question, "mode": mode, "status": status or "UNKNOWN",
            "values_matched": v["valuesMatched"], "values_expected": v["valuesExpected"],
            "units_found_raw": v["unitsFound"], "units_beyond_self": v["unitsBeyondSelf"], "units_expected": v["unitsExpected"],
            "resolution_matched": v["resolutionMatched"], "resolution_expected": v["resolutionExpected"],
            "graph_ids": count("graphIds"), "vector_keys": count("vectorKeys"), "self_hits": count("selfHits"),
            "latency_ms": ms("latencyMicros"), "resolution_ms": ms("resolutionMicros"),
            "notes": "; ".join(str(x) for x in lists["notes"] or []), "record": json.dumps(r, sort_keys=True)}


def retrieval_file(run, path, fn, t):
    """One output file of the retrieval tool: RETRIEVAL_MODES (header), RETRIEVAL {json} lines, and
    RETRIEVAL_RESULT. Every disagreement between them is reported; no row is dropped."""
    p = actual(path)
    head, result, rows, other = None, None, [], 0
    try:
        with open_text(p) as f:
            for i, raw in enumerate(f, 1):
                line = raw.strip()
                word, _, rest = line.partition(" ")
                if not line:
                    continue
                if word == "RETRIEVAL_MODES":
                    if head is not None:
                        missing(run, fn, "more than one RETRIEVAL_MODES line (line %d)" % i)
                    head = dict(x.split("=", 1) for x in rest.split() if "=" in x)
                elif word == "RETRIEVAL_RESULT":
                    if result is not None:
                        missing(run, fn, "more than one RETRIEVAL_RESULT line (line %d)" % i)
                    result = rest
                elif word == "RETRIEVAL":
                    try:
                        doc = json.loads(rest)
                    except ValueError:
                        doc = None
                    if isinstance(doc, dict):
                        rows.append(retrieval_row(run, fn, doc, (head or {}).get("backend"), (head or {}).get("run")))
                    else:
                        missing(run, fn, "unreadable RETRIEVAL row (line %d)" % i)
                        rows.append({"run_id": run, "file": fn, "backend": (head or {}).get("backend") or "UNKNOWN",
                                     "status": "UNREADABLE ROW", "record": line})
                else:
                    other += 1
    except READ_ERRORS as e:  # the rows read so far are kept
        missing(run, p, "read stopped after %d row(s): %s" % (len(rows), type(e).__name__))
    if other:
        missing(run, fn, "%d line(s) without a RETRIEVAL prefix were not used" % other)
    t["retrieval"] += rows
    seen = collections.Counter((str(r["question"]), str(r["mode"])) for r in rows if r["status"] != "UNREADABLE ROW")
    for key, n in sorted(seen.items()):
        if n > 1:
            missing(run, fn, "%d rows for %s %s" % (n, key[0], key[1]))
    counts = collections.Counter(str(r["status"]) for r in rows)
    stated = dict(re.findall(r"(\S+)=(\d+)", result or ""))
    if result is None:
        outcome = "NO RETRIEVAL_RESULT LINE"
        missing(run, fn, "no RETRIEVAL_RESULT line: the output is incomplete")
    elif re.match(r"(usage )?error\b", result):
        outcome = "TOOL ERROR"
        missing(run, fn, "the tool reported: " + result)
    elif stated != dict((k, str(n)) for k, n in counts.items()):
        outcome = "INCONSISTENT"
        missing(run, fn, "RETRIEVAL_RESULT (%s) differs from the rows (%s)" % (
            result, " ".join("%s=%d" % q for q in sorted(counts.items()))))
    elif set(counts) == set(["OK"]):
        outcome = "all rows OK"
    else:
        outcome = "some rows FAILED or UNSUPPORTED"
    if head is None and outcome != "TOOL ERROR":
        missing(run, fn, "no RETRIEVAL_MODES line")
    if head is not None and head.get("retrievals") != str(len(rows)):
        missing(run, fn, "the header states %s retrieval(s), %d row(s) found" % (head.get("retrievals"), len(rows)))
    h = head or {}
    t["retrieval_files"].append({
        "run_id": run, "file": fn, "backend": h.get("backend") or "UNKNOWN", "graph_run_id": h.get("run"),
        "question_set": h.get("question_set"), "retrievals_stated": h.get("retrievals"), "rows_found": len(rows),
        "llm_calls": h.get("llm_calls"), "embedding_calls": h.get("embedding_calls"), "outcome": outcome, "result_line": result})


def retrieval_rows(run, d, t):
    """Experiment E: every .txt output of the retrieval tool below the run directory. Returns the
    number of output files."""
    n = 0
    for base, dirs, files in os.walk(d):
        dirs.sort()
        for fn in logical_names(files):
            if fn.endswith(".txt"):
                n += 1
                path = os.path.join(base, fn)
                retrieval_file(run, path, os.path.relpath(path, d).replace(os.sep, "/"), t)
    if n == 0:
        missing(run, d, "no tool output (.txt)")
    return n


def retrieval_summary(rows):
    """Per run, file, backend, and mode. Counts cover every row; sums and latency only OK rows."""
    groups = collections.defaultdict(list)
    for r in rows:
        groups[(r["run_id"], r["file"], r["backend"], str(r.get("mode") or ""))].append(r)
    out = []
    for key in sorted(groups):
        rs = groups[key]
        ok = [r for r in rs if r["status"] == "OK"]
        lat = [float(r["latency_ms"]) for r in ok if r["latency_ms"] != ""]
        row = dict(zip(("run_id", "file", "backend", "mode"), key))
        row.update({"rows": len(rs), "ok": len(ok), "failed": sum(1 for r in rs if r["status"] == "FAILED"),
                    "unsupported": sum(1 for r in rs if r["status"] == "UNSUPPORTED"),
                    "other": sum(1 for r in rs if r["status"] not in ("OK", "FAILED", "UNSUPPORTED")),
                    "latency_p50_ms": num(percentile(lat, 50), 3), "latency_max_ms": num(max(lat) if lat else None, 3)})
        for k in ("values_matched", "values_expected", "units_found_raw", "units_beyond_self", "units_expected"):
            vals = [r[k] for r in ok if r[k] is not None]
            row[k] = sum(vals) if vals else None
        out.append(row)
    return out


def main(argv):
    ap = argparse.ArgumentParser(prog="derive.py")
    ap.add_argument("--raw-root", default="experiments")
    ap.add_argument("--out", default="experiments/results")
    ap.add_argument("--cost-ledger", default="docs/agent-runs/phase-15/cost-ledger.md")
    ap.add_argument("--self-test", action="store_true")
    ap.add_argument("--pipeline-runs", default="releases/pipeline-runs")
    ap.add_argument("--local-hadoop", default=LOCAL_HADOOP)
    ap.add_argument("--local-spark", default=LOCAL_SPARK)
    ap.add_argument("--emr-hadoop")
    ap.add_argument("--emr-spark")
    a = ap.parse_args(argv)
    if a.self_test:
        return self_test()
    os.makedirs(a.out, exist_ok=True)
    t = collections.defaultdict(list)
    t["out"] = a.out
    ids = sorted(os.listdir(a.raw_root)) if os.path.isdir(a.raw_root) else []
    found = 0
    for exp in ids:
        raw = os.path.join(a.raw_root, exp, "raw")
        if not os.path.isdir(raw):
            continue
        for run in sorted(os.listdir(raw)):
            d = os.path.join(raw, run)
            if not os.path.isdir(d):
                continue
            found += 1
            is_e = exp == "e-retrieval-modes"
            # Experiment E is run by a tool, not by scripts/run-experiment.sh: no record is expected.
            tool_run = is_e and actual(os.path.join(d, "run-record.json")) is None
            rec = {} if tool_run else read_json(run, os.path.join(d, "run-record.json")) or {}
            status = rec.get("status") or "NO RUN RECORD"
            kind =rec.get("kind") or ("http-load" if actual(os.path.join(d, "requests.jsonl")) else "")
            extra, notes = {}, []
            for key, want in (("run_id", run), ("experiment_id", exp)):
                if rec.get(key) is not None and rec[key] != want:
                    missing(run, os.path.join(d, "run-record.json"), "RUN MISMATCH: the record's %s is %s, the directory says %s" % (
                        key, rec[key], want))
            reasons = status_reasons(rec, kind) if rec else []
            if kind == "http-load":
                extra, notes = http_load_run(run, exp, d, t)
            elif is_e:
                kind = kind or "retrieval-modes"
                outputs = retrieval_rows(run, d, t)
                if tool_run:
                    status = "tool output, no runner record" if outputs else "NO TOOL OUTPUT, no runner record"
                notes = ["%s: %s" % (f["file"], f["outcome"]) for f in t["retrieval_files"]
                         if f["run_id"] == run and f["outcome"] != "all rows OK"]
            reasons += notes
            if status == "completed" and reasons:
                missing(run, os.path.join(d, "run-record.json"), "status completed, but the raw data say: " + "; ".join(reasons))
            elif not rec and not tool_run:
                reasons.append("no readable run-record.json")
            elif rec and status != "completed" and not reasons:
                reasons.append("the raw data state no reason")
            t["runs"].append(dict({"experiment_id": exp, "run_id": run, "kind": kind,
                                   "status": status, "status_reasons": "; ".join(reasons),
                                   "aborted": json.dumps(rec["aborted"], sort_keys=True) if rec.get("aborted") else "",
                                   "git_sha": rec.get("git_sha"), "manifest_sha256": (rec.get("manifest") or {}).get("sha256"),
                                   "dataset_snapshot": rec.get("dataset_snapshot"), "region": rec.get("region"),
                                   "start_utc": rec.get("start_utc"), "end_utc": rec.get("end_utc")}, **extra))
    if not found:
        missing("all", a.raw_root, "no run directory found")
    for exp in ("d-query-load", "f-failure-recovery", "e-retrieval-modes"):
        if not any(r["experiment_id"] == exp for r in t["runs"]):
            missing(exp, os.path.join(a.raw_root, exp, "raw"), "no run recorded")
    emr_tables(a, t)
    cost = cost_rows(a.cost_ledger)
    ret_sum = retrieval_summary(t["retrieval"])

    run_f = ["experiment_id", "run_id", "kind", "status", "status_reasons", "aborted", "start_utc", "end_utc", "git_sha", "manifest_sha256",
             "dataset_snapshot", "region", "requests_recorded", "failed_polls"]
    phase_f = ["experiment_id", "run_id", "phase", "concurrency", "route", "start_utc", "end_utc", "duration_s", "requests",
               "ok_2xx", "failed", "error_rate", "throughput_rps", "throughput_2xx_rps", "p50_ms", "p95_ms", "p99_ms", "max_ms",
               "p50_2xx_ms", "p95_2xx_ms", "p99_2xx_ms", "aborted", "cap_reached", "scheduled_end_utc", "answered_no_latency"]
    err_f = ["experiment_id", "run_id", "phase", "route", "status", "error", "requests", "share_of_phase"]
    query_f = ["experiment_id", "run_id", "question", "start_utc", "post_status", "post_latency_ms", "polls", "answered",
               "answer_seconds", "replay_status", "replay_latency_ms", "replay_note"]
    scale_f = ["experiment_id", "run_id", "service", "event", "direction_basis", "activity_start_utc", "activity_end_utc", "status",
               "desired_before", "desired_after", "phase", "in_window", "reference_utc", "detection_s", "effect_s", "description", "cause",
               "effect_note"]
    change_f = ["experiment_id", "run_id", "poll_utc", "service", "desired_before", "desired", "running_before", "running",
                "pending_before", "pending"]
    rec_f = ["experiment_id", "run_id", "service", "requests", "failed", "first_failure_utc", "last_failure_utc",
             "first_ok_after_last_failure_utc", "failure_window_s"]
    job_f = ["side", "stage", "run_id", "er_policy", "job", "map_tasks", "reduce_tasks", "duration_ms", "shuffle_read_bytes",
             "shuffle_write_bytes", "stages_failed", "failed_map_attempts", "failed_reduce_attempts", "killed_map_attempts",
             "killed_reduce_attempts", "stats", "source"]
    ret_f = ["run_id", "file", "backend", "question", "mode", "status", "values_matched", "values_expected", "units_found_raw",
             "units_beyond_self", "units_expected", "resolution_matched", "resolution_expected", "graph_ids", "vector_keys",
             "self_hits", "latency_ms", "resolution_ms", "notes", "graph_run_id", "record"]
    retfile_f = ["run_id", "file", "backend", "outcome", "result_line", "retrievals_stated", "rows_found", "llm_calls",
                 "embedding_calls", "graph_run_id", "question_set"]
    retsum_f = ["run_id", "file", "backend", "mode", "rows", "ok", "failed", "unsupported", "other", "values_matched",
                "values_expected", "units_found_raw", "units_beyond_self", "units_expected", "latency_p50_ms", "latency_max_ms"]
    pipe_f = ["record", "attention", "cluster_may_be_running", "cluster_state", "record_incomplete",
              "stage", "label", "run_id", "run_id_source", "run_id_from", "status", "step_state", "timed_out", "failure", "er_policy", "hadoop_run_id",
              "release_label", "applications", "core_instance_count", "cost_bound_usd", "start_utc", "end_utc", "evidence",
              "run_summary_present", "output_present", "invariant_failure_count", "cluster_id", "step_id", "git_sha",
              "inputs_sha256", "schema_version", "export_manifests"]
    hist_f = ["record", "run_id", "job_id", "name", "status", "submit_utc", "start_utc", "finish_utc", "run_ms",
              "maps_finished", "reduces_finished"]
    hash_f = ["stage", "emr_source", "table", "local_er_policy", "emr_er_policy", "local_rows", "emr_rows", "result",
              "masked_result", "local_hash", "emr_hash"]
    cmp_f = ["emr_run_id", "source", "job", "group", "counter", "local", "emr", "result"]
    miss_f = ["run", "file", "reason"]
    for name, fields, rows in (
            ("runs.csv", run_f, t["runs"]),
            ("http-load-phases.csv", phase_f, t["phases"]),
            ("http-load-status.csv", err_f, t["errors"]),
            ("queries.csv", query_f, t["queries"]),
            ("task-counts.csv", ["experiment_id", "run_id", "poll_utc", "service", "desired", "running", "pending"], t["tasks"]),
            ("task-count-changes.csv", change_f, t["changes"]),
            ("task-count-check.csv", ["experiment_id", "run_id", "service", "minute_utc", "sample_count", "poll_running_min",
                                      "poll_running_max", "agrees"], t["check"]),
            ("cloudwatch.csv", ["experiment_id", "run_id", "namespace", "metric", "stat", "dimensions", "period_start_utc", "value"], t["metrics"]),
            ("scaling-events.csv", scale_f, t["scaling"]),
            ("actions.csv", ["experiment_id", "run_id", "ts_utc", "action", "event", "service", "detail"], t["actions"]),
            ("recovery.csv", rec_f, t["recovery"]),
            ("retrieval-modes.csv", ret_f, t["retrieval"]),
            ("retrieval-outputs.csv", retfile_f, t["retrieval_files"]),
            ("retrieval-summary.csv", retsum_f, ret_sum),
            ("pipeline-runs.csv", pipe_f, t["pipeline"]),
            ("emr-job-history.csv", hist_f, t["history"]),
            ("emr-jobs.csv", job_f, t["jobs"]),
            ("emr-counters.csv", ["side", "run_id", "job", "group", "counter", "value", "source"], t["counters"]),
            ("emr-counter-comparison.csv", cmp_f, t["counter_cmp"]),
            ("emr-hash-comparison.csv", hash_f, t["hashes"]),
            ("cost.csv", ["section", "cells"], cost),
            ("missing.csv", miss_f, MISSING)):
        write_csv(a.out, name, fields, rows)

    agree = collections.Counter((r["run_id"], r["service"], str(r["agrees"])) for r in t["check"])
    agree_rows = [{"run_id": k[0], "service": k[1], "agrees": k[2], "minutes": n} for k, n in sorted(agree.items())]
    bad_hash = [r for r in t["hashes"] if r["result"] != "match"]
    hash_sum = collections.Counter((r["stage"], r["emr_source"], r.get("local_er_policy") or "", r.get("emr_er_policy") or "",
                                    r["result"], r["masked_result"]) for r in t["hashes"])
    sum_f = ["stage", "emr_source", "local_er_policy", "emr_er_policy", "result", "masked_result", "tables"]
    hash_rows = [dict(zip(sum_f, k + (n,))) for k, n in sorted(hash_sum.items())]
    cmp_bad = [r for r in t["counter_cmp"] if r["result"] != "match"]
    md = ["# Derived tables", "", "Generated by `experiments/scripts/derive.py` from raw data; do not edit.", ""]
    alerts = ["ATTENTION %s: %s" % (r["record"], r["attention"]) for r in t["pipeline"] if r.get("attention")]
    if alerts:
        md += ["## ATTENTION: pipeline records", ""] + ["- **%s**" % x.replace("\n", " ") for x in alerts] + [""]
        print("\n".join(alerts))
    md += md_table("Runs (all, including failed and partial)", run_f, t["runs"])
    md += md_table("Phases (all routes)", phase_f[:4] + phase_f[7:17] + phase_f[21:], [r for r in t["phases"] if r["route"] == "ALL"])
    md += md_table("Phases by route", phase_f[:5] + phase_f[8:17], [r for r in t["phases"] if r["route"] != "ALL"])
    md += ["The ALL row of the `llm-latency` phase mixes query POSTs with job polls, and counts a JOB_NOT_COMPLETE 409 poll "
           "answer as failed; use the per-route rows and `queries.csv`. `git_sha` in the runs table and `runs.csv` is the commit "
           "of the experiment runner, not the commit of the deployed image.", ""]
    md += md_table("Requests by status", err_f, t["errors"])
    md += md_table("Full queries", query_f, t["queries"])
    md += md_table("Scaling activities", scale_f[:15] + scale_f[17:], t["scaling"])
    md += md_table("Task count changes in the poll", change_f, t["changes"])
    md += md_table("CPU SampleCount against the poll (minutes)", ["run_id", "service", "agrees", "minutes"], agree_rows)
    total = len(t["check"])
    same = sum(1 for r in t["check"] if r["agrees"])
    md += ["Running-task counts come only from ecs-services.jsonl. SampleCount is shown separately and is not used as a "
           "task count: " + ("it matched the poll in %d of %d service-minutes (%s)." % (
               same, total, "matched" if same == total else "did NOT match everywhere") if total else "no overlap to compare."), ""]
    md += md_table("Failure and recovery (Experiment F)", rec_f, t["recovery"])
    md += md_table("Retrieval modes: tool outputs (Experiment E)", retfile_f, t["retrieval_files"])
    md += md_table("Retrieval modes: summary per backend and mode", retsum_f, ret_sum)
    md += ["Sums and latency cover OK rows only; failed and unsupported rows are counted and listed below. `units_found_raw` "
           "includes the query vector's hit on its own document and is not evidence of retrieval quality; "
           "`units_beyond_self` excludes it. s3-vectors-only matches no graph value by construction. The modes ran once each, "
           "in a fixed order, so latency includes cache effects.", ""]
    md += md_table("Retrieval modes: every row", ret_f[:19], t["retrieval"])
    md += md_table("Pipeline runs (all records, including failed and aborted)", pipe_f[:26], t["pipeline"])
    md += ["`cluster_may_be_running` and `cluster_state` are as of the time the record was written; an empty cell means that the "
           "record does not state the value.", ""]
    md += ["A Hadoop duration from a pipeline record (side `emr record`) is the gap between S3 _SUCCESS times and includes "
           "job submission; empty cells have no value in the raw data.", ""]
    md += md_table("EMR job history (.jhist file names)", hist_f, t["history"])
    md += md_table("EMR and local jobs", job_f[:15], t["jobs"])
    md += md_table("EMR counters that differ from the local run", cmp_f, cmp_bad)
    md += ["Compared project counters (each record and each fetched summary is a source of its own): %d; not matching: %d." % (len(t["counter_cmp"]), len(cmp_bad)), ""]
    md += md_table("Logical hash comparison (summary)", sum_f, hash_rows)
    md += ["`policy difference` means that the two Spark runs used different entity-resolution policies, so their hashes are not "
           "expected to match; it is neither a match nor a mismatch, and it does not show that the policy caused every difference.", ""]
    md += md_table("Logical hashes that do not match", hash_f, bad_hash)
    md += md_table("Cost ledger rows", ["section", "cells"], cost)
    md += md_table("Missing or unusable raw data", miss_f, MISSING)
    with open(os.path.join(a.out, "tables.md"), "w", encoding="utf-8") as f:
        f.write("\n".join(md) + "\n")
    print("derived %d run(s) into %s; %d missing entr%s" % (found, a.out, len(MISSING), "y" if len(MISSING) == 1 else "ies"))
    return 0


# --- self-test --------------------------------------------------------------------------------


def self_test():
    """Synthetic data in a temporary directory; no network. Raises AssertionError on failure."""

    def check(cond, what):
        if not cond:
            raise AssertionError(what)

    def put(path, text):
        os.makedirs(os.path.dirname(path), exist_ok=True)
        if path.endswith(".gz"):
            with gzip.open(path, "wt", encoding="utf-8") as f:
                f.write(text)
        else:
            with open(path, "w", encoding="utf-8") as f:
                f.write(text)

    def put_json(path, doc):
        put(path, json.dumps(doc))

    def rows_of(out, name):
        with open(os.path.join(out, name), encoding="utf-8", newline="") as f:
            return list(csv.DictReader(f))

    def ts(second):
        return iso(dt.datetime(2026, 1, 1, tzinfo=UTC) + dt.timedelta(seconds=second))

    check(percentile([], 50) is None and percentile([3, 1, 2], 99) == 3, "percentile")
    check(percentile(list(range(1, 101)), 95) == 95, "p95")
    check(iso(parse_time("2026-01-01T00:00:01.5Z")) == "2026-01-01T00:00:01.500Z", "time")
    check(ms_time(0) is None and iso(ms_time(1500)) == "1970-01-01T00:00:01.500Z", "epoch ms")
    check(spark_verdict("a", "b", "er-v3", "er-v4") == "policy difference (er-v3 vs er-v4)", "policy difference")
    check(spark_verdict("a", "b", "er-v4", "er-v4") == "MISMATCH", "same policy")
    check(spark_verdict("a", "b", "er-v3", None) == "MISMATCH (ER policy unknown)", "unknown policy")
    check(spark_verdict("a", "a", "er-v3", "er-v4") == "match", "match under two policies")
    check(spark_verdict("a", None, "er-v3", "er-v4") == "no EMR data", "missing stays missing")

    t0 = dt.datetime(2026, 1, 1, tzinfo=UTC)
    pts = [(t0 + dt.timedelta(seconds=q), q) for q in (0, 15, 60, 75)]
    check([[v for _, v in s] for s in segments(pts, 22.5)] == [[0, 15], [60, 75]], "a gap breaks the line")
    check(segments([], 1.0) == [], "no points, no segments")
    check(status_reasons({"status": "completed", "http_load": {
        "requests": {"sent": 1, "ok": 1, "phases_done": 1, "phases_planned": 1}, "loadgen": {"exit_code": 0},
        "poller": {"polls": 1, "failed_polls": 0}}}, "http-load") == [], "a clean run has no reason")

    rh, rs_local, rs_emr ="run-" + "a" * 32, "run-" + "b" * 32, "run-" + "c" * 32

    def hadoop_summary(root, run_id, value):
        put_json(os.path.join(root, "_run-summary.json"), {
            "schemaVersion": "hadoop-run-summary-v2", "runId": run_id,
            "jobs": [{"name": "j01-x", "mapTasks": 2, "reduceTasks": 4,
                      "counters": [{"group": "scholarchain.pipeline", "name": "IN", "value": value}]}]})

    def spark_run(root, manifests, run_id, policy, value):
        put_json(os.path.join(root, "_run-manifest.json"), {"schemaVersion": "spark-run-manifest-v1", "runId": run_id,
                                                            "resolved": {"erPolicyVersion": policy}})
        put_json(os.path.join(root, "_run-summary.json"), {"schemaVersion": "spark-run-summary-v1", "runId": run_id,
                                                           "durationMs.total": 5, "sparkStatistics": {"shuffleReadBytes": 7}})
        put_json(os.path.join(root, manifests, "neptune.json"), {
            "schemaVersion": "load-manifest-v3.1", "target": "NEPTUNE",
            "entries": [{"tableName": "same", "rowCount": 1, "logicalContentHash": "h"},
                        {"tableName": "differs", "rowCount": value, "logicalContentHash": "h%d" % value}]})

    def record(stage, run_id, evidence, **over):
        doc = {"schema_version": "scholarchain.pipeline-run-record/3", "stage": stage,
               "run": {"label": "l", "run_id": run_id, "step_state": "COMPLETED", "timed_out": False},
               "configuration": {}, "outputs": {}, "evidence": evidence}
        doc.update(over)
        return doc

    with tempfile.TemporaryDirectory(prefix="scholarchain-derive-") as tmp:
        raw = os.path.join(tmp, "raw")
        requests = [{"ts_start": ts(i), "ts_end": ts(i + 1), "phase": "c1", "concurrency": 1, "route": "graph-node", "target": "x",
                     "status": 200 if i < 9 else 503, "latency_ms": float(i + 1), "bytes": 1,
                     "error": None if i < 9 else "HTTP_503"} for i in range(10)]
        polls = [{"ts": ts(0), "ok": True, "error": None, "services": [{"service": "sc-dev-graph", "desired": 1, "running": 1, "pending": 0}]},
                 {"ts": ts(30), "ok": True, "error": None, "services": [{"service": "sc-dev-graph", "desired": 2, "running": 2, "pending": 0}]},
                 {"ts": ts(45), "ok": False, "error": "timeout", "services": []}]
        for run, gz in (("plain", ""), ("zipped", ".gz")):
            d = os.path.join(raw, "d-query-load", "raw", run)
            put_json(os.path.join(d, "run-record.json" + gz), {
                "kind": "http-load", "status": "partial", "run_id": run if gz else "another-run", "http_load": {
                    "requests": {"sent": 10, "ok": 9, "by_status": {"200": 9, "503": 1}, "phases_done": 1, "phases_planned": 2},
                    "loadgen": {"exit_code": 0}, "poller": {"polls": 3, "failed_polls": 1}, "actions_unconfirmed": 0}})
            put(os.path.join(d, "requests.jsonl" + gz), "".join(json.dumps(r) + "\n" for r in requests))
            put_json(os.path.join(d, "phases.json" + gz), {"phases": [
                {"name": "c1", "concurrency": 1, "start_utc": ts(0), "end_utc": ts(60), "scheduled_end_utc": ts(55), "aborted": False},
                {"name": "cooldown", "concurrency": 0, "start_utc": ts(60), "end_utc": ts(120), "aborted": True}]})
            put(os.path.join(d, "ecs-services.jsonl" + gz), "".join(json.dumps(p) + "\n" for p in polls))
            put_json(os.path.join(d, "ecs-service-events.json" + gz), {"services": []})
            put_json(os.path.join(d, "scaling-activities.json" + gz), {"services": [{"service": "sc-dev-graph", "ok": True, "response": {
                "ScalingActivities": [{"ActivityId": "a1", "ResourceId": "service/sc-dev/sc-dev-graph", "StartTime": ts(20),
                                       "StatusCode": "Successful", "Description": "Setting desired count to 2.", "Cause": "AlarmHigh"},
                                      {"ActivityId": "a0", "ResourceId": "service/sc-dev/sc-dev-graph", "StartTime": ts(-100)},
                                      {"ActivityId": "a2", "ResourceId": "service/sc-dev/sc-dev-graph", "StartTime": ts(500),
                                       "Description": "Setting desired count to 1.", "Cause": "AlarmLow"}]}}]})
            put_json(os.path.join(d, "metrics", "01-CPUUtilization-Average.json" + gz), {
                "metric": {"namespace": "AWS/ECS", "metric_name": "CPUUtilization", "stat": "Average",
                           "dimensions": {"ServiceName": "sc-dev-graph"}},
                "ok": True, "response": {"MetricDataResults": [{"Id": "m1", "Timestamps": [ts(0)], "Values": [80.0]}]}})
        d = os.path.join(raw, "d-query-load", "raw", "stopped")
        put_json(os.path.join(d, "run-record.json"), {"kind": "http-load", "status": "failed", "aborted": {"step": "run", "exit_code": "130"}})
        with open(os.path.join(d, "requests.jsonl.gz"), "wb") as f:
            f.write(gzip.compress(b'{"phase":"c1"}\n')[:-9])  # truncated
        os.makedirs(os.path.join(raw, "d-query-load", "raw", "no-record"))
        d = os.path.join(raw, "d-query-load", "raw", "null-latency")
        put_json(os.path.join(d, "phases.json"), {"phases": [{"name": "c1", "concurrency": 1, "start_utc": ts(0), "end_utc": ts(60)}]})
        unmeasured = [{"ts_start": ts(i), "ts_end": ts(i + 1), "phase": "c1", "route": route, "target": "x", "status": 200,
                       "latency_ms": ms, "error": None}
                      for i, route, ms in ((1, "graph-node", 100.0), (21, "graph-node", None), (31, "query", None))]
        put(os.path.join(d, "requests.jsonl"), "".join(json.dumps(r) + "\n" for r in unmeasured))

        lh, ls = os.path.join(tmp, "lh"), os.path.join(tmp, "ls")
        eh, es = os.path.join(tmp, "eh"), os.path.join(tmp, "es")
        hadoop_summary(lh, "run-" + "d" * 32, 10)
        os.makedirs(eh)
        spark_run(ls, os.path.join("export", "manifests"), rs_local, "er-v3", 1)
        spark_run(es, "export-manifests", rs_emr, "er-v4", 2)
        # A summary that the manifest beside it and every pipeline record disagree with (P15-3-8).
        other = os.path.join(es, "other")
        put_json(os.path.join(other, "_run-summary.json"), {"schemaVersion": "spark-run-summary-v1", "runId": "run-" + "1" * 32})
        put_json(os.path.join(other, "_run-manifest.json"), {"schemaVersion": "spark-run-manifest-v1", "runId": "run-" + "2" * 32,
                                                             "resolved": {"erPolicyVersion": "er-v4"}})
        pr = os.path.join(tmp, "pipeline-runs")
        put_json(os.path.join(pr, "dev-a-hadoop.json"), record("hadoop", rh, {"jobs": [
            {"name": "j01-x", "mapTasks": 2, "reduceTasks": 4, "duration_seconds": 12, "stats": None,
             "counters": [{"group": "scholarchain.pipeline", "name": "IN", "value": 10}],
             "framework_counters": [{"group": "g", "name": SHUFFLE, "value": 99}, {"group": "g", "name": "NUM_FAILED_MAPS", "value": 1}]},
            {"name": "j02-y", "mapTasks": 1, "reduceTasks": 1, "duration_seconds": None, "stats": None,
             "counters": [], "framework_counters": None}],
            "job_history": [{"job_id": "job_1_1", "name": "j01", "status": "SUCCEEDED", "submit_ms": 1000, "start_ms": 2000,
                             "finish_ms": 5000, "maps": 2, "reduces": 4}]}))
        second = record("hadoop", rh, {"jobs": [
            {"name": "j01-x", "mapTasks": 2, "reduceTasks": 4, "duration_seconds": 1, "stats": None, "framework_counters": [],
             "counters": [{"group": "scholarchain.pipeline", "name": "IN", "value": 11}]}]})
        second["run"].update({"run_id_source": "given", "run_id_from": "none"})
        put_json(os.path.join(pr, "dev-a-hadoop-2.json"), second)
        put_json(os.path.join(pr, "dev-b-spark.json"), record("spark", "run-" + "e" * 32, {"hadoop_run_id": "run-" + "f" * 32}))
        for attempt, text in (("one", "x\n"), ("two", "y\n")):
            put(os.path.join(eh, attempt, "j07-export", "works", "part-0"), text)
        put(os.path.join(lh, "j07-export", "works", "part-0"), "x\n")
        put_json(os.path.join(pr, "dev-a-spark.json"), record("spark", rs_emr, {
            "er_policy_version": "er-v4", "hadoop_run_id": rh, "spark_statistics": {"shuffleReadBytes": 7},
            "durations_ms": {"durationMs.total": 5}, "invariant_failure_count": 0}))
        put_json(os.path.join(pr, "dev-a-failed.json"), record("hadoop", "", None, status="failed",
                                                                    failure={"step": "10 create-cluster", "reason": "x", "exit_code": 1}))
        put(os.path.join(pr, "dev-broken.json"), "{")

        def cluster_record(state, running, **over):
            doc = record("hadoop", "", None, **over)
            doc["run"].update({"cluster_id": "j-1" if state else None, "cluster_name": "c-name", "cluster_state": state,
                               "cluster_may_be_running": running})
            return doc

        put_json(os.path.join(pr, "dev-c-clean.json"), cluster_record("TERMINATED", False))
        put_json(os.path.join(pr, "dev-c-left.json"), cluster_record("RUNNING", True, status="failed"))
        put_json(os.path.join(pr, "dev-c-minimal.json"), cluster_record(None, "unknown", status="failed", record_incomplete=True))

        def retrieval(question, mode, status, micros, found, beyond, graph_run=rs_local):
            return "RETRIEVAL " + json.dumps({
                "backend": "image-standin", "runId": graph_run, "questionId": question, "mode": mode, "status": status,
                "graphIds": [], "vectorKeys": ["k"] * found, "resolutionMatched": 1, "resolutionExpected": 1,
                "valuesMatched": 0, "valuesExpected": 2, "unitsFound": found, "unitsBeyondSelf": beyond, "unitsExpected": 2,
                "selfHits": ["k"] * (found - beyond), "notes": [] if status == "OK" else ["why"],
                "resolutionMicros": 10, "latencyMicros": micros}) + "\n"

        e = os.path.join(raw, "e-retrieval-modes", "raw")
        head = "RETRIEVAL_MODES backend=image-standin run=%s question_set=h retrievals=%d llm_calls=0 embedding_calls=0\n"
        put(os.path.join(e, "e-tool", "image-standin.txt"),
            head % (rs_local, 3) + retrieval("q03", "fused", "OK", 1500, 2, 1) + retrieval("q04", "fused", "FAILED", 2000, 0, 0)
            + retrieval("q16", "fused", "UNSUPPORTED", 0, 0, 0) + "RETRIEVAL_RESULT FAILED=1 OK=1 UNSUPPORTED=1\n")
        put(os.path.join(e, "e-cut", "out.txt.gz"),
            head % (rs_local, 3) + retrieval("q03", "fused", "OK", 1500, 2, 1, rs_emr) + "RETRIEVAL {cut\n" + "noise\n")
        put(os.path.join(e, "e-error", "out.txt"), "RETRIEVAL_RESULT error: x\n")
        os.makedirs(os.path.join(e, "e-empty"))
        ledger = os.path.join(tmp, "ledger.md")
        put(ledger, "# L\n\nCUMULATIVE_AWS_SPEND_USD=1.25\n\n## T\n| a | b |\n|---|---|\n| x | 1 |\n")

        def scaled(name, polled, activities, cpu_minutes=()):
            """scaling_rows over polls (start, end or None, desired, running) and activities (start, count, alarm)."""
            sd = os.path.join(tmp, "scaling", name)
            lines = []
            for a, b, desired, running in polled:
                doc = {"ts": ts(a), "ok": True, "error": None,
                       "services": [{"service": "sc-dev-graph", "desired": desired, "running": running, "pending": 0}]}
                if b is not None:
                    doc["ts_end"] = ts(b)
                lines.append(json.dumps(doc) + "\n")
            put(os.path.join(sd, "ecs-services.jsonl"), "".join(lines))
            put_json(os.path.join(sd, "scaling-activities.json"), {"ScalingActivities": [
                {"ActivityId": "s%d" % i, "ResourceId": "service/sc-dev/sc-dev-graph", "StartTime": ts(a), "StatusCode": "Successful",
                 "Description": "Setting desired count to %d." % n, "Cause": alarm} for i, (a, n, alarm) in enumerate(activities)]})
            rows, _ = load_polls(name, sd)
            cpu = {"graph": [(t0 + dt.timedelta(seconds=q), v) for q, v in cpu_minutes]}
            return scaling_rows(name, "x", sd, [], rows, cpu, t0, t0 + dt.timedelta(seconds=3600))

        def brief(r):
            return (r["event"], r["direction_basis"], r["desired_before"], r["effect_s"], r["effect_note"])

        own = scaled("own-in", [(109, 110, 3, 3), (124, 125, 2, 2), (139, 140, 2, 2)], [(124.142, 2, "AlarmLow")])
        check(brief(own[0]) == ("scale-in", "poll", 3, "0.9", ""), "scale-in: a poll in the activity's own second is not before it")
        own = scaled("own-out", [(109, 110, 1, 1), (124, 125, 2, 1), (139, 141, 2, 2)], [(124.142, 2, "AlarmHigh")])
        check(brief(own[0]) == ("scale-out", "poll", 1, "16.9", ""), "scale-out: a poll in the activity's own second is not before it")
        span = scaled("span", [(108, 109, 3, 3), (123, 124, 2, 2)], [(124.142, 2, "AlarmLow")])
        check(brief(span[0]) == ("scale-in", "poll", 3, "0.0", "raw lag -0.142 s shown as 0.0 (same-second poll or clock offset)"),
              "a poll that ends in the activity's second is not before it, and a negative lag is stated")
        ended = scaled("end", [(100, 101, 1, 1), (130, 133, 2, 2)], [(120, 2, "AlarmHigh")])
        check(brief(ended[0]) == ("scale-out", "poll", 1, "13.0", ""), "the effect is measured to the poll end")
        absent = scaled("no-end", [(100, None, 1, 1), (130, None, 2, 2)], [(120, 2, "AlarmHigh")])
        check(brief(absent[0]) == ("scale-out", "poll", 1, "10.0", "no usable poll end; poll start used"), "a poll without an end")
        absent = scaled("no-end-own", [(109, None, 3, 3), (124, None, 2, 2)], [(124.142, 2, "AlarmLow")])
        check(brief(absent[0]) == ("scale-in", "poll", 3, "0.0", "no usable poll end; poll start used; "
                                   "raw lag -0.142 s shown as 0.0 (same-second poll or clock offset)"),
              "a poll without an end in the activity's own second")
        backward = scaled("end-before-start", [(100, 101, 1, 1), (130, 125, 2, 2)], [(120, 2, "AlarmHigh")])
        check(brief(backward[0])[3:] == ("10.0", "no usable poll end; poll start used"), "a poll end before its start is not used")
        two = scaled("two", [(90, 91, 1, 1), (110, 111, 2, 2), (260, 261, 3, 3)], [(100, 2, "AlarmHigh"), (250, 3, "AlarmHigh")],
                     [(-30, 80.0), (60, 80.0), (180, 80.0)])
        check([(r["event"], r["detection_s"]) for r in two] == [("scale-out", "130.0"), ("scale-out", "70.0")],
              "a later activity's reference is not a minute before the previous activity; the slack is kept for the first")

        outs = [os.path.join(tmp, "out1"), os.path.join(tmp, "out2")]
        for out in outs:
            del MISSING[:]
            with contextlib.redirect_stdout(io.StringIO()):
                rc = main(["--raw-root", raw, "--out", out, "--cost-ledger", ledger, "--pipeline-runs", pr, "--local-hadoop", lh,
                           "--local-spark", ls, "--emr-hadoop", eh, "--emr-spark", es])
            check(rc == 0, "exit code")
        names = sorted(os.listdir(outs[0]))
        check(names == sorted(os.listdir(outs[1])), "same files")
        for n in names:
            with open(os.path.join(outs[0], n), "rb") as f, open(os.path.join(outs[1], n), "rb") as g:
                check(f.read() == g.read(), "deterministic: " + n)
        out = outs[0]

        runs = dict((r["run_id"], r) for r in rows_of(out, "runs.csv"))
        check(sorted(runs) == ["e-cut", "e-empty", "e-error", "e-tool", "no-record", "null-latency", "plain", "stopped", "zipped"],
              "every run is listed")
        check(runs["e-tool"]["status"] == "tool output, no runner record", "E run without a runner record")
        check(runs["e-empty"]["status"] == "NO TOOL OUTPUT, no runner record", "E run without output")
        miss = rows_of(out, "missing.csv")
        check(not any("e-retrieval-modes" in r["file"] and "run-record.json" in r["file"] for r in miss), "E record is not missing")
        ret = [r for r in rows_of(out, "retrieval-modes.csv") if r["run_id"] == "e-tool"]
        check([(r["question"], r["status"]) for r in ret] == [("q03", "OK"), ("q04", "FAILED"), ("q16", "UNSUPPORTED")], "E keeps every row")
        check(all(r["backend"] == "image-standin" and r["mode"] == "fused" for r in ret), "E backend and mode")
        check(ret[0]["units_found_raw"] == "2" and ret[0]["units_beyond_self"] == "1" and ret[0]["latency_ms"] == "1.500", "E overlap")
        check(ret[1]["notes"] == "why" and ret[1]["latency_ms"] == "2.000" and ret[2]["latency_ms"] == "", "E failed rows")
        esum = [r for r in rows_of(out, "retrieval-summary.csv") if r["run_id"] == "e-tool"]
        check(len(esum) == 1 and [esum[0][k] for k in ("backend", "rows", "ok", "failed", "unsupported", "units_found_raw",
                                                       "units_beyond_self", "units_expected")]
              == ["image-standin", "3", "1", "1", "1", "2", "1", "2"], "E summary")
        outcomes = dict((r["run_id"], (r["outcome"], r["rows_found"])) for r in rows_of(out, "retrieval-outputs.csv"))
        check(outcomes == {"e-tool": ("some rows FAILED or UNSUPPORTED", "3"), "e-cut": ("NO RETRIEVAL_RESULT LINE", "2"),
                           "e-error": ("TOOL ERROR", "0")}, "E outcomes")
        why = [r["reason"] for r in miss if r["run"] == "e-cut"]
        check("the header states 3 retrieval(s), 2 row(s) found" in why and "unreadable RETRIEVAL row (line 3)" in why
              and "1 line(s) without a RETRIEVAL prefix were not used" in why, "E cut output is reported")
        check(not any(r["run"] == "e-tool" for r in miss), "E complete output has no missing entry")
        check(runs["stopped"]["status"] == "failed" and "130" in runs["stopped"]["aborted"], "aborted run")
        check(runs["no-record"]["status"] == "NO RUN RECORD", "run without a record")
        for n in ("http-load-phases.csv", "http-load-status.csv", "task-counts.csv", "scaling-events.csv", "cloudwatch.csv"):
            got = {}
            for run in ("plain", "zipped"):
                got[run] = [dict(r, run_id="") for r in rows_of(out, n) if r["run_id"] == run]
            check(got["plain"] and got["plain"] == got["zipped"], "gzipped equals plain: " + n)
        ph = [r for r in rows_of(out, "http-load-phases.csv") if r["run_id"] == "plain" and r["phase"] == "c1" and r["route"] == "ALL"][0]
        check(ph["requests"] == "10" and ph["ok_2xx"] == "9" and ph["p95_ms"] == "10.00", "phase row")
        cool = [r for r in rows_of(out, "http-load-phases.csv") if r["run_id"] == "plain" and r["phase"] == "cooldown"][0]
        check(ph["aborted"] == "False" and cool["aborted"] == "True", "aborted phases are exported")
        check(ph["scheduled_end_utc"] == ts(55) and cool["scheduled_end_utc"] == "" and ph["answered_no_latency"] == "0",
              "scheduled phase ends are exported")
        nl = dict((r["route"], r) for r in rows_of(out, "http-load-phases.csv") if r["run_id"] == "null-latency")
        check(nl["ALL"]["requests"] == "3" and nl["ALL"]["ok_2xx"] == "3" and nl["ALL"]["answered_no_latency"] == "2"
              and nl["ALL"]["p50_ms"] == "100.00" and nl["query"]["p50_ms"] == "", "a null latency is counted, not measured")
        nlq = [r for r in rows_of(out, "queries.csv") if r["run_id"] == "null-latency"]
        check(len(nlq) == 1 and nlq[0]["answered"] == "True" and nlq[0]["answer_seconds"] == "", "a query without a latency")
        check(any(r["run"] == "null-latency" and r["reason"].startswith("phase c1: 2 answered request(s) without latency_ms") for r in miss),
              "null latencies are reported")
        nl_rps, _, nl_p95 = bucket_series(unmeasured)
        check(len(nl_rps["graph"]) == 2 and [v for _, v in nl_p95["graph"]] == [100.0] and "query" not in nl_p95,
              "a null latency is no plot point")
        with open(os.path.join(out, "latency-null-latency.svg"), encoding="utf-8") as f:
            check("n=3 (2 without latency)" in f.read(), "the latency plot counts null latencies")
        check(any(r["reason"].startswith("RUN MISMATCH: the summary names run-1") for r in miss), "summary against its manifest")
        check(any("no spark pipeline record names run run-1" in r["reason"] for r in miss), "summary without a pipeline record")
        check(not any("RUN MISMATCH" in r["reason"] and rs_emr in r["reason"] and r["run"] in ("emr", "emr spark") for r in miss),
              "no false summary mismatch")
        evs = [r for r in rows_of(out, "scaling-events.csv") if r["run_id"] == "plain"]
        ev = evs[0]
        check(ev["event"] == "scale-out" and ev["detection_s"] == "20.0" and ev["effect_s"] == "10.0" and ev["in_window"] == "True",
              "scale-out")
        check(len(evs) == 2 and evs[1]["event"] == "scale-in" and evs[1]["in_window"] == "False" and evs[1]["effect_s"] == "",
              "a late activity is kept and labelled")
        why = [r["reason"] for r in miss if r["run"] == "plain"]
        check(any(x.startswith("1 activity(ies) after the run window") for x in why)
              and any(x.startswith("1 activity(ies) before the run window") for x in why), "late and early activities are counted")
        check(any(x.startswith("RUN MISMATCH: the record's run_id is another-run") for x in why), "run directory mismatch")
        check(not any(r["run"] == "zipped" and "RUN MISMATCH" in r["reason"] for r in miss), "no false run mismatch")
        check(any(r["run"] == "e-cut" and r["reason"].startswith("RUN MISMATCH: row q03 fused") for r in miss), "E graph run mismatch")
        check(any(r["run"] == "dev-b-spark" and r["reason"].startswith("RUN MISMATCH") for r in miss)
              and not any(r["run"] == "dev-a-spark" and r["reason"].startswith("RUN MISMATCH") for r in miss), "Spark input run mismatch")
        check("9 of 10 request(s) answered 200" in runs["plain"]["status_reasons"]
              and "1 of 2 planned phase(s) ran" in runs["plain"]["status_reasons"]
              and "1 failed poll(s)" in runs["plain"]["status_reasons"]
              and "phase cooldown aborted" in runs["plain"]["status_reasons"], "reasons of a partial run")
        check("aborted at step run (exit 130)" in runs["stopped"]["status_reasons"], "reason of an aborted run")
        check(runs["no-record"]["status_reasons"] == "no readable run-record.json", "reason without a record")
        check(runs["e-tool"]["status_reasons"] == "image-standin.txt: some rows FAILED or UNSUPPORTED", "E reason")
        with open(os.path.join(out, "timeline-plain.svg"), encoding="utf-8") as f:
            svg = f.read()
        # Polls at 0 s and 30 s with none between: two dots in the task panel, no line across the gap.
        check('<circle cx="70.0"' in svg and svg.count("<circle") >= 2, "plot breaks on a gap")

        pipe = dict((r["record"], r) for r in rows_of(out, "pipeline-runs.csv"))
        check(len(pipe) == 9, "every record is listed")
        check(pipe["dev-a-hadoop-2.json"]["run_id_from"] == "none" and pipe["dev-a-hadoop-2.json"]["run_id_source"] == "given"
              and any(r["run"] == "dev-a-hadoop-2" and "not confirmed" in r["reason"] for r in miss), "run_id_from")
        clean, left, minimal = pipe["dev-c-clean.json"], pipe["dev-c-left.json"], pipe["dev-c-minimal.json"]
        check(clean["cluster_state"] == "TERMINATED" and clean["cluster_may_be_running"] == "False" and clean["attention"] == ""
              and clean["record_incomplete"] == "", "terminated cluster")
        check(left["cluster_state"] == "RUNNING" and left["cluster_may_be_running"] == "True"
              and left["attention"].startswith("CLUSTER MAY BE RUNNING (cluster j-1"), "leftover cluster")
        check(minimal["cluster_may_be_running"] == "unknown" and minimal["record_incomplete"] == "True"
              and "CLUSTER MAY BE RUNNING: unknown" in minimal["attention"] and "RECORD INCOMPLETE" in minimal["attention"],
              "unknown cluster and incomplete record")
        with open(os.path.join(out, "tables.md"), encoding="utf-8") as f:
            tables = f.read()
        top = tables.split("## Runs (all", 1)[0]
        check("dev-c-left.json: CLUSTER MAY BE RUNNING" in top and "dev-c-minimal.json: CLUSTER MAY BE RUNNING: unknown" in top
              and "RECORD INCOMPLETE" in top and "dev-c-clean.json" not in top, "attention at the top of tables.md")
        check("| aborted | cap_reached | scheduled_end_utc | answered_no_latency |" in tables, "tables.md phase columns")
        check("| detection_s | effect_s | effect_note |" in tables, "tables.md scaling columns")
        check("The ALL row of the `llm-latency` phase mixes" in tables, "tables.md labels")
        check("| units_found_raw | units_beyond_self |" in tables and "| cluster_may_be_running | cluster_state |" in tables,
              "tables.md columns")
        check(pipe["dev-a-failed.json"]["status"] == "failed" and "create-cluster" in pipe["dev-a-failed.json"]["failure"]
              and pipe["dev-a-failed.json"]["evidence"] == "MISSING", "failed record")
        check(pipe["dev-broken.json"]["status"] == "UNREADABLE RECORD", "broken record")
        check(pipe["dev-a-spark.json"]["er_policy"] == "er-v4", "policy column")
        jobs = dict((r["job"], r) for r in rows_of(out, "emr-jobs.csv") if r["side"] == "emr record" and r["stage"] == "hadoop")
        j1, j2 = jobs["j01-x"], jobs["j02-y"]
        check(j1["duration_ms"] == "12000" and j1["shuffle_read_bytes"] == "99" and j1["failed_map_attempts"] == "1", "record job")
        check(j1["failed_reduce_attempts"] == "" and j2["duration_ms"] == "" and j2["shuffle_read_bytes"] == "", "absent stays empty")
        hist = rows_of(out, "emr-job-history.csv")
        check(len(hist) == 1 and hist[0]["run_ms"] == "3000" and hist[0]["status"] == "SUCCEEDED", "job history")
        pol = set((r["side"], r["er_policy"]) for r in rows_of(out, "emr-jobs.csv") if r["stage"] == "spark")
        check(pol == set([("local", "er-v3"), ("emr", "er-v4"), ("emr record", "er-v4")]), "Spark policies")
        cmp_rows = rows_of(out, "emr-counter-comparison.csv")
        check([(r["source"], r["counter"], r["local"], r["emr"], r["result"]) for r in cmp_rows]
              == [("dev-a-hadoop-2.json", "IN", "10", "11", "MISMATCH"), ("dev-a-hadoop.json", "IN", "10", "10", "match")],
              "two attempts with one run ID are both compared")
        j07 = [(r["emr_source"], r["table"], r["result"]) for r in rows_of(out, "emr-hash-comparison.csv") if r["stage"] == "hadoop j07"]
        check(j07 == [(os.path.join(eh, "one", "j07-export"), "works", "match"),
                      (os.path.join(eh, "two", "j07-export"), "works", "MISMATCH")], "two j07 attempts stay apart")
        hashes = dict((r["table"], r["result"]) for r in rows_of(out, "emr-hash-comparison.csv") if r["stage"] == "spark")
        check(hashes == {"NEPTUNE/same": "match", "NEPTUNE/differs": "policy difference (er-v3 vs er-v4)"}, "hash labels")
        reasons = [r["reason"] for r in rows_of(out, "missing.csv")]
        check(any(r.startswith("read stopped after") for r in reasons), "truncated gzip is reported")
        check("no evidence object in the record" in reasons and "no duration for j02-y" in reasons, "missing evidence is reported")
        check(any(r["section"] == "cumulative" for r in rows_of(out, "cost.csv")), "cost")
    del MISSING[:]
    print("derive: self-test passed")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
