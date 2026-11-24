# Work order 37 report: experiment-engineer (saved by the orchestrator; findings condensed, draft text below the marker as returned)

STATUS: BLOCKED-ON (human derive.py run). Files created or modified: none. Run d-query-load-20261124t053839z-efed1b81a3dd; manifest sha256 73bf0e98...3515 matches raw copy and approval.

Findings: F1 derive.py scaling_rows counts the poll in an activity's own second as "before", so desired_before is wrong for both scale-ins and effect_s uses the next poll (WO 40). F2 the 60 s slack also applies after an earlier activity (WO 40). F3 the llm-latency ALL row mixes query POSTs and polls and counts four 409s as failed. F5 runs.csv git_sha is the runner commit. F7 SHA256SUMS lists the plain file, which is not in the directory. F8 the manifest's P15-R21 reason ("no evidence or query IDs") is not supported by the logs: the retry log lists q:854256d5b36cd8dea00849dafadcb2e4 and 7 evidence IDs; the first smoke log lists a query ID. Manifest not changed.
Refusals: (1) jq over ecs-services.jsonl, (2) jq over ecs-service-events.json (both verbatim in refusals.md row 45). Task counts for query and evidence PENDING derive.py.
Disclosed: one further query of ecs-services.jsonl for graph poll 188 after refusal 1.

Human commands after WO 40 is reviewed and committed: (1) `python3 -B experiments/scripts/derive.py --self-test`; (2) `shasum -a 256 ~/scholarchain-runs/phase-15/d-raw/requests.jsonl` (expect 019198abb0f683461afb9fd4aff02c7f31d0a278d6ea2da85ecec741f9867015); (3) `python3 -B experiments/scripts/derive.py` (machine idle; expect 22 CSVs, tables.md, two SVGs, "derived 1 run(s)"; runs.csv status partial, requests_recorded 186525, failed_polls 0; scaling-events.csv 6 rows graph only: 1->2, 2->3, not-scaled, 3->2, 2->1, not-scaled); (4) copy the draft: `sed '1,/^<!-- DRAFT START -->$/d' docs/agent-runs/phase-15/work-order-37-report.md > experiments/results/summary-draft.md`.

<!-- DRAFT START -->
# Phase 15 results summary

Status: DRAFT (P15-R12). The human reviews it and copies it to `summary.md`. `PENDING` means no recorded evidence yet. Tables and plots come from `experiments/scripts/derive.py`, which has not been run on the Experiment D data. Every run is listed, including failed and partial ones.

Short paths: `D/` = `experiments/d-query-load/raw/d-query-load-20261124t053839z-efed1b81a3dd/`; `P15/` = `docs/agent-runs/phase-15/`; `R/` = `~/scholarchain-runs/phase-15/` (outside Git).

## Scope and data scale

- Snapshot `crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13`; loaded and served graph run `run-038f46c4fec96549c8eff2ff2e90d2d7`.
- Bounded slice (44,564,216 bytes of DBLP XML plus small samples, `P15/work-order-26-report.md`), not full DBLP.
- Environment dev, us-east-2. The graph reader backend is `image-standin` (`P15/human-rulings.md`, second cycle): graph answers come from data in the image, not from Neptune.

### Clocks

| Series | Clock | Resolution |
|---|---|---|
| Requests, phases (`D/requests.jsonl.gz`, `D/phases.json`) | load-generator host | 1 ms |
| Task poll (`D/ecs-services.jsonl`) | load-generator host | whole seconds, 15 s interval |
| Scaling activities (`D/scaling-activities.json`) | AWS, written as -06:00, converted to UTC here | 1 ms |
| CloudWatch (`D/metrics/`) | AWS, period start | 60 s |

The offset between the host clock and AWS was not recorded, so host-to-AWS lags carry that unknown offset. All times below are UTC.

### Where the raw data is

Runner output is in `experiments/<id>/raw/<run-id>/` (append-only). D's request log is committed as `D/requests.jsonl.gz` (2,181,996 bytes, sha256 `c249a61a4961fa3ecb5c9756c507d957b7618ac2d3a8fa1f56155d7fe8234db6`, `D/SHA256SUMS`). The plain file (42,603,256 bytes, sha256 `019198abb0f683461afb9fd4aff02c7f31d0a278d6ea2da85ecec741f9867015`) is kept in `R/d-raw/requests.jsonl` and matches `D/run-record.json`. `D/SHA256SUMS` also lists the plain file, which is not in that directory. Pipeline records are in `releases/pipeline-runs/`; console logs are in `R/`.

