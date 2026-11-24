#!/usr/bin/env python3
"""ScholarChain closed-loop HTTP load generator (Phase 15, prep-interfaces section 7).

Owner: experiment-engineer. Run only by the human, through scripts/run-experiment.sh (kind
http-load). Python 3.9 or newer, standard library only.

  python3 load-tests/loadgen.py --manifest <manifest copy> --base-url <api_endpoint>
      --out-dir <raw run dir> --api-key-env SC_EXPERIMENT_API_KEY [--max-seconds N]
  python3 load-tests/loadgen.py --self-test        (no network, no files, no API key)

Model: each phase starts `concurrency` workers; a worker sends one request, waits for the answer,
sleeps parameters.think_time_ms, and repeats until the phase deadline. A phase with concurrency 0
sends nothing. A phase ends early only when the request bound is used up, or when its mix holds
only `query` and the LLM bound is used up. When the request bound is used up, sending ends, the cap
is recorded (cap_event), the remaining load phases are skipped (phases_not_run), and every
cooldown phase still runs for its full duration, bounded by --max-seconds. Only --max-seconds and a
signal skip a cooldown. No request is retried.

Targets come from random.Random("<seed>/<phase>/<worker>"), so each worker's sequence of targets is
a function of the manifest; how far each sequence gets depends on measured latency.

Bounds: resource_limits.max_requests and max_llm_calls (also parameters.max_requests and
max_llm_calls when present; the smaller wins). Every request, including the preflight, job polls,
and replays, counts toward max_requests. Every POST /v1/query, including an idempotent replay,
counts toward max_llm_calls.

Optional parameters (defaults): seed "scholarchain-p15", think_time_ms 0, request_timeout_seconds
30, query_replay false. With query_replay, each query is sent once more with the same
Idempotency-Key and recorded as route query-replay (error then holds "replayed=<header value>").
After a query answered 202 or 504 with a jobId, GET /v1/jobs/<id>/result is polled (at most
POLL_MAX times, POLL_SECONDS apart) and recorded as route query-result.

Output (the files must not exist; they are created once and never overwritten):
  requests.jsonl  one line per request: ts_start, ts_end (UTC ISO-8601, ms), phase, concurrency,
                  route, target, status (0 when no HTTP answer arrived), latency_ms, bytes, error
  phases.json     {"schema_version", "preflight", "stopped", "phases": [{name, concurrency,
                  start_utc, scheduled_end_utc, end_utc, requests, aborted}], "bounds", ...}

Hard timeout: socket operations use the remaining time of the request, and a watchdog shuts the
socket down WATCHDOG_GRACE seconds after the deadline. Connection setup (DNS, TCP, TLS) is bounded
by the socket timeout per operation.

The API key is read from the named environment variable and is never printed or written. Redirects
are not followed. Exit codes: 0 the run happened (any request outcome); 1 could not run; 2 usage.
"""

from __future__ import annotations

import argparse
import datetime as dt
import http.client
import json
import math
import os
import random
import signal
import socket
import ssl
import sys
import threading
import time
import uuid
from urllib.parse import quote, urlsplit

ROUTES = ("graph-node", "graph-neighbors", "evidence", "explain", "query")
SCHEMA_VERSION = "scholarchain.loadgen-phases/1"
MAX_CONCURRENCY = 100
MAX_PHASES = 20
MAX_REQUESTS_CEILING = 300000
MAX_LLM_CEILING = 20
MAX_BODY_BYTES = 2 * 1024 * 1024
WATCHDOG_GRACE = 1.0
POLL_MAX = 12
POLL_SECONDS = 2.5
MACOS_CA_FILE = "/etc/ssl/cert.pem"


class CannotRun(Exception):
    """The run could not start (exit 1). The message never holds a secret."""


# --- pure functions ---------------------------------------------------------------------------


