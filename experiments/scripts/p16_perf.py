#!/usr/bin/env python3
"""Phase 16 group 5: performance and elasticity from the raw data of Experiments D and F.

Owner: experiment-engineer. Run only by the human, from the repository root. Python 3.9 or newer,
standard library only, no network, no load is sent.

  python3 -B experiments/scripts/p16_perf.py --self-test
  python3 -B experiments/scripts/p16_perf.py --label 20261124T230000Z

Percentiles are nearest-rank, as in derive.py. Latency percentiles cover every answered request
(set "answered") or 2xx only (set "2xx").

Bootstrap, seed 20261124, 1000 resamples, percentile 95% CI:
- Over requests (iid). A nearest-rank percentile of a resample of n is its k-th order statistic.
  The k-th order statistic of n uniforms is Beta(k, n-k+1), so drawing that Beta and taking the
  sorted sample at floor(U*n) gives exactly the distribution of the plain bootstrap at the cost of
  one draw per resample, whatever n is (104,296 at c50). Error counts are drawn one by one, only
  for groups that have errors. Throughput has no iid interval: a resample of n keeps n.
- Over 10 s windows (block). Windows start at the phase start; a request belongs to the window of
  its ts_start (the last window takes the tail). Windows are resampled with replacement and pooled.
  The pooled percentile is found by bisection over the sorted values with a count per window, so
  nothing is re-sorted.
Closed-loop requests depend on each other, so the iid interval is too narrow; the block interval is
the one to read. Neither covers run-to-run variation: each level ran once. Phases with fewer than 30
requests get no interval. Expected run time: about one to two minutes (estimated, not measured).

Scaling delay follows derive.py (scaling_rows); recovery times follow experiments/results/summary.md.
Cost rows are copied from experiments/results/cost.csv and labelled ESTIMATE.

Exit codes: 0 ok (differences are printed, not hidden), 2 usage or overwrite refused, 4 freeze check
failed, 5 unusable raw data.
"""

import argparse
import bisect
import collections
import csv
import datetime as dt
import gzip
import hashlib
import io
import json
import math
import os
import random
import re
import sys

UTC = dt.timezone.utc
SEED = 20261124
RESAMPLES = 1000
WINDOW_S = 10
MIN_CI_N = 30
TARGET_CPU = 50.0
MANIFEST = "experiments/evaluation/p16-evaluation.json"
D_DIR = "experiments/d-query-load/raw/d-query-load-20261124t053839z-efed1b81a3dd"
F_DIR = "experiments/f-failure-recovery/raw/f-failure-recovery-20261124t100254z-29f2de7b2c5e"
RUNS = (("D", D_DIR, "requests.jsonl.gz"), ("F", F_DIR, "requests.jsonl"))
RES = "experiments/results/"
OPTIONAL = [RES + n for n in ("http-load-phases.csv", "scaling-events.csv", "recovery.csv", "cost.csv")]
RAW_OUT = "experiments/p16-performance/raw"
OUT = {"levels": RES + "p16-perf-levels.csv", "status": RES + "p16-perf-status.csv", "scaling": RES + "p16-perf-scaling.csv",
       "recovery": RES + "p16-perf-recovery.csv", "cost": RES + "p16-perf-cost.csv"}
GRAPH = ("graph-node", "graph-neighbors")

# Transcribed from experiments/results/summary.md (Recovery time, by definition) for comparison only.
SUMMARY_RECOVERY = {"client_outage_s": "183.5", "no_success_gap_s": "175.7", "launch_to_first_ok_s": "178.1",
                    "not_ready_span_s": "149.9", "launch_to_steady_s": "252.0", "failure_window_s": "183.6"}