## Gate mapping

| Gate item | State | Evidence |
|---|---|---|
| At least one scale-out and one scale-in | Shown for the graph service: 1 to 2 to 3, then 3 to 2 to 1 | `D/scaling-activities.json`, `D/ecs-services.jsonl` |
| Synchronized timestamps | UTC throughout and 60 s CloudWatch periods; two clocks, offset not recorded | Clocks, above |
| Raw data preserved | D committed with checksums | `D/`, commit dcccef4 |
| Costs and limits stated | Estimates only; Billing PENDING | Cost section |
| Failures reported | Yes | All runs, below |

## All runs

| Run | Status | Reason | Source |
|---|---|---|---|
| Smoke 6g (02:59:51Z) | check passed; answer partial | `PARTIALLY_SUPPORTED`, 1 of 5 claims verified | `P15/smoke-answer-deploy.json`, `P15/repair-log.md` OBS-1 |
| Store load 01 | FAILED | s3-vectors: 322 rejects, 0 of 6,039 loaded; Neptune and DynamoDB COMPLETE | `P15/load-01-task.log` |
| exp-a-hadoop-001 | FAILED | VALIDATION_ERROR, no task ran | `releases/pipeline-runs/dev-exp-a-hadoop-001.json`, `P15/exp-a-hadoop-001-output.txt` |
| S3 Vectors live probe (05:08Z) | passed | 2 of 2 tests on the fixed code | `R/20261124T050838Z-vector-probe.txt` |
| Smoke 9a (05:09:39Z) | FAILED (query, evidence) | 504, then ABSTAINED; reason not recorded | `R/20261124T050939Z-smoke.txt` |
| Smoke 9a retry (05:13:08Z) | FAILED (alarms, query, evidence) | ABSTAINED, `MALFORMED_MODEL_OUTPUT` | `R/20261124T051308Z-smoke.txt` |
| d-query-load-20261124t053839z-efed1b81a3dd | partial | 5 of 186,525 requests not 200 | `D/run-record.json` |
| A (002), E, F | PENDING | | |
| B, C | not run | deviations below | |

## Deployment and smoke facts (deploy 01)

- Image `1bcef4f798140df4b015bc344a7740c4dc831030`, digest `sha256:4c99116d76e72c652979f1504a7121e79817dbf4d9ecde4c558dd61cd98fafd9`, verified running on all three services at deploy; query revision 6, graph 1, evidence 1 (`releases/deployments/dev-20261124T025700Z-1bcef4f79814.json`).
- **0 of 3 smoke answers VERIFIED.**
  - 6g: 1 of 5 claims verified. The explain record gives verifier reasons (`P15/smoke-explain-deploy.json`, `P15/repair-log.md` OBS-1).
  - 9a: 504 after the 15,000 ms synchronous deadline; the job then returned ABSTAINED. The log does not record the abstention reason.
  - Retry: ABSTAINED, "The answer synthesis output failed validation (2 attempts; last: schema: $.claims[0].uncertainty: longer than 300)".
  - Three answers support no rate estimate.
- **Evidence service scaling pair, separate from D.** 1 to 2 at 02:58:32Z and 2 to 1 at 03:19:07Z, both Successful, triggered by the CPU target-tracking alarms (`P15/evidence-scaling-activities-01.json`). The human records it as startup-driven. The file shows that the CPU policy triggered both; that startup caused the CPU is an inference. It is not a load result.

## Experiment A: Hadoop and Spark baseline