def iso_utc(epoch):
    """Epoch seconds to UTC ISO-8601 with milliseconds, for example 2026-11-24T06:00:00.123Z."""
    t = dt.datetime.fromtimestamp(math.floor(epoch * 1000) / 1000.0, dt.timezone.utc)
    return t.strftime("%Y-%m-%dT%H:%M:%S.") + "%03dZ" % (t.microsecond // 1000)


def percentile(values, p):
    """Nearest-rank percentile (0 < p <= 100); None for no values."""
    if not values:
        return None
    if not 0 < p <= 100:
        raise ValueError("p must be in (0, 100]")
    s = sorted(values)
    return s[max(1, math.ceil(p / 100.0 * len(s))) - 1]


def eligible_mix(mix, llm_left):
    """The mix entries that may still be chosen: query only while LLM calls remain."""
    return [m for m in mix if m["route"] != "query" or llm_left > 0]


def choose(rng, mix):
    """Weighted choice of (route, id) with exactly two draws from rng."""
    total = float(sum(m["weight"] for m in mix))
    point = rng.random() * total
    pick = mix[-1]
    acc = 0.0
    for m in mix:
        acc += m["weight"]
        if point < acc:
            pick = m
            break
    ids = pick["ids"]
    return pick["route"], ids[min(int(rng.random() * len(ids)), len(ids) - 1)]


def request_of(route, target):
    """(method, path, JSON body or None) of one request."""
    t = quote(target, safe=":")
    if route == "graph-node":
        return "GET", "/v1/graph/nodes/" + t, None
    if route == "graph-neighbors":
        return "GET", "/v1/graph/nodes/" + t + "/neighbors", None
    if route == "evidence":
        return "GET", "/v1/evidence/" + t, None
    if route == "explain":
        return "GET", "/v1/explain/" + t, None
    if route == "query-result":
        return "GET", "/v1/jobs/" + t + "/result", None
    if route in ("query", "query-replay"):
        body = json.dumps({"question": target, "mode": "sync"}).encode("utf-8")
        return "POST", "/v1/query", body
    raise ValueError("unknown route")


def error_code(body):
    """The typed error code of an error body, or None. Never returns other body text."""
    try:
        code = json.loads(body.decode("utf-8"))["error"]["code"]
    except (ValueError, KeyError, TypeError, UnicodeDecodeError):
        return None
    if isinstance(code, str) and 0 < len(code) <= 64 and code.replace("_", "").isalnum():
        return code
    return None


def job_id_of(body):
    """The jobId of a query answer (top level or error.details), or None."""
    try:
        v = json.loads(body.decode("utf-8"))
    except (ValueError, UnicodeDecodeError):
        return None
    if not isinstance(v, dict):
        return None
    err = v.get("error") if isinstance(v.get("error"), dict) else {}
    details = err.get("details") if isinstance(err.get("details"), dict) else {}
    job = v.get("jobId") or details.get("jobId")
    return job if isinstance(job, str) and job.startswith("job-") and len(job) <= 128 else None


def _int(v, name, lo, hi):
    if isinstance(v, bool) or not isinstance(v, int) or not lo <= v <= hi:
        raise CannotRun("%s must be an integer from %d to %d" % (name, lo, hi))
    return v


def parse_plan(manifest):
    """Validate the http-load part of a manifest; returns the plan or raises CannotRun."""
    if not isinstance(manifest, dict) or manifest.get("kind") != "http-load":
        raise CannotRun("the manifest kind is not http-load")
    limits = manifest.get("resource_limits")
    params = manifest.get("parameters")
    if not isinstance(limits, dict) or not isinstance(params, dict):
        raise CannotRun("resource_limits and parameters are required")
    max_c = _int(limits.get("max_concurrency"), "max_concurrency", 1, MAX_CONCURRENCY)
    max_r = _int(limits.get("max_requests"), "max_requests", 0, MAX_REQUESTS_CEILING)
    max_l = _int(limits.get("max_llm_calls"), "max_llm_calls", 0, MAX_LLM_CEILING)
    if "max_requests" in params:
        max_r = min(max_r, _int(params["max_requests"], "parameters.max_requests", 0, MAX_REQUESTS_CEILING))
    if "max_llm_calls" in params:
        max_l = min(max_l, _int(params["max_llm_calls"], "parameters.max_llm_calls", 0, MAX_LLM_CEILING))
    phases = params.get("phases")
    if not isinstance(phases, list) or not 1 <= len(phases) <= MAX_PHASES:
        raise CannotRun("parameters.phases must be an array of 1 to %d phases" % MAX_PHASES)
    out = []
    names = set()
    for i, p in enumerate(phases):
        where = "phases[%d]" % i
        if not isinstance(p, dict):
            raise CannotRun(where + " must be an object")
        name = p.get("name")
        if not isinstance(name, str) or not name or len(name) > 64 or name in names:
            raise CannotRun(where + ".name must be a unique string of 1 to 64 characters")
        names.add(name)
        conc = _int(p.get("concurrency"), where + ".concurrency", 0, max_c)
        dur = _int(p.get("duration_seconds"), where + ".duration_seconds", 1, 14400)
        mix = p.get("mix", [])
        if not isinstance(mix, list) or (conc > 0 and not mix) or (conc == 0 and mix):
            raise CannotRun(where + ".mix must be non-empty, or empty when concurrency is 0")
        for j, m in enumerate(mix):
            w = "%s.mix[%d]" % (where, j)
            if not isinstance(m, dict) or m.get("route") not in ROUTES:
                raise CannotRun(w + ".route must be one of " + ", ".join(ROUTES))
            weight = m.get("weight")
            if isinstance(weight, bool) or not isinstance(weight, (int, float)) or not 0 < weight <= 1000:
                raise CannotRun(w + ".weight must be a number in (0, 1000]")
            ids = m.get("ids")
            if not isinstance(ids, list) or not 1 <= len(ids) <= 1000:
                raise CannotRun(w + ".ids must be an array of 1 to 1000 strings")
            for v in ids:
                if not isinstance(v, str) or not 1 <= len(v) <= 1000:
                    raise CannotRun(w + ".ids must hold strings of 1 to 1000 characters")
                if v.startswith("FILL-"):
                    raise CannotRun(w + ".ids still holds the placeholder " + v[:64])
        out.append({"name": name, "concurrency": conc, "duration_seconds": dur, "mix": mix})
    seed = params.get("seed", "scholarchain-p15")
    if not isinstance(seed, str) or not 1 <= len(seed) <= 64:
        raise CannotRun("parameters.seed must be a string of 1 to 64 characters")
    replay = params.get("query_replay", False)
    if not isinstance(replay, bool):
        raise CannotRun("parameters.query_replay must be a boolean")
    return {
        "phases": out,
        "max_requests": max_r,
        "max_llm_calls": max_l,
        "seed": seed,
        "think_seconds": _int(params.get("think_time_ms", 0), "think_time_ms", 0, 60000) / 1000.0,
        "timeout": _int(params.get("request_timeout_seconds", 30), "request_timeout_seconds", 1, 120),
        "query_replay": replay,
    }


def parse_base_url(url):
    """(host, port, path prefix) of an https base URL, or CannotRun."""
    u = urlsplit(url)
    if u.scheme != "https" or not u.hostname or u.username or u.query or u.fragment:
        raise CannotRun("--base-url must be a plain https URL")
    return u.hostname, u.port or 443, u.path.rstrip("/")


class Budget:
    """Thread-safe request and LLM-call bounds."""

    def __init__(self, max_requests, max_llm):
        self._lock = threading.Lock()
        self.requests_left = max_requests
        self.llm_left = max_llm

    def take(self, llm=False):
        """True when one more request (and, with llm, one more LLM call) is allowed."""
        with self._lock:
            if self.requests_left <= 0 or (llm and self.llm_left <= 0):
                return False
            self.requests_left -= 1
            if llm:
                self.llm_left -= 1
            return True


# --- transport --------------------------------------------------------------------------------


def tls_context():
    ctx = ssl.create_default_context()
    # A python.org build without installed certificates has an empty store; macOS ships this file.
    if ctx.cert_store_stats().get("x509_ca", 0) == 0 and os.path.isfile(MACOS_CA_FILE):
        ctx.load_verify_locations(cafile=MACOS_CA_FILE)
    return ctx


class Client:
    """One worker's keep-alive connection. deadline and sock are read by the watchdog."""

    def __init__(self, endpoint, key, ctx):
        self.host, self.port, self.prefix = endpoint
        self.key = key
        self.ctx = ctx
        self.conn = None
        self.deadline = None
        self.hard_stopped = False

    def close(self):
        conn, self.conn = self.conn, None
        if conn is not None:
            try:
                conn.close()
            except OSError:
                pass

    def hard_stop(self):
        """Called by the watchdog: unblock a socket operation past its deadline."""
        conn = self.conn
        sock = conn.sock if conn is not None else None
        if sock is not None:
            self.hard_stopped = True
            try:
                sock.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass

    def _remaining(self):
        left = self.deadline - time.monotonic()
        if left <= 0:
            raise socket.timeout("deadline")
        return left

    def _arm(self):
        left = self._remaining()
        if self.conn is not None and self.conn.sock is not None:
            self.conn.sock.settimeout(left)

    def send(self, method, path, body, headers, timeout, auth=True):
        """(status, body bytes, response headers, error or None). status 0: no HTTP answer."""
        self.deadline = time.monotonic() + timeout
        self.hard_stopped = False
        try:
            if self.conn is None:
                self.conn = http.client.HTTPSConnection(
                    self.host, self.port, timeout=timeout, context=self.ctx
                )
                self.conn.connect()
            self._arm()
            h = {"Accept": "application/json", "User-Agent": "scholarchain-loadgen/1"}
            if auth:
                h["X-Api-Key"] = self.key
            if body is not None:
                h["Content-Type"] = "application/json"
            h.update(headers)
            self.conn.request(method, self.prefix + path, body=body, headers=h)
            self._arm()
            resp = self.conn.getresponse()
            chunks = []
            size = 0
            while True:
                self._arm()
                chunk = resp.read1(65536)
                if not chunk:
                    break
                chunks.append(chunk)
                size += len(chunk)
                if size > MAX_BODY_BYTES:
                    self.close()
                    return resp.status, b"", resp.headers, "BodyTooLarge"
            if not resp.isclosed():
                resp.read()  # read1 alone does not mark a Content-Length body as finished
            if resp.will_close:
                self.close()
            return resp.status, b"".join(chunks), resp.headers, None
        except (OSError, http.client.HTTPException, ValueError, AttributeError) as e:
            self.close()
            late = time.monotonic() >= self.deadline
            if self.hard_stopped or late or isinstance(e, socket.timeout):
                return 0, b"", {}, "Timeout"
            return 0, b"", {}, type(e).__name__  # the class only: a message could echo input
        finally:
            self.deadline = None


# --- run --------------------------------------------------------------------------------------


class Run:
    def __init__(self, plan, endpoint, key, ctx, out_dir, max_seconds):
        self.plan = plan
        self.endpoint = endpoint
        self.key = key
        self.ctx = ctx
        self.out_dir = out_dir
        self.max_seconds = max_seconds
        self.budget = Budget(plan["max_requests"], plan["max_llm_calls"])
        self.stop = threading.Event()
        self.stop_reason = None
        self.clients = []
        self.lock = threading.Lock()
        self.out = None
        self.counts = {}
        self.worker_errors = []
        self.cap_event = None

    def request_stop(self, reason):
        if self.stop_reason is None:
            self.stop_reason = reason
        self.stop.set()

    def note_cap(self, phase_name):
        """Record once that max_requests is used up. Sending ends; cooldown phases still run."""
        with self.lock:
            if self.cap_event is None:
                self.cap_event = {"ts_utc": iso_utc(time.time()), "phase": phase_name,
                                  "bound": "max_requests", "value": self.plan["max_requests"]}

    def record(self, client, phase, route, target, extra_headers=None):
        """Send one request and write its line. Returns (status, body)."""
        method, path, body = request_of(route, target)
        t0 = time.time()
        m0 = time.monotonic()
        status, data, headers, err = client.send(
            method, path, body, extra_headers or {}, self.plan["timeout"]
        )
        ms = (time.monotonic() - m0) * 1000.0
        if err is None and not 200 <= status < 300:
            err = error_code(data) or "HTTP_%d" % status
        if route == "query-replay":
            replayed = str(headers.get("Idempotent-Replayed", "absent"))[:16]
            err = (err + " " if err else "") + "replayed=" + replayed
        line = {
            "ts_start": iso_utc(t0),
            "ts_end": iso_utc(t0 + ms / 1000.0),
            "phase": phase["name"],
            "concurrency": phase["concurrency"],
            "route": route,
            "target": target,
            "status": status,
            "latency_ms": round(ms, 3),
            "bytes": len(data),
            "error": err,
        }
        text = json.dumps(line, separators=(",", ":")) + "\n"
        with self.lock:
            self.out.write(text)
            self.counts[phase["name"]] = self.counts.get(phase["name"], 0) + 1
        return status, data

    def query(self, client, phase, question, deadline):
        key = "exp-" + uuid.uuid4().hex
        headers = {"Idempotency-Key": key}
        status, data = self.record(client, phase, "query", question, headers)
        job = job_id_of(data)
        if status in (202, 504) and job is not None:
            for _ in range(POLL_MAX):
                if self.stop.wait(POLL_SECONDS) or not self.budget.take():
                    break
                st, body = self.record(client, phase, "query-result", job)
                if st != 0 and not (st == 409 and error_code(body) == "JOB_NOT_COMPLETE"):
                    break
        if self.plan["query_replay"] and not self.stop.is_set() and self.budget.take(llm=True):
            self.record(client, phase, "query-replay", question, headers)

    def worker(self, phase, index, client, deadline):
        rng = random.Random("%s/%s/%d" % (self.plan["seed"], phase["name"], index))
        try:
            while not self.stop.is_set() and time.monotonic() < deadline:
                mix = eligible_mix(phase["mix"], self.budget.llm_left)
                if not mix:
                    return
                route, target = choose(rng, mix)
                if not self.budget.take(llm=(route == "query")):
                    if self.budget.requests_left <= 0:
                        self.note_cap(phase["name"])
                        return
                    continue  # another worker took the last LLM call; choose again
                if route == "query":
                    self.query(client, phase, target, deadline)
                else:
                    self.record(client, phase, route, target)
                pause = min(self.plan["think_seconds"], deadline - time.monotonic())
                if pause > 0 and self.stop.wait(pause):
                    return
        except Exception as e:  # a generator bug must be visible in phases.json, not hidden
            with self.lock:
                self.worker_errors.append("%s worker %d: %s" % (phase["name"], index, type(e).__name__))
        finally:
            client.close()

    def watchdog(self, done):
        while not done.wait(0.25):
            now = time.monotonic()
            for c in list(self.clients):
                d = c.deadline
                if d is not None and now > d + WATCHDOG_GRACE:
                    c.hard_stop()

    def run_phase(self, phase, end_all):
        start_wall = time.time()
        start = time.monotonic()
        deadline = min(start + phase["duration_seconds"], end_all)
        aborted = False
        if phase["concurrency"] == 0:
            while time.monotonic() < deadline and not self.stop.wait(min(1.0, max(0.0, deadline - time.monotonic()))):
                pass
        else:
            self.clients = [Client(self.endpoint, self.key, self.ctx) for _ in range(phase["concurrency"])]
            threads = []
            for i, c in enumerate(self.clients):
                t = threading.Thread(target=self.worker, args=(phase, i, c, deadline), daemon=True)
                threads.append(t)
                t.start()
            # In-flight requests finish within their own timeout; a query may poll and replay.
            limit = deadline + 3 * self.plan["timeout"] + POLL_MAX * (POLL_SECONDS + self.plan["timeout"])
            for t in threads:
                t.join(max(0.0, limit - time.monotonic()))
                aborted = aborted or t.is_alive()
        if deadline < start + phase["duration_seconds"] and time.monotonic() >= end_all:
            self.request_stop("max-seconds reached")
        with self.lock:
            n = self.counts.get(phase["name"], 0)
            capped = self.cap_event is not None and self.cap_event["phase"] == phase["name"]
        return {
            "cap_reached": capped,
            "name": phase["name"],
            "concurrency": phase["concurrency"],
            "start_utc": iso_utc(start_wall),
            "scheduled_end_utc": iso_utc(start_wall + phase["duration_seconds"]),
            "end_utc": iso_utc(time.time()),
            "requests": n,
            "aborted": aborted or capped or self.stop.is_set(),
        }

    def execute(self):
        req_path = os.path.join(self.out_dir, "requests.jsonl")
        phases_path = os.path.join(self.out_dir, "phases.json")
        if not os.path.isdir(self.out_dir):
            raise CannotRun("--out-dir does not exist")
        for p in (req_path, phases_path):
            if os.path.lexists(p):
                raise CannotRun("the output already exists (raw results are append-only): " + p)
        if not self.budget.take():
            raise CannotRun("max_requests leaves no request for the preflight")
        pre = Client(self.endpoint, self.key, self.ctx)
        t0 = time.time()
        status, _, _, err = pre.send("GET", "/healthz", None, {}, min(30, self.plan["timeout"]), auth=False)
        pre.close()
        preflight = {"ts_utc": iso_utc(t0), "route": "healthz", "status": status, "error": err}
        if status == 0:
            raise CannotRun("preflight GET /healthz got no HTTP answer: %s" % err)
        started = iso_utc(time.time())
        end_all = time.monotonic() + self.max_seconds if self.max_seconds else math.inf
        results = []
        skipped = []
        done = threading.Event()
        threading.Thread(target=self.watchdog, args=(done,), daemon=True).start()
        with open(req_path, "x", encoding="utf-8", buffering=1) as self.out:
            for phase in self.plan["phases"]:
                if phase["concurrency"] > 0 and self.budget.requests_left <= 0:
                    self.note_cap(phase["name"])
                    skipped.append(phase["name"])
                    continue  # a later cooldown still runs: the scale-in evidence needs it
                if self.stop.is_set():
                    skipped.append(phase["name"])
                    continue
                print("[loadgen] phase %s concurrency=%d start" % (phase["name"], phase["concurrency"]), flush=True)
                r = self.run_phase(phase, end_all)
                results.append(r)
                print("[loadgen] phase %s done requests=%d" % (phase["name"], r["requests"]), flush=True)
            done.set()
            with self.lock:
                self.out.flush()
        doc = {
            "schema_version": SCHEMA_VERSION,
            "start_utc": started,
            "end_utc": iso_utc(time.time()),
            "preflight": preflight,
            "stopped": self.stop_reason,
            "phases": results,
            "phases_not_run": skipped,
            "cap_event": self.cap_event,
            "worker_errors": self.worker_errors,
            "bounds": {
                "max_requests": self.plan["max_requests"],
                "max_llm_calls": self.plan["max_llm_calls"],
                "requests_left": self.budget.requests_left,
                "llm_calls_left": self.budget.llm_left,
            },
            "seed": self.plan["seed"],
            "think_time_ms": int(self.plan["think_seconds"] * 1000),
            "request_timeout_seconds": self.plan["timeout"],
            "python": sys.version.split()[0],
        }
        with open(phases_path, "x", encoding="utf-8") as f:
            json.dump(doc, f, indent=2, sort_keys=True)
            f.write("\n")


# --- self-test --------------------------------------------------------------------------------


def self_test():
    """Checks of the pure functions; no network, no files. Raises AssertionError on failure."""

    def check(cond, what):
        if not cond:
            raise AssertionError(what)

    def refuses(doc, what):
        try:
            parse_plan(doc)
        except CannotRun:
            return
        raise AssertionError("not refused: " + what)

    def doc(**over):
        params = {
            "phases": [
                {"name": "load", "concurrency": 2, "duration_seconds": 5,
                 "mix": [{"route": "graph-node", "weight": 3, "ids": ["a", "b"]},
                         {"route": "query", "weight": 1, "ids": ["q"]}]},
                {"name": "cool", "concurrency": 0, "duration_seconds": 5, "mix": []},
            ]
        }
        params.update(over)
        return {"kind": "http-load", "parameters": params,
                "resource_limits": {"max_concurrency": 2, "max_requests": 10, "max_llm_calls": 1}}

    check(percentile([], 50) is None, "empty percentile")
    check(percentile([5], 99) == 5, "single percentile")
    check(percentile(list(range(1, 101)), 50) == 50, "p50")
    check(percentile(list(range(1, 101)), 95) == 95, "p95")
    check(percentile([3, 1, 2], 99) == 3, "unsorted p99")
    check(iso_utc(0) == "1970-01-01T00:00:00.000Z", "iso epoch")
    check(iso_utc(1.5) == "1970-01-01T00:00:01.500Z", "iso ms")
    plan = parse_plan(doc())
    check(plan["max_requests"] == 10 and plan["max_llm_calls"] == 1, "bounds")
    check(plan["timeout"] == 30 and plan["think_seconds"] == 0, "defaults")
    check(parse_plan(doc(max_requests=4))["max_requests"] == 4, "smaller bound wins")
    mix = plan["phases"][0]["mix"]
    seq = [choose(random.Random("s/%d" % i), mix) for i in range(50)]
    check(seq == [choose(random.Random("s/%d" % i), mix) for i in range(50)], "deterministic choice")
    rng = random.Random("share")
    n = sum(1 for _ in range(4000) if choose(rng, mix)[0] == "graph-node")
    check(2800 < n < 3200, "weights are respected")
    check([m["route"] for m in eligible_mix(mix, 0)] == ["graph-node"], "no query without budget")
    check(len(eligible_mix(mix, 1)) == 2, "query with budget")
    check(request_of("graph-neighbors", "doi:1/2")[1] == "/v1/graph/nodes/doi:1%2F2/neighbors", "quoting")
    check(request_of("query", "x")[0] == "POST", "query method")
    check(error_code(b'{"error":{"code":"NOT_FOUND"}}') == "NOT_FOUND", "error code")
    check(error_code(b"x") is None and error_code(b'{"error":"a"}') is None, "no error code")
    check(job_id_of(b'{"error":{"details":{"jobId":"job-1"}}}') == "job-1", "job id in error")
    check(job_id_of(b'{"jobId":"job-2"}') == "job-2" and job_id_of(b"[]") is None, "job id")
    b = Budget(3, 1)
    check(b.take(llm=True) and not b.take(llm=True), "llm bound")
    check(b.take() and b.take() and not b.take(), "request bound")
    check(parse_base_url("https://h.example/")[0] == "h.example", "base url")
    for bad in ("http://h", "https://u:p@h", "https://h/?x=1", "h"):
        try:
            parse_base_url(bad)
        except CannotRun:
            continue
        raise AssertionError("base URL not refused")
    refuses({"kind": "query-load"}, "kind")
    d = doc()
    d["parameters"]["phases"][0]["concurrency"] = 3
    refuses(d, "concurrency over max_concurrency")
    d = doc()
    d["parameters"]["phases"][1]["name"] = "load"
    refuses(d, "duplicate phase name")
    d = doc()
    d["parameters"]["phases"][0]["mix"][0]["ids"] = ["FILL-EVIDENCE-ID-1"]
    refuses(d, "placeholder id")
    d = doc()
    d["parameters"]["phases"][0]["mix"][0]["route"] = "other"
    refuses(d, "unknown route")
    d = doc()
    d["resource_limits"]["max_llm_calls"] = 21
    refuses(d, "llm ceiling")
    d = doc()
    d["parameters"]["phases"][0]["duration_seconds"] = True
    refuses(d, "boolean duration")
    print("[loadgen] self-test passed")


# --- main -------------------------------------------------------------------------------------


def main(argv):
    ap = argparse.ArgumentParser(prog="loadgen.py", description="ScholarChain HTTP load generator")
    ap.add_argument("--self-test", action="store_true")
    ap.add_argument("--manifest")
    ap.add_argument("--base-url")
    ap.add_argument("--out-dir")
    ap.add_argument("--api-key-env")
    ap.add_argument("--max-seconds", type=int)
    a = ap.parse_args(argv)  # argparse exits 2 on a usage error
    if a.self_test:
        self_test()
        return 0
    if not (a.manifest and a.base_url and a.out_dir and a.api_key_env):
        print("loadgen: --manifest, --base-url, --out-dir and --api-key-env are required", file=sys.stderr)
        return 2
    if a.max_seconds is not None and a.max_seconds < 1:
        print("loadgen: --max-seconds must be at least 1", file=sys.stderr)
        return 2
    try:
        try:
            with open(a.manifest, encoding="utf-8") as f:
                manifest = json.load(f)
        except (OSError, ValueError) as e:
            raise CannotRun("the manifest cannot be read: " + type(e).__name__)
        plan = parse_plan(manifest)
        key = os.environ.get(a.api_key_env, "").strip()
        if not key or not key.isascii() or not key.isprintable():
            raise CannotRun("the environment variable named by --api-key-env is not set or not usable")
        run = Run(plan, parse_base_url(a.base_url), key, tls_context(), a.out_dir, a.max_seconds)
        for s in (signal.SIGINT, signal.SIGTERM):
            # A separate thread: Event.set inside a handler can deadlock with an Event.wait it interrupts.
            signal.signal(s, lambda num, frame: threading.Thread(
                target=run.request_stop, args=("signal %d" % num,), daemon=True).start())
        run.execute()
        return 0
    except CannotRun as e:
        print("loadgen: cannot run: %s" % e, file=sys.stderr)
        return 1
    except OSError as e:
        print("loadgen: cannot run: %s" % type(e).__name__, file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