CAVEATS = (
    "Graph and evidence readers were on image-standin in D and F: no Neptune latency is measured.",
    "One client host; client latency includes its network path.",
    "The offset between the host clock and the AWS clock is unknown; every host-to-AWS interval carries it.",
    "Single run per level; the intervals do not cover run-to-run variation.",
    "Closed loop with think time (D 125 ms, F 100 ms): throughput is not a capacity figure.",
    "D stopped at 50 clients; 300 rps throttle; maximum 3 graph tasks.",
    "F is one induced outage of a one-task service: replacement and recovery, not failover. Its error-rate interval describes "
    "the sampled windows of that event and is not a failure probability.",
    "llm-latency and query-replay phases mix queries and job polls and are too small for intervals.",
    "Cost rows are ESTIMATES copied from the ledger, not measurements.",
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
    checked = {}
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
            continue
        parents = sorted((d for d in listed if p.startswith(d + "/")), key=len)
        if parents:
            d = parents[-1]
            if d not in checked:
                found = [k for k, v in sorted(dir_hashes(os.path.join(root, d), root).items()) if v == listed[d].get("sha256")]
                if not found:
                    die(4, "directory hash differs from the freeze manifest: %s" % d)
                checked[d] = found[0]
                print("STEP freeze listed-directory path=%s rule=%s" % (d, found[0]))
        elif p in required:
            die(4, "required input is not in the freeze manifest: " + p)
        else:
            print("STEP freeze UNLISTED derived input path=%s" % p)
    return hashes


# --- reading ----------------------------------------------------------------------------------


def parse_time(v):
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
    return "" if t is None else t.strftime("%Y-%m-%dT%H:%M:%S.") + "%03dZ" % (t.microsecond // 1000)


def secs(a, b):
    return None if a is None or b is None else (b - a).total_seconds()


def num(v, digits):
    return "" if v is None else ("%." + str(digits) + "f") % v


def walk(v):
    if isinstance(v, dict):
        yield v
        for x in v.values():
            for y in walk(x):
                yield y
    elif isinstance(v, list):
        for x in v:
            for y in walk(x):
                yield y


def short(service):
    return str(service).rsplit("/", 1)[-1].rsplit("-", 1)[-1]


def read_json(path):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError) as e:
        die(5, "unreadable %s: %s" % (path, type(e).__name__))


Req = collections.namedtuple("Req", "phase route status latency start end error")


def read_requests(path):
    out = []
    try:
        with (gzip.open(path, "rt", encoding="utf-8") if path.endswith(".gz") else open(path, encoding="utf-8")) as f:
            for line in f:
                if line.strip():
                    r = json.loads(line)
                    lat = r.get("latency_ms")
                    out.append(Req(str(r.get("phase")), str(r.get("route")), r.get("status"), None if lat is None else float(lat),
                                   parse_time(r["ts_start"]), parse_time(r["ts_end"]), r.get("error")))
    except (OSError, EOFError, ValueError, KeyError) as e:
        die(5, "unreadable %s: %s" % (path, type(e).__name__))
    if any(r.start is None or r.end is None for r in out):
        die(5, "a request in %s has no usable time" % path)
    return out


def read_jsonl(path):
    try:
        with open(path, encoding="utf-8") as f:
            return [json.loads(x) for x in f if x.strip()]
    except (OSError, ValueError) as e:
        die(5, "unreadable %s: %s" % (path, type(e).__name__))


def read_phases(doc):
    return [{"name": p["name"], "concurrency": p["concurrency"], "start": parse_time(p["start_utc"]), "end": parse_time(p["end_utc"])}
            for p in doc["phases"]]


def read_polls(lines):
    """(poll start, poll end or None, service, desired, running), sorted."""
    out = []
    for x in lines:
        t, e = parse_time(x.get("ts")), parse_time(x.get("ts_end"))
        if t is None:
            continue
        if e is not None and e < t:
            e = None
        for s in x.get("services") or []:
            if s.get("running") is not None:
                out.append((t, e, short(s["service"]), s.get("desired"), s["running"]))
    return sorted(out, key=lambda r: (r[0], r[2]))


# --- statistics -------------------------------------------------------------------------------


def rank_of(p, n):
    return max(1, math.ceil(p / 100.0 * n))


def percentile(sorted_values, p):
    return sorted_values[rank_of(p, len(sorted_values)) - 1] if sorted_values else None


def interval(values):
    s = sorted(values)
    return percentile(s, 2.5), percentile(s, 97.5)


def iid_percentile_ci(s, p, name):
    """Exact simulation of the bootstrap of a nearest-rank percentile (see the module text)."""
    n = len(s)
    if n < MIN_CI_N:
        return None, None
    rng, k = random.Random("%d|%s" % (SEED, name)), rank_of(p, n)
    return interval([s[min(n - 1, int(rng.betavariate(k, n - k + 1) * n))] for _ in range(RESAMPLES)])


def iid_rate_ci(hits, n, name):
    if n < MIN_CI_N:
        return None, None
    if hits == 0 or hits == n:
        return hits / float(n), hits / float(n)
    rng, p = random.Random("%d|%s" % (SEED, name)), hits / float(n)
    draw = rng.random
    return interval([sum(1 for _ in range(n) if draw() < p) / float(n) for _ in range(RESAMPLES)])


def pooled_percentile(all_sorted, blocks, weights, p):
    """Nearest-rank percentile of the pooled sample in which block i occurs weights[i] times."""
    used = [(b, w) for b, w in zip(blocks, weights) if w and b]
    total = sum(len(b) * w for b, w in used)
    if total == 0:
        return None
    k, lo, hi = rank_of(p, total), 0, len(all_sorted) - 1
    while lo < hi:
        mid = (lo + hi) // 2
        v = all_sorted[mid]
        if sum(w * bisect.bisect_right(b, v) for b, w in used) >= k:
            hi = mid
        else:
            lo = mid + 1
    return all_sorted[lo]


def block_weights(n, name):
    rng = random.Random("%d|%s" % (SEED, name))
    out = []
    for _ in range(RESAMPLES):
        w = [0] * n
        for _ in range(n):
            w[int(rng.random() * n)] += 1
        out.append(w)
    return out


def windows(reqs, start, duration):
    n = max(1, int(round(duration / WINDOW_S)))
    out = [[] for _ in range(n)]
    for r in reqs:
        out[min(n - 1, max(0, int((r.start - start).total_seconds() // WINDOW_S)))].append(r)
    return out


def is_ok(r):
    return isinstance(r.status, int) and 200 <= r.status < 300


# --- tables -----------------------------------------------------------------------------------


LEVEL_F = ["run", "phase", "concurrency", "route", "set", "metric", "n", "value", "iid_ci95_low", "iid_ci95_high", "windows",
           "block_ci95_low", "block_ci95_high", "note"]


def level_rows(run, phases, reqs):
    by = collections.defaultdict(list)
    for r in reqs:
        by[r.phase].append(r)
    rows = []
    for p in phases:
        sel = by.get(p["name"], [])
        if not sel:
            continue
        dur = secs(p["start"], p["end"])
        routes = [("ALL", sel)] + [(t, [r for r in sel if r.route == t]) for t in sorted(set(r.route for r in sel))]
        for route, rs in routes:
            enough = len(rs) >= MIN_CI_N
            wins = windows(rs, p["start"], dur)
            name = "%s|%s|%s" % (run, p["name"], route)
            weights = block_weights(len(wins), name + "|block") if enough else []
            note = "single run" if enough else "single run; n < %d, no interval" % MIN_CI_N

            def add(lset, metric, n, value, iid, block, extra="", digits=2):
                rows.append({"run": run, "phase": p["name"], "concurrency": p["concurrency"], "route": route, "set": lset,
                             "metric": metric, "n": n, "value": num(value, digits) or "n/a", "iid_ci95_low": num(iid[0], digits) or "n/a",
                             "iid_ci95_high": num(iid[1], digits) or "n/a", "windows": len(wins), "block_ci95_low": num(block[0], digits) or "n/a",
                             "block_ci95_high": num(block[1], digits) or "n/a", "note": note + ("; " + extra if extra else "")})

            counts = [len(w) for w in wins]
            fails = [sum(1 for r in w if not is_ok(r)) for w in wins]
            failed = sum(fails)

            def rates(values):
                return interval([sum(a * b for a, b in zip(values, w)) / dur for w in weights]) if weights else (None, None)

            # windows * 10 s equals the phase duration within the last window's tail (below 0.2 s)
            add("all", "throughput_rps", len(rs), len(rs) / dur, (None, None), rates(counts), "no iid interval: a resample keeps n")
            add("all", "throughput_2xx_rps", len(rs), (len(rs) - failed) / dur, (None, None), rates([a - b for a, b in zip(counts, fails)]),
                "no iid interval")
            block = (None, None)
            if weights:
                reps = []
                for w in weights:
                    total = sum(a * b for a, b in zip(counts, w))
                    if total:
                        reps.append(sum(a * b for a, b in zip(fails, w)) / float(total))
                block = interval(reps)
            extra = "0 errors: exact one-sided 95%% upper bound %.6f if requests were independent" % (
                1 - 0.05 ** (1.0 / len(rs))) if failed == 0 else "%d of %d not 2xx" % (failed, len(rs))
            add("all", "error_rate", len(rs), failed / float(len(rs)), iid_rate_ci(failed, len(rs), name + "|err"), block, extra, 5)
            for lset in ("answered", "2xx"):
                keep = (lambda r: r.status and r.latency is not None) if lset == "answered" else (
                    lambda r: is_ok(r) and r.latency is not None)
                blocks = [sorted(r.latency for r in w if keep(r)) for w in wins]
                s = sorted(v for b in blocks for v in b)
                for pc in (50, 95, 99):
                    key = "%s|%s|p%d" % (name, lset, pc)
                    reps = [v for v in (pooled_percentile(s, blocks, w, pc) for w in weights) if v is not None] if len(s) >= MIN_CI_N else []
                    add(lset, "p%d_ms" % pc, len(s), percentile(s, pc), iid_percentile_ci(s, pc, key),
                        interval(reps) if reps else (None, None))
        print("STEP level run=%s phase=%s requests=%d windows=%d" % (run, p["name"], len(sel), len(windows(sel, p["start"], dur))))
    return rows


STATUS_F = ["run", "phase", "route", "status", "error", "requests", "of", "rate", "iid_ci95_low", "iid_ci95_high", "note"]


def status_rows(run, phases, reqs):
    rows = []
    for p in phases:
        sel = [r for r in reqs if r.phase == p["name"]]
        for route in ["ALL"] + sorted(set(r.route for r in sel)):
            rs = sel if route == "ALL" else [r for r in sel if r.route == route]
            if not rs:
                continue
            cnt = collections.Counter((str(r.status), r.error or "") for r in rs)
            for (st, err), n in sorted(cnt.items()):
                lo, hi = iid_rate_ci(n, len(rs), "%s|%s|%s|%s|%s" % (run, p["name"], route, st, err))
                rows.append({"run": run, "phase": p["name"], "route": route, "status": st, "error": err, "requests": n, "of": len(rs),
                             "rate": "%.5f" % (n / float(len(rs))), "iid_ci95_low": num(lo, 5) or "n/a", "iid_ci95_high": num(hi, 5) or "n/a",
                             "note": "single run; interval assumes independent requests"})
    return rows


SCALE_F = ["run", "service", "event", "activity_start_utc", "desired_before", "desired_after", "reference_utc", "detection_s", "effect_s", "note"]


def scaling_rows(run, doc, phases, polls, cpu, start):
    """The rules of derive.py scaling_rows, for the activities at or after the window start."""
    acts, seen = [], set()
    for x in walk(doc):
        if not (x.get("StartTime") and x.get("ResourceId")):
            continue
        aid, t = x.get("ActivityId") or (x["StartTime"], x["ResourceId"]), parse_time(x["StartTime"])
        if aid in seen:
            continue
        seen.add(aid)
        if t is not None and t >= start:
            acts.append((t, x))
    acts.sort(key=lambda q: (q[0], str(q[1]["ResourceId"])))
    cool = next((p["start"] for p in phases if p["concurrency"] == 0), None)
    rows, last = [], {}
    for t, x in acts:
        svc = short(x["ResourceId"])
        m = re.search(r"desired count to (\d+)", str(x.get("Description")))
        new = int(m.group(1)) if m else None
        second = t.replace(microsecond=0)
        before = [r for r in polls if r[2] == svc and (r[1] or r[0]) < second and r[3] is not None]
        old = before[-1][3] if before else None
        cause = str(x.get("Cause") or "")
        if x.get("NotScaledReasons"):
            kind = "not-scaled"
        elif new is not None and old is not None and new != old:
            kind = "scale-out" if new > old else "scale-in"
        elif "AlarmHigh" in cause:
            kind = "scale-out"
        elif "AlarmLow" in cause:
            kind = "scale-in"
        else:
            kind = "unknown"
        ref = None
        if kind == "scale-out":
            since = last.get(svc) or start - dt.timedelta(seconds=60)
            ref = next((q for q, v in sorted(cpu.get(svc, [])) if v > TARGET_CPU and since <= q <= t), None)
        elif kind == "scale-in":
            ref = cool if cool is not None and cool <= t else None
        eff, note = None, "carries the host-to-AWS clock offset"
        if new is not None and kind != "not-scaled" and x.get("StatusCode") in (None, "Successful", "InProgress"):
            after = [r for r in polls if r[2] == svc and (r[1] or r[0]) >= second and r[4] == new]
            if after:
                eff = max(0.0, secs(t, after[0][1] or after[0][0]))
        rows.append({"run": run, "service": svc, "event": kind, "activity_start_utc": iso(t), "desired_before": "" if old is None else old,
                     "desired_after": "" if new is None else new, "reference_utc": iso(ref), "detection_s": num(secs(ref, t), 1),
                     "effect_s": num(eff, 1), "note": note})
        if kind in ("scale-out", "scale-in"):
            last[svc] = t
    return rows


REC_F = ["metric", "value_s", "from_utc", "to_utc", "clock", "summary_value", "agrees", "definition"]


def recovery_rows(reqs, polls, events, printed):
    """F's recovery times, by the definitions in summary.md. events: [(time, message)] of the graph service."""
    g = [r for r in reqs if r.route in GRAPH and r.phase == "load"]
    bad = [r for r in g if not is_ok(r)]
    if not bad:
        die(5, "F has no failed graph request")
    oks = sorted(r.end for r in g if r.status == 200)
    f0, f1 = min(r.start for r in bad), max(r.end for r in bad)
    first_bad_end = min(r.end for r in bad)
    new_ok = next((t for t in oks if t > f1), None)
    old_ok = max((t for t in oks if new_ok is not None and t < new_ok), default=None)
    nr = [r.end for r in bad if r.error == "NOT_READY"]
    launch = next((t for t, m in sorted(events) if printed is not None and t >= printed and "has started 1 tasks" in m), None)
    steady = next((t for t, m in sorted(events) if launch is not None and t > launch and "steady state" in m), None)
    ends = sorted(r.end for r in bad)
    quiet = next((t for t in ends if not any(r.start >= t and (r.start - t).total_seconds() < 30 for r in bad)), None)
    later = quiet is not None and any(r.start > quiet for r in bad)
    down = [r for r in polls if r[2] == "graph" and r[4] == 0 and r[0] >= f0 - dt.timedelta(seconds=30)]
    up = [r for r in polls if r[2] == "graph" and r[4] >= 1 and down and r[0] > down[-1][0]]
    out = []

    def add(metric, a, b, clock, definition):
        v = num(secs(a, b), 1)
        want = SUMMARY_RECOVERY.get(metric, "")
        out.append({"metric": metric, "value_s": v or "n/a", "from_utc": iso(a), "to_utc": iso(b), "clock": clock, "summary_value": want,
                    "agrees": (v == want) if want else "", "definition": definition})

    add("client_outage_s", f0, f1, "host", "first failed graph request start to last failed graph request end")
    add("no_success_gap_s", old_ok, new_ok, "host", "last 200 end before the gap to first 200 end after the last failure")
    add("launch_to_first_ok_s", launch, new_ok, "AWS to host, offset unknown", "ECS started event to first new 200 end")
    add("not_ready_span_s", min(nr) if nr else None, max(nr) if nr else None, "host", "first NOT_READY answer end to last NOT_READY answer end")
    add("launch_to_steady_s", launch, steady, "AWS", "ECS started event to ECS steady state event")
    add("failure_window_s", first_bad_end, new_ok, "host", "first failure end to first 200 end after the last failure (recovery.csv)")
    add("first_30s_without_failure", quiet, None, "host", "starts at from_utc; a graph failure follows it: %s" % ("yes" if later else "no"))
    add("running_poll_bracket", down[-1][0] if down else None, up[0][0] if up else None, "host, 15 s poll",
        "last poll with running 0 to first later poll with running >= 1")
    return out


def compare(label, recorded, computed, key_fields, fields):
    """Prints every difference. Returns (compared, different)."""
    base = dict((tuple(r.get(k, "") for k in key_fields), r) for r in recorded)
    n = bad = 0
    for c in computed:
        key = tuple(str(c[k]) for k in key_fields)
        r = base.get(key)
        if r is None:
            bad += 1
            n += 1
            print("DIFF %s key=%s not in the recorded table" % (label, key))
            continue
        for f in fields:
            n += 1
            if str(r.get(f, "")) != str(c[f]):
                bad += 1
                print("DIFF %s key=%s %s recorded=%s recomputed=%s" % (label, key, f, r.get(f), c[f]))
    for key in sorted(set(base) - set(tuple(str(c[k]) for k in key_fields) for c in computed)):
        n += 1
        bad += 1
        print("DIFF %s key=%s recorded but not recomputed" % (label, key))
    print("STEP compare %s values=%d differences=%d" % (label, n, bad))
    return n, bad


PHASE_CMP = ["requests", "error_rate", "throughput_rps", "throughput_2xx_rps", "p50_ms", "p95_ms", "p99_ms", "p50_2xx_ms", "p95_2xx_ms", "p99_2xx_ms"]


def phase_compare_rows(levels, run_ids):
    out = collections.OrderedDict()
    for r in levels:
        o = out.setdefault((r["run"], r["phase"], r["route"]), {"run_id": run_ids[r["run"]], "phase": r["phase"], "route": r["route"]})
        v = "" if r["value"] == "n/a" else r["value"]
        if r["set"] == "all":
            o[r["metric"]] = v
            o["requests"] = r["n"]
        else:
            o[r["metric"] if r["set"] == "answered" else r["metric"].replace("_ms", "_2xx_ms")] = v
    return list(out.values())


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


def read_csv(root, path, hashes):
    if path not in hashes:
        return None
    with open(os.path.join(root, path), encoding="utf-8", newline="") as f:
        return list(csv.DictReader(f))


def main(argv):
    ap = argparse.ArgumentParser(prog="p16_perf.py")
    ap.add_argument("--label", help="UTC label of the raw output directory, for example 20261124T230000Z")
    ap.add_argument("--root", default=".")
    ap.add_argument("--self-test", action="store_true")
    a = ap.parse_args(argv)
    if a.self_test:
        return self_test()
    if not a.label or not re.match(r"^\d{8}T\d{6}Z$", a.label):
        die(2, "--label must look like 20261124T230000Z")
    required, cpu_files = [], {}
    for run, d, req in RUNS:
        required += [d + "/" + n for n in (req, "phases.json", "ecs-services.jsonl", "scaling-activities.json")]
        folder = os.path.join(a.root, d, "metrics")
        names = sorted(os.listdir(folder)) if os.path.isdir(folder) else []
        cpu_files[run] = [d + "/metrics/" + n for n in names if n.endswith("-CPUUtilization-Average.json")]
        required += cpu_files[run]
    required += [F_DIR + "/actions.jsonl", F_DIR + "/ecs-service-events.json"]
    hashes = freeze_check(a.root, required, OPTIONAL)
    out_dir = os.path.join(a.root, RAW_OUT, a.label)
    for p in [out_dir] + [os.path.join(a.root, q) for q in sorted(OUT.values())]:
        if os.path.lexists(p):
            die(2, "exists, never overwritten: " + p)

    levels, statuses, scaling, recovery, run_ids = [], [], [], [], {}
    for run, d, req in RUNS:
        full = os.path.join(a.root, d)
        run_ids[run] = os.path.basename(d)
        phases = read_phases(read_json(os.path.join(full, "phases.json")))
        reqs = read_requests(os.path.join(full, req))
        polls = read_polls(read_jsonl(os.path.join(full, "ecs-services.jsonl")))
        print("STEP read run=%s requests=%d phases=%d polls=%d" % (run, len(reqs), len(phases), len(polls)))
        cpu = collections.defaultdict(list)
        for p in cpu_files[run]:
            doc = read_json(os.path.join(a.root, p))
            svc = short(doc["metric"]["dimensions"].get("ServiceName"))
            for s in doc["response"]["MetricDataResults"]:
                cpu[svc] += [(parse_time(t), float(v)) for t, v in zip(s["Timestamps"], s["Values"])]
        times = [p["start"] for p in phases] + [r[0] for r in polls]
        scaling += scaling_rows(run, read_json(os.path.join(full, "scaling-activities.json")), phases, polls, cpu, min(times))
        levels += level_rows(run, phases, reqs)
        statuses += status_rows(run, phases, reqs)
        if run == "F":
            events = []
            for x in walk(read_json(os.path.join(full, "ecs-service-events.json"))):
                if x.get("message") and x.get("createdAt") and "-graph)" in str(x["message"]):
                    t = parse_time(x["createdAt"])
                    if t is not None:
                        events.append((t, x["message"]))
            printed = next((parse_time(x.get("ts")) for x in read_jsonl(os.path.join(full, "actions.jsonl"))
                            if x.get("event") == "printed"), None)
            recovery = recovery_rows(reqs, polls, events, printed)
    for r in levels:
        if r["route"] == "ALL":
            print("LEVEL " + " ".join("%s=%s" % (k, r[k]) for k in LEVEL_F[:13]))
    for r in scaling:
        print("SCALING " + " ".join("%s=%s" % (k, r[k]) for k in SCALE_F[:9]))
    for r in recovery:
        print("RECOVERY " + " ".join("%s=%s" % (k, r[k]) for k in REC_F[:7]))

    compared = {}
    recorded = read_csv(a.root, RES + "http-load-phases.csv", hashes)
    if recorded is not None:
        mine = [r for r in recorded if r["run_id"] in run_ids.values() and r["requests"] != "0"]
        compared["http-load-phases"] = compare("http-load-phases.csv", mine, phase_compare_rows(levels, run_ids),
                                               ["run_id", "phase", "route"], PHASE_CMP)
    recorded = read_csv(a.root, RES + "scaling-events.csv", hashes)
    if recorded is not None:
        mine = [r for r in recorded if r["run_id"] in run_ids.values()]
        rows = [dict(r, run_id=run_ids[r["run"]]) for r in scaling]
        compared["scaling-events"] = compare("scaling-events.csv", mine, rows, ["run_id", "service", "activity_start_utc"],
                                             ["event", "desired_before", "desired_after", "reference_utc", "detection_s", "effect_s"])
    recorded = read_csv(a.root, RES + "recovery.csv", hashes)
    if recorded is not None:
        old = next((r["failure_window_s"] for r in recorded if r["service"] == "graph"), None)
        new = next(r["value_s"] for r in recovery if r["metric"] == "failure_window_s")
        print("%s recovery.csv failure_window_s recorded=%s recomputed=%s" % ("STEP compare" if old == new else "DIFF", old, new))
    for r in recovery:
        if r["agrees"] is False:
            print("DIFF summary.md %s stated=%s recomputed=%s" % (r["metric"], r["summary_value"], r["value_s"]))
    cost = [{"label": "ESTIMATE", "section": r["section"], "cells": r["cells"], "source": RES + "cost.csv"}
            for r in read_csv(a.root, RES + "cost.csv", hashes) or []]
    print("STEP cost rows=%d label=ESTIMATE" % len(cost))
    for c in CAVEATS:
        print("CAVEAT " + c)

    os.makedirs(out_dir)
    write_new(os.path.join(out_dir, "run.json"), json.dumps({
        "schema_version": "scholarchain.p16-performance/1", "label": a.label, "seed": SEED, "resamples": RESAMPLES,
        "window_seconds": WINDOW_S, "inputs_sha256": hashes, "script_sha256": sha256(os.path.abspath(__file__)),
        "python": sys.version.split()[0], "compared": compared, "caveats": list(CAVEATS)}, indent=2, sort_keys=True) + "\n")
    tables = (("levels", LEVEL_F, levels), ("status", STATUS_F, statuses), ("scaling", SCALE_F, scaling), ("recovery", REC_F, recovery),
              ("cost", ["label", "section", "cells", "source"], cost))
    for name, fields, rows in tables:
        write_new(os.path.join(out_dir, name + ".csv"), csv_text(fields, rows))
        write_new(os.path.join(a.root, OUT[name]), csv_text(fields, rows))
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

    t0 = dt.datetime(2026, 1, 1, tzinfo=UTC)

    def at(s):
        return t0 + dt.timedelta(seconds=s)

    def req(s, e, status=200, lat=1.0, error=None, route="graph-node", phase="load"):
        return Req(phase, route, status, lat, at(s), at(e), error)

    s = list(range(1, 101))
    check([percentile(s, p) for p in (50, 95, 99)] == [50, 95, 99] and percentile([], 50) is None, "nearest rank")
    check(parse_time("2026-01-01T00:00:01.5-06:00") == at(6 * 3600 + 1.5), "time")
    rng = random.Random(1)
    for _ in range(200):  # the pooled percentile equals a direct sort
        blocks = [sorted(rng.randrange(20) for _ in range(rng.randrange(6))) for _ in range(4)]
        weights = [rng.randrange(3) for _ in range(4)]
        every = sorted(v for b in blocks for v in b)
        pooled = sorted(v for b, w in zip(blocks, weights) for _ in range(w) for v in b)
        for p in (50, 95, 99):
            check(pooled_percentile(every, blocks, weights, p) == percentile(pooled, p), "pooled percentile")
    # The Beta draw agrees with a plain bootstrap of the same sample.
    plain = []
    for _ in range(2000):
        plain.append(percentile(sorted(s[int(rng.random() * 100)] for _ in range(100)), 50))
    a, b = interval(plain)
    c, d = iid_percentile_ci(s, 50, "x")
    check(abs(a - c) <= 3 and abs(b - d) <= 3, "beta shortcut")
    check(iid_percentile_ci(s, 50, "x") == (c, d) and iid_percentile_ci(s[:10], 50, "x") == (None, None), "deterministic, small n")
    check(iid_rate_ci(0, 100, "x") == (0.0, 0.0) and iid_rate_ci(1, 10, "x") == (None, None), "rates")
    lo, hi = iid_rate_ci(50, 100, "x")
    check(0.35 < lo < 0.45 and 0.55 < hi < 0.65, "rate interval")
    check(all(sum(w) == 5 for w in block_weights(5, "x")), "weights")
    w = windows([req(0, 1), req(9.9, 11), req(10, 11), req(20.05, 21)], at(0), 20.1)
    check([len(x) for x in w] == [2, 2], "windows, tail in the last")

    phases = [{"name": "load", "concurrency": 1, "start": at(0), "end": at(40)}, {"name": "cool", "concurrency": 0, "start": at(40), "end": at(80)}]
    reqs = [req(i, i + 1, 200 if i < 30 else 503, float(i + 1)) for i in range(40)]
    rows = dict(((r["route"], r["set"], r["metric"]), r) for r in level_rows("T", phases, reqs))
    check(rows[("ALL", "all", "throughput_rps")]["value"] == "1.00" and rows[("ALL", "all", "throughput_rps")]["block_ci95_low"] == "1.00", "throughput")
    check(rows[("ALL", "all", "error_rate")]["value"] == "0.25000", "error rate")
    check(rows[("ALL", "answered", "p50_ms")]["value"] == "20.00" and rows[("ALL", "2xx", "p50_ms")]["value"] == "15.00", "percentiles")
    cmp_row = phase_compare_rows(list(rows.values()), {"T": "run"})[0]
    check(cmp_row["requests"] == 40 and cmp_row["p50_2xx_ms"] == "15.00" and cmp_row["error_rate"] == "0.25000", "comparison row")
    st = [r for r in status_rows("T", phases, reqs) if r["route"] == "ALL"]
    check([(r["status"], r["requests"], r["rate"]) for r in st] == [("200", 30, "0.75000"), ("503", 10, "0.25000")], "statuses")
    check(compare("t", [{"k": "1", "v": "2"}], [{"k": 1, "v": 2}], ["k"], ["v"]) == (1, 0), "equal tables")
    check(compare("t", [{"k": "1", "v": "2"}, {"k": "9", "v": "0"}], [{"k": 1, "v": 3}], ["k"], ["v"]) == (2, 2), "differences are counted")

    polls = [(at(100), at(101), "graph", 1, 1), (at(130), at(133), "graph", 2, 2)]
    doc = {"x": [{"ActivityId": "a", "ResourceId": "service/c/sc-graph", "StartTime": iso(at(120)), "StatusCode": "Successful",
                  "Description": "Setting desired count to 2.", "Cause": "AlarmHigh"},
                 {"ActivityId": "b", "ResourceId": "service/c/sc-graph", "StartTime": iso(at(-500)), "Description": "early"}]}
    sc = scaling_rows("T", doc, phases, polls, {"graph": [(at(60), 80.0), (at(0), 10.0)]}, at(0))
    check(len(sc) == 1 and [sc[0][k] for k in ("event", "desired_before", "desired_after", "detection_s", "effect_s")]
          == ["scale-out", 1, 2, "60.0", "13.0"], "scale-out")
    sc = scaling_rows("T", {"x": [dict(doc["x"][0], Description="Setting desired count to 1.", Cause="AlarmLow")]}, phases,
                      [(at(100), at(101), "graph", 2, 2), (at(120), at(121), "graph", 1, 1)], {}, at(0))
    check([sc[0][k] for k in ("event", "detection_s", "effect_s")] == ["scale-in", "80.0", "1.0"], "scale-in")

    f = [req(0, 1), req(10, 11, 500), req(12, 13), req(20, 22, 503, error="NOT_READY"), req(50, 52, 503, error="NOT_READY"), req(60, 61)]
    ev = [(at(-5), "old has started 1 tasks"), (at(15), "x has started 1 tasks"), (at(90), "x has reached a steady state.")]
    rec = dict((r["metric"], r) for r in recovery_rows(
        f, [(at(5), None, "graph", 1, 1), (at(20), None, "graph", 1, 0), (at(35), None, "graph", 1, 1)], ev, at(8)))
    want = {"client_outage_s": "42.0", "no_success_gap_s": "48.0", "launch_to_first_ok_s": "46.0", "not_ready_span_s": "30.0",
            "launch_to_steady_s": "75.0", "failure_window_s": "50.0", "running_poll_bracket": "15.0"}
    check(dict((k, rec[k]["value_s"]) for k in want) == want, "recovery")
    check(rec["first_30s_without_failure"]["from_utc"] == iso(at(52)), "quiet period")
    check(refused(5, recovery_rows, [req(0, 1)], [], [], None), "no failure is refused")
    check(refused(2, main, ["--label", "x"]), "a bad label is refused")
    print("STEP self-test passed")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