- Question: does the pipeline run on EMR at minimum capacity, and do outputs match the local run where inputs match?
- Setup: `experiments/manifests/a-emr-baseline.json`; 1 primary and 1 core m7g.xlarge per cluster, two transient clusters, a local entity-resolution step between them that uses recorded adjudications (N2, no LLM call). Per run: cap 2.00 USD, maximum runtime 3000 s, idle termination 600 s, step timeout 2340 s.
- **Attempt 1, exp-a-hadoop-001: FAILED.** emr-spark-8.0.0, 04:32:09Z to 05:04:21Z. Cluster j-0357223HXCSFXNR9LF4 ended TERMINATED_WITH_ERRORS, step CANCELLED, no output, run ID unknown (`releases/pipeline-runs/dev-exp-a-hadoop-001.json`). EMR's reason: "The security group sg-0796ef377ab567239 for the master instance i-05f44874bf516bb65 does not have any egress rule" (`P15/exp-a-hadoop-001-output.txt`, lines 176-177). Later smoke logs show one EMR-created VPC endpoint left over, billed hourly (`R/20261124T051308Z-smoke.txt`).
- Ruling P15-R19: the security-group egress fix goes into the second deploy cycle; the retry is labelled exp-a-hadoop-002; 001 stays as a failed attempt.
- Results: PENDING (002 and Spark).
- Policy (N7): A uses er-v4; the loaded and served run used er-v3, which current code cannot reproduce. The Hadoop stage is compared on record counts and counters. The Spark stage is reported as a different-policy run; a differing hash is labelled a policy difference, which shows neither a cause nor a determinism result.
- Fallback rule (emr-7.x, bound 1.46): unchanged; only if the remaining allowance covers it. Not used for 001: P15-R19 rules it out for a network cause.
- Cost: 001 about 0.25 USD, **estimate** (P15-R20). 002 and Spark approved at 2.00 USD cap each. Actual PENDING.

## Experiment B: EMR burst (not run; deviation)

P15-R1 allows B only if everything else is done by Tuesday 08:00, and the bounded corpus is too small to trigger managed scaling meaningfully within the budget. No EMR scale-out or scale-in is shown. Elasticity evidence is Experiment D. The final decision is the human's: PENDING.

## Experiment C: embedding backlog (justified deviation)

Cut by P15-R1. No SQS consumer exists (Phase 14 ruling D-worker); embeddings are produced offline with a cache, so there is no runtime embedding backlog. Queue depth, worker count, drain time, and dead-letter count were not measured.

## Store load and S3 Vectors

Load 01 (`P15/load-01-task.log`): Neptune 129,068 of 129,068 COMPLETE (257,590 ms); DynamoDB 184,161 of 184,161 COMPLETE (2,345,680 ms); s3-vectors 0 loaded of 6,039, 322 rejected, FAILED. The log holds no reject reason. The cause is INFERRED: an empty filterable metadata list (`P15/work-order-32-report.md`). Fix in commit 95a4aca. The live probe on the fixed code passed 2 of 2 tests; that shows the new form is accepted, and does not prove the cause. Rerun of the load: PENDING. Track 2 (AWS read path): PENDING.

## Experiment D: query load and elasticity

### Question and setup

Does the graph service scale out and in under target tracking (CPU 50%, min 1, max 3), and how do latency, throughput, and errors change at 1, 10, 25, and 50 clients? Closed loop, 125 ms think time, seed p15-d-001, 360 s per level, 2400 s cooldown, at most 6 full queries (`D/manifest.json`). Runner commit efed1b81a3dd9fe12ac51b8cf70af377a6aba452. The run record does not state the image; the last recorded deployment is image 1bcef4f (above). 100 clients: not run; decision PENDING.

**Deviation (P15-R21), verbatim from the manifest:** "Deviation (P15-R21): no evidence or explain request is sent, because two pre-D smoke answers ABSTAINED and gave no evidence or query IDs; evidence-service scaling under load is NOT tested in D." The manifest notes repeat this reason.

Correction to that reason: the retry's smoke log shows an abstained answer that does list query ID `q:854256d5b36cd8dea00849dafadcb2e4` and 7 evidence IDs, and the first smoke log shows a query ID in its 504 body (`R/20261124T051308Z-smoke.txt`, `R/20261124T050939Z-smoke.txt`). Whether those IDs resolved was not tested. The deviation stands as approved; its stated reason is not fully supported by the logs.

### Run status: partial, one reason

5 of 186,525 requests did not answer 200 (200: 186,520; 409: 4; 504: 1). Every other condition passed: load generator exit 0, 7 of 7 phases, 269 polls with 0 failed, 0 failed collection reads, 0 unconfirmed actions, no bound exceeded, no deadline stop (`D/run-record.json`). No request cap, worker error, or aborted phase (`D/phases.json`).

### Requests per phase

| Phase | Clients | Window (UTC) | Requests | graph-node / graph-neighbors | Non-200 |
|---|---|---|---|---|---|
| llm-latency | 1 | 05:38:40.164 to 05:39:44.089 | 11 (6 query, 5 job polls) | none | 1 x 504, 4 x 409 |
| warmup | 1 | 05:39:44.090 to 05:41:44.103 | 762 | 365 / 397 | 0 |
| c1 | 1 | 05:41:44.104 to 05:47:44.125 | 2,259 | 1,093 / 1,166 | 0 |
| c10 | 10 | 05:47:44.126 to 05:53:44.144 | 22,935 | 11,548 / 11,387 | 0 |
| c25 | 25 | 05:53:44.144 to 05:59:44.151 | 56,262 | 28,188 / 28,074 | 0 |
| c50 | 50 | 05:59:44.151 to 06:05:44.256 | 104,296 | 51,967 / 52,329 | 0 |
| cooldown | 0 | 06:05:44.257 to 06:45:44.268 | 0 | none | 0 |

Sources: `D/phases.json`, `D/requests.jsonl.gz`. Throughput per phase: PENDING derive.py.

- **The 504:** `POST /v1/query`, llm-latency, 05:38:40.246 to 05:38:55.362, 15,116.494 ms, `DEADLINE_EXCEEDED`. In `QueryService.scala` (waitFor), the synchronous wait ended before the job did and the job continues; the load generator then polls the result.
- **The four 409s:** `GET /v1/jobs/job-a862917ac268e4aa569d5dbf500544cc/result` at 05:38:57.869, 05:39:00.462, 05:39:03.040, and 05:39:05.618, `JOB_NOT_COMPLETE`. In `QueryService.finished`, the job is neither succeeded nor failed yet. The fifth poll (05:39:08.181) returned 200. They are poll answers for the one slow job; derive.py counts them as failed requests.
- HTTP 200 on a query does not mean ANSWERED or verified; the request log does not hold the answer status.
- The six full queries: one of the coauthor question, one k-core, and four of the publication-count question (seeded choice).

### Latency

Client p50, p95, p99 per phase: PENDING derive.py (human run). The llm-latency "ALL" row mixes query POSTs and job polls; use the `query` route row.

Server side, API Gateway stage Latency in ms, per 60 s period (all routes; ranges over the full minutes of each level; `D/metrics/18`, `19`, `20`):

| Level (full minutes) | p50 | p95 | p99 |
|---|---|---|---|
| c1 (05:42 to 05:46) | 4.74 to 4.83 | 9.48 to 12.06 | 16.72 to 34.49 |
| c10 (05:48 to 05:52) | 2.96 to 3.83 | 9.58 to 12.39 | 15.57 to 43.49 |
| c25 (05:54 to 05:58) | 3.04 to 4.15 | 13.97 to 28.00 | 23.58 to 40.26 |
| c50 (06:00 to 06:04) | 7.21 to 9.27 | 51.66 to 132.89 | 71.74 to 337.50 |

These are minute values, not phase percentiles. Minute 06:04 (p95 132.89, p99 337.50) is the one in which the third task began to run. Partial minute 06:05 has p95 175.29 and p99 327.76. The cause of the rise is not established. All c50 requests answered 200. The graph route p95 series (`D/metrics/21`) has no data points; the cause is not known.

### Scaling (graph service)

| Event | Activity start | Activity end | First poll with the new running count | Activity start to that poll |
|---|---|---|---|---|
| 1 to 2 | 05:59:47.258 | 06:00:52.261 | 06:00:24 (ended 06:00:26) | 37 to 39 s |
| 2 to 3 | 06:03:47.274 | 06:04:21.006 | 06:04:24 (ended 06:04:26) | 37 to 39 s |
| not scaled | 06:04:47.202 | none | Failed, AlreadyAtMaxCapacity (max 3) | |
| 3 to 2 | 06:23:24.142 | 06:23:58.919 | 06:23:24 (ended 06:23:25) | within about 1 s |
| 2 to 1 | 06:25:24.106 | 06:25:59.071 | 06:25:24 (ended 06:25:25) | within about 1 s |
| not scaled | 06:26:24.084 | none | Successful, AlreadyAtDesiredCapacity | |

Sources: `D/scaling-activities.json`, `D/ecs-services.jsonl`. Poll times are whole seconds, so each lag is bounded by one poll plus the unknown clock offset. The first scale-out showed desired 2, running 1, pending 1 at 05:59:54, and the second desired 3, running 2, pending 1 at 06:03:54. On scale-in, running drops as soon as ECS stops counting the task. `scaling-events.csv`: PENDING derive.py after the desired_before and effect_s fix.

- Activities before the window (6, not D): query 05:32:59Z (AlreadyAtDesiredCapacity) and 02:58:59Z (Failed, AlreadyAtMinCapacity), both on 2026-11-23; graph 03:13:24Z (AlreadyAtDesiredCapacity); evidence 02:58:32Z, 03:18:07Z (not scaled), 03:19:07Z on 2026-11-24. No query or evidence activity in D's window.
- The service scaled to its maximum of 3 and back to 1.

Graph CPUUtilization Average, percent, per 60 s period (`D/metrics/06`):

| Minute | Avg | Minute | Avg | Minute | Avg |
|---|---|---|---|---|---|
| 05:53 | 34.47 | 05:58 | 54.43 | 06:03 | 98.22 |
| 05:54 | 54.39 | 05:59 | 67.75 | 06:04 | 59.39 |
| 05:55 | 53.07 | 06:00 | 81.84 | 06:05 | 68.90 |
| 05:56 | 52.82 | 06:01 | 98.41 | 06:06 | 33.05 |
| 05:57 | 49.72 | 06:02 | 98.92 | 06:07 | 0.45 |

Minutes 06:20 to 06:26 are 0.42 to 0.50. Load ran at c50 from 05:59:44 to 06:05:44.

**First scale-out: interpretation, not proof.** The activity started 3.1 s after c50 began. The minutes complete by then are all c25: 54.39, 53.07, 52.82, 49.72, 54.43, four of them above the 50% target. Minute 05:59 (67.75) was still open and includes c50. This is consistent with c25 driving the first scale-out. The alarm history was not collected, so which data points fired it is not recorded. The second scale-out (06:03:47) follows c50 minutes of 81.84 to 98.92.

### Other measurements

- **Query and evidence task counts over the run:** PENDING derive.py (`task-counts.csv`). Poll 1 (05:38:39) shows both at 1 running. No query or evidence scaling activity in the window.
- Query service CPU Average 12.50 at 05:39, otherwise at most 4.23 (05:38); evidence CPU Average at most 1.16 (`D/metrics/01`, `12`). The evidence service got no D request.
- **Neptune was not the graph path.** OpenCypherRequestsPerSec is 0.0 in every period and the queue is 0.0 (`D/metrics/27`, `28`). Its CPU Average, 12.65 to 15.48 (`D/metrics/25`), must not be read as graph load. Neptune query latency is not published.
- API Gateway 4xx by period: 1 at 05:38 and 3 at 05:39; 5xx: 1 at 05:38; all other periods 0 (`D/metrics/23`, `24`). No 429. The highest minute is 18,110 requests at 06:03 (`D/metrics/22`).
- Metrics without data, 3: graph route p95 (21, cause not known) and DynamoDB ReadThrottleEvents and WriteThrottleEvents (29, 30; the manifest notes say these have no points when nothing is throttled).
- Task counts come only from the 15 s poll. SampleCount is not used as a task count; the comparison is PENDING (`task-count-check.csv`).
- **Alarms before D:** the 05:13Z smoke shows `scholarchain-dev-api-latency-p95` ALARM and the other nine smoke alarms OK (target-tracking alarms excluded); the 05:09Z smoke shows all ten OK. The state at 05:38Z is not recorded. The human reported the alarm before D.
- Not available: SQS backlog, Neptune query latency, S3 Vectors CloudWatch latency, server-side LLM latency metric, Container Insights task count.

### Cost and limits of D

- Estimate only: 0.50 USD in the manifest, cap 1.00. Extra graph tasks ran about 44 task-minutes (from the polls), about 0.02 USD at the ledger's 0.027 per task-hour (**estimate**). Actual PENDING (Billing).
- Limits: one client host (network and client CPU are in every client latency), closed loop, single run, 300 rps throttle on the graph route, graph maximum 3 tasks, graph reads only from the image stand-in, six identifiers, no evidence or explain load.

### Derivation notes

- derive.py's first-scale-out detection uses the first minute above 50% (05:54) even though 05:57 was below.
- llm-latency error_rate counts the four job polls.
- `runs.csv` git_sha is the runner commit, not the image.

## Experiment E: retrieval modes

PENDING. Setup: `experiments/manifests/e-retrieval-modes.json`; ten fixed questions, graph-only, S3-Vectors-only, fused; no LLM and no Voyage call; local tool on `image-standin` only, so E does not query Neptune or Amazon S3 Vectors. The query vector is the subject's own stored profile, so `units_beyond_self` is the meaningful number. Fixed order, one run (cache effects). Priority (P15-R15): E is cut first if time runs out.

## Experiment F: failure and recovery

PENDING. Setup: `experiments/manifests/f-failure-recovery.json`; one human-run stop-task under load, no client retries, an idempotent replay. A fresh smoke query before F (P15-R13): PENDING. Limits: one event, no dead-letter path.

## LLM calls

Used so far: 3 smokes (6g, 9a, retry; P15-R21) plus 6 in D (`D/run-record.json`, `llm` 6) = **9 of 20** full queries. Idempotent replays in the smokes returned the stored result and are not counted. A query can make more than one model call (the retry shows 2 synthesis attempts), and the number of model calls is not recorded.

## Accepted security and operations deviations (P15-R9, P15-R13)

| Accepted item | Why it exists | Hardening that would fix it |
|---|---|---|
| Neptune SG egress TCP 443 to the S3 prefix list | The bulk loader reads load files from S3; the group had no egress. The need is inferred, not documented | Confirm the need from a load attempt and VPC flow logs, then remove the rule after the load or restrict S3 access with a bucket-scoped gateway-endpoint policy |
| graph and evidence share the query task role and security group | Deadline; the readers keep the query role's write actions | One role per service: graph read-only (Neptune, S3 Vectors, semantic context); evidence GetItem on query-records only; query keeps the writes. One SG per service; no Neptune egress for evidence |
| trivy AWS-0104 (unrestricted egress) on the shared SG | HTTPS to AWS APIs and the model APIs through NAT | Readers need no model APIs: restrict their egress to interface and gateway endpoints or prefix lists |
| Evidence and explain records expire after 3600 s (P15-R13) | `job-ttl-seconds` kept at 3600 | A separate, longer evidence TTL |
| EMR primary and core egress, all TCP to the S3 prefix list (human decision, step 1b) | AWS documents it as the minimum for the core group; the primary matches it by choice (`P15/work-order-35b-report.md`). The prefix list covers every S3 bucket in the Region | Narrow to 443 after a cluster run shows it is enough; a bucket-scoped gateway-endpoint policy |
| EMR 10-minute idle termination may not work (human decision, step 1b) | AWS: the metrics collector must reach a public API endpoint; the nodes have no internet egress. Remaining limits: auto-terminate after the last step, 2340 s step timeout, 3000 s script cutoff (needs the human's machine awake) | A private path to that API, or scoped egress, and a server-side runtime limit |

## Cost, limitations, reproduction

- Allowance 8 USD AWS (P15-R20, raised from 6) and 1 USD external (P15-R7). Spend is an **estimate until Billing**: the ledger carries 2.48 USD cumulative (`P15/cost-ledger.md`), hadoop-001 about 0.25 (estimate). Any overrun is reported as it is. `cost.csv`: PENDING.
- Limitations: bounded slice, one environment, one client host, single runs. Missing data: `missing.csv`, PENDING.
- Reproduce (standard library, no network): `python3 -B experiments/scripts/derive.py`. Once A has run, add `--emr-hadoop <dir> --emr-spark <dir>` (those directories and the local comparison inputs are not in Git).
