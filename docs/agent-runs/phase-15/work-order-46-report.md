# Work order 46 report: experiment-engineer (saved by the orchestrator; findings condensed, draft below the marker as returned except the edits listed here)

STATUS: BLOCKED-ON (human: E, derive.py). Files created or modified: none. No refusal. Disclosed: batched calls, several longer pipes than the order allowed, one exploratory print of about 80 log lines, one 39 KB slice cut off by the harness, one `Read` and one `jq` on target run summaries of a shape refused earlier to other agents (rows 7, 15; not refused here).
Findings: F1 871 x 500 then mostly 503 with 7.5 s of mixing; 3,897 of the 503s are NOT_READY from the replacement task, 6 are API Gateway. F2 only graph routes failed. F3 outage 183.5 s. F4 loadgen "llm 2" is one query plus one replay: 12 or 13 of 20. F5 an unplanned graph scale-out 1 to 2 at 10:12:47.285Z, no scale-in recorded by 10:23:21Z. F6 readers are image-standin, so F does not exercise Neptune. F7 neptune:// URIs are no proof of a Neptune read. A1 every scholarchain.* counter of hadoop-002 equals the local run run-725dd1e5 by reading. A2 the ledger had no rows for Spark, smoke 03 and F (added after this report). A3 the refused Spark starts (repair-log E-7, read by the orchestrator: both execute starts 08:51:08Z and 08:51:45Z, dirty tree).
Claims resting only on a human message: deploy 03 startup line; the stopped task's group check; Neptune start time and Billing -0.00; the startup-driven note on the evidence pair; the pre-D alarm state; R19 and R20 text; no image change between deploy 01 and D (inferred).
Edits by the orchestrator: the refused-starts row (both logs read), the smoke 03 row notes the 504, the LLM limit's unit (full queries across D and E, prompt.md line 75), and the F design sentence about image 8ba39db.

<!-- DRAFT START -->
# Phase 15 results summary

Status: DRAFT (P15-R12). The human reviews it and copies it to `summary.md`. `PENDING` means no recorded evidence yet. Tables and plots come from `experiments/scripts/derive.py`, which has not been run on this data. Figures here were read or counted directly from the named files. Every run is listed, including failed and partial ones.

Short paths: `D/` = `experiments/d-query-load/raw/d-query-load-20261124t053839z-efed1b81a3dd/`; `F/` = `experiments/f-failure-recovery/raw/f-failure-recovery-20261124t100254z-29f2de7b2c5e/`; `P15/` = `docs/agent-runs/phase-15/`; `R/` = `~/scholarchain-runs/phase-15/` (outside Git); `PR/` = `releases/pipeline-runs/`; `LR/` = `releases/load-runs/`; `DEP/` = `releases/deployments/`.

## Scope and clocks

- Snapshot `crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13`. Loaded and served graph run: `run-038f46c4fec96549c8eff2ff2e90d2d7`.
- Bounded slice (44,564,216 bytes of DBLP XML plus small samples, `experiments/manifests/a-emr-baseline.json`), not full DBLP. Environment dev, us-east-2.
- The graph and evidence readers use `image-standin` in every deployment; only the query service moved to `aws` in deploy 03 (`infra/terraform/environments/dev.tfvars`). **D and F graph-route results are therefore not Neptune results.**
- Times are UTC. Requests and phases: load-generator host, 1 ms. Task poll: same host, whole seconds, every 15 s. Scaling activities and ECS events: AWS, 1 ms (files use -06:00). CloudWatch: AWS, 60 s periods. The host-to-AWS offset was not recorded, so any host-to-AWS interval carries it.

## Gate mapping

| Gate item | State | Evidence |
|---|---|---|
| At least one scale-out and one scale-in | Shown for the graph service in D: 1 to 2 to 3, then 3 to 2 to 1 | `D/scaling-activities.json`, `D/ecs-services.jsonl` |
| Synchronized timestamps | UTC throughout; two clocks, offset not recorded | above |
| Raw data preserved | Met with a caveat: D (gzipped, checksummed) and F are committed. The phase 15 copy under evidence/ is pending collect-evidence. The logs in R/, target/ and ~/scholarchain-exp-a are outside Git. The two CloudWatch metrics in the A manifest were not collected | commits dcccef4, 47fd2fc |
| Failure and recovery | One outage and recovery shown for the graph service; not a failover | F, below |
| EMR baseline | Hadoop 002 and Spark 001 proven; 001 failed | `PR/` |
| Vector retrieval at runtime | One semantic item, consistent with a self-match, in smoke 03; no verified claim cites it | `P15/smoke-explain-03.json` |
| Costs and limits stated | Estimates only; Billing PENDING | Cost section |
| Failures reported | Yes | All runs; Failures list |
| Scaling rule: EMR | Not shown: fixed 1 primary and 1 core; B not run (deviation) | Experiment B |
| Scaling rule: embedding workers | Not shown (deviation C): no SQS consumer | Experiment C |
| Scaling rule: graph retriever | CPU target tracking shown (task counts, CPU); p95 is API-wide only, the graph-route p95 series is empty | Experiment D |
| Scaling rule: vector retriever | Not shown: no separate service; query latency not measured | Experiment D, Other |
| Scaling rule: rank and synthesis | Not shown: query service stayed at 1 task in F; D counts PENDING; server-side LLM latency not measured | `F/ecs-services.jsonl` |
| Scaling rule: DynamoDB | Throttles: no data points; consumed capacity not collected | `D/metrics/29`, `30` |
| Scaling rule: Step Functions and SQS retry, dead-letter | Not shown (deviation C); no execution state, retry or dead-letter count | Experiment C |

## All runs

| Run | Status | Result or reason | Source |
|---|---|---|---|
| check-01 | FAILED | schema-validation; check-02 passed | `P15/check-01-output.txt`, `P15/repair-log.md` C-1 |
| check-06 | passed | 1,990 passed, 0 failed, 1 skipped | `P15/check-06-output.txt` |
| Smoke 6g (02:59:51Z) | smoke step passed | PARTIALLY_SUPPORTED, 1 of 5 claims verified | `P15/smoke-explain-deploy.json` |
| Store load 01 | FAILED | s3-vectors 322 rejects, 0 of 6,039; other two COMPLETE | `P15/load-01-task.log` |
| exp-a-hadoop-001 | FAILED | VALIDATION_ERROR, no step ran | `PR/dev-exp-a-hadoop-001.json` |
| S3 Vectors live probe (05:08Z) | passed | 2 of 2 | `R/20261124T050838Z-vector-probe.txt` |
| Smoke 9a (05:09:39Z) | FAILED | 504, then ABSTAINED, reason unrecorded | `R/20261124T050939Z-smoke.txt` |
| Smoke retry (05:13:08Z) | FAILED | ABSTAINED, MALFORMED_MODEL_OUTPUT | `R/20261124T051308Z-smoke.txt` |
| d-query-load-20261124t053839z-efed1b81a3dd | partial | 5 of 186,525 requests not 200 | `D/run-record.json` |
| Smoke 02 (08:01:57Z) | FAILED (query) | ABSTAINED, ALL_CLAIMS_FAILED, 0 of 3 | `P15/smoke-explain-02.json`, `R/20261124T080157Z-smoke.txt` |
| Store load rerun (08:05:11Z) | COMPLETE | all three stores | `LR/dev-run-038f...json` |
| Verifications (08:18Z, 08:21Z) | VERIFIED, VERIFIED | second: 17 checks listed, all ok | `LR/...verify-20261124T081823Z.json`, `...T082112Z.json` |
| Loaded-run live suite (08:20Z) | passed | 2 of 2 | `R/20261124T082041Z-loaded-run-live-suite.txt` |
| exp-a-hadoop-002 | proven | J01 to J07 | `PR/dev-exp-a-hadoop-002.json` |
| ER export (08:48Z) | exit 0 | 102,900 and 2,505 decisions | `R/20261124T084814Z-exp-a-er.txt` |
| Spark execute starts 08:51:08Z and 08:51:45Z | refused, exit 4 | dirty tree, before any AWS call. Of three dry runs, 08:50:23Z and 08:52:25Z failed the budget step (2 ledger lines mention the spend variable, 1 matches its form; exactly one is required) and 08:53:17Z passed | `R/*exp-a-spark-001.txt`, `P15/repair-log.md` E-7 |
| exp-a-spark-001 | proven | run-385436a37a11a715761d802b20c3f01d | `PR/dev-exp-a-spark-001.json` |
| Smoke 03 (09:56:53Z) | smoke=full passed | PARTIALLY_SUPPORTED, 1 of 8 claims verified; the POST returned 504, the answer came from the first job poll | `R/20261124T095653Z-smoke.txt`, `P15/smoke-explain-03.json` |
| f-failure-recovery-20261124t100254z-29f2de7b2c5e | partial | 4,777 of 21,440 requests not 200, 4,774 of them in the induced outage | `F/run-record.json` |
| E | PENDING (or cut) | | |
| B, C | not run | deviations below | |

## Deployments and images

| Deploy | Commit (image tag) | Digest, verified running | Task revisions (query, graph, evidence) | Plan add/change/destroy | Source |
|---|---|---|---|---|---|
| 01, 02:57:00Z | 1bcef4f7 | sha256:4c99116d... | 6, 1, 1 | 25/3/1 | `DEP/dev-20261124T025700Z-1bcef4f79814.json`, `P15/plan-summary-01.txt` |
| 02, 08:01:14Z | 28185d37 | sha256:dbf32b7e... | 7, 2, 2 | 12/3/3 | `DEP/dev-20261124T080114Z-28185d37c89b.json`, `P15/plan-summary-02.txt` |
| 03, 09:52:37Z | 8ba39db9 | sha256:57c44467... | 8, 3, 3 | 3/3/3 | `DEP/dev-20261124T095237Z-8ba39db96a7c.json`, `P15/plan-summary-03.txt` |

Each plan summary shows 0 stateful deletes and no IAM change. From 28185d3 to 8ba39db, `git diff --stat` over modules, project, build.sbt, prompts and dev.tfvars shows only dev.tfvars.

## Experiment A: Hadoop and Spark baseline on EMR

Setup: `experiments/manifests/a-emr-baseline.json`; emr-spark-8.0.0, 1 primary and 1 core m7g.xlarge per cluster, two transient clusters, local entity resolution between them with recorded adjudications (no LLM call). Cap 2.00 USD per run, maximum runtime 3000 s, idle 600 s, step timeout 2340 s.

**Attempt 1, exp-a-hadoop-001: FAILED.** 04:32:09Z to 05:04:21Z; cluster j-0357223HXCSFXNR9LF4 ended TERMINATED_WITH_ERRORS, step CANCELLED. EMR's reason: the security group of the master instance "does not have any egress rule" (`P15/exp-a-hadoop-001-output.txt` 176-177). Fixed in cycle 2 (P15-R19). The emr-7.x fallback was not used, because the cause was the network.

**exp-a-hadoop-002: proven.**

| Fact | Value |
|---|---|
| Script window | 08:25:47Z to 08:44:50Z (1,143 s) |
| Step timeline in the console log | 08:29:53.258Z to 08:43:01.371Z (788.1 s) |
| Cluster, step, run | j-00669301O8IPXHD4P6OM (TERMINATED), s-01547751A8CBFMFF39WV (COMPLETED), run-0a8c9d7d27edc29d44b2ac28e6a78691 |
| inputs_sha256 | 4a4bc344d905cc4869beec010682c8e09cd0f44c18c1e8a9b5bf528d75cd4a30 |
| Jar sha256 | 577ccb42d5881e43ccae41dce568629e2d04e07f9b150b36595f0bf27763b54b |
| Build commit / runner HEAD | 28185d37 (clean) / 87057e6e |
| carry-over-1 | PROVEN: a Hadoop job jar ran J01 to J07 on emr-spark-8.0.0 (applications Spark, s3a) |
| carry-over-2 | OBSERVED: the run succeeded with user-classpath-first=false |

Sources: `PR/dev-exp-a-hadoop-002.json`, `R/20261124T082547Z-exp-a-hadoop-002.txt`.

`manifest_commit_matches=false` because the jar was built at 28185d37 and HEAD was a later commit. `git diff --stat 28185d3 11b9812` shows no change under modules, project or build.sbt, so the module source was the same.

| Job | Maps / reduces | Seconds | Shuffle bytes | Input records | Accepted | Rejected |
|---|---|---|---|---|---|---|
| J01 dblp-extract | 1 / 4 | 56 | 5,056,415 | 85,636 | 5,417 | 1 |
| J02 source-normalize | 5 / 4 | 59 | 25,470 | 12 | 12 | 0 |
| J03 identifier-extract | 8 / 4 | 69 | 7,510,714 | 33,951 | 33,931 | 0 |
| J04 blocking | 7 / 8 | 101 | 32,739,484 | 5,425 | 15,381 | 0 |
| J05 candidate-features | 8 / 8 | 117 | 11,790,936 | 15,381 | 105,405 | 0 |
| J06 team-expansion | 7 / 8 | 96 | 5,133,747 | 5,425 | 70,679 | 0 |
| J07 export | 64 / 4 | 279 | 24,821,897 | 241,321 | 235,908 | 0 |

Seconds are gaps between S3 success markers, so they include submission (`evidence.sources` in the record). Accepted is the pipeline counter ACCEPTED_RECORDS, and it counts job outputs in J04 to J06. Other non-zero pipeline counters (selected): J01 80,218 out of scope; J03 20 duplicates (same-record duplicates collapsed, which explain 33,951 in and 33,931 accepted) and 105 conflicts; J05 73,285 duplicate pair observations and outcome OUT_OF_SCOPE 12 (same-entity pairs skipped); J06 44,844 emitted pairs; J07 DUPLICATE_RECORDS 5,413 and CONFLICT_RECORDS 2. MISSING_KEY, OVERSIZE_BLOCKS, OVERSIZE_TEAMS and SCHEMA_FAILURES are 0 in every job.

**Comparison with the local run** run-725dd1e580431baee4b60d47c123bb71 (`target/local-pipeline/`, not in Git): same DBLP slice sha256 (dd7bdeba...) in the EMR pipeline run record and in the local run manifest, and the same parameter values except the build commit and dirty flag. By reading, every `scholarchain.*` counter of all seven jobs is equal; the only task-count difference is J01 maps (1 on EMR, 2 locally). This is a comparison of counters, not of record content. Limits: the local build was dirty at 9c8bd2d; run IDs differ by design; the run record holds hashes of the EMR sample files, and the local manifest lists those files without hashes. Formal table and masked hashes: PENDING derive.py.

**Entity resolution** (local, `R/20261124T084814Z-exp-a-er.txt`): policy er-v4. Author mentions 102,900: ACCEPTED 13,222, REJECTED 63,057, UNRESOLVED 26,621, CONFLICT 0. Works 2,505: all REJECTED. Reuse of recorded adjudications: 61 (31 accept, 3 reject, 27 abstain), all mismatch counts 0, no_matching_decision 18,667 (= 18,728 eligible minus 61). ACCEPTED and UNRESOLVED equal the local er-v4 figures in `P15/work-order-04-report.md`. The first stop rule was wrong and was corrected before 7c (`P15/repair-log.md` E-6).

**exp-a-spark-001: proven.** Script window 08:53:47Z to 09:10:54Z (1,027 s); step timeline in the console log 08:58:03.816Z to 09:09:13.953Z (670.1 s). Cluster j-04566492Z5B95SQSMUF2 (TERMINATED), step COMPLETED. Spark 4.0.2-amzn-0, 8 shuffle partitions, 4 output partitions. Jar sha256 f81070d6...d123, build 28185d37 clean, HEAD 11b9812 (manifest_commit_matches=false, same reason). inputs_sha256 7fe8ef4e...f3cf8. 2,200 Spark jobs started and ended, 2,202 stages completed, 0 failed, shuffle read 1,602,342,255 bytes and write 1,583,654,406 bytes, invariant failures 0. Durations in ms: total 633,833; job1 16,043 (clustering 33,367), job2 8,485, job3 3,095, job4 42,537, job5 204,815, job6 41,197, job7 6,663, job8 67,152, metricsMerge 5,740, job9 13,550, job10 7,350, job11 152,363 (`PR/dev-exp-a-spark-001.json`).

Output of that run (`target/pipeline-runs/dev-exp-a-spark-001/_run-summary.json`, not in Git): 15,541 canonical researchers, 5,421 canonical works, 44,844 mention-pair rows, 41,162 all-years edges, 24,227 edges in 2015-2026. Violations reported by the run: 194 clusters with a rejected pair (isolated) and 2 dangling venues (reported).

Policy (N7): the served run used er-v3, which current code cannot reproduce. Differences from it are labelled a policy difference, which is no evidence for or against determinism. Table comparison: PENDING derive.py.

Cluster hours were not recorded. The script windows bound them: at most 0.318 h (Hadoop) and 0.285 h (Spark) per node, 2 nodes each, or 1.21 node-hours together. The two CloudWatch metrics named in the manifest were not collected.

## Experiment B (not run; deviation)

P15-R1 allowed B only if everything else was done by Tuesday 08:00. The corpus is too small to trigger managed scaling meaningfully within the budget. No EMR scale-out or scale-in is shown. Elasticity evidence is D. Final decision by the human: PENDING.

## Experiment C (justified deviation)

Cut by P15-R1. No SQS consumer exists (Phase 14 ruling D-worker); embeddings are produced offline with a cache. Queue depth, worker count, drain time and dead-letter count were not measured.

## Track 2: stores and the hybrid query path

- **Load 01 (03:35:02Z):** Neptune 129,068 of 129,068 (257,590 ms) and DynamoDB 184,161 of 184,161 (2,345,680 ms) COMPLETE; s3-vectors 0 of 6,039, 322 rejects, FAILED (`P15/load-01-task.log`). The log holds no reject reason. The cause, empty filterable lists, is INFERRED. Fix: commit 95a4aca.
- **Rerun (08:05:11Z to 08:17:09Z):** COMPLETE; s3-vectors 6,039 of 6,039 in 605,164 ms, 0 rejected. The other stores reported COMPLETE in 21,391 ms and 629 ms, so these two are not fresh load times (`LR/dev-run-038f46c4fec96549c8eff2ff2e90d2d7.json`). The rerun succeeding does not by itself prove the inferred cause.
- **Verified twice (08:18Z, 08:21Z).** In the second record: Neptune 20,977 vertices, 108,091 edges, 38 coauthors as expected; DynamoDB sample hashes match; S3 Vectors nearest-is-self, 5 hits, 5 source pointers. Its git_dirty is true.
- **Live suites:** GraphVectorAwsLiveSuite 2 of 2 (before deploy 02), LoadedRunAwsLiveSuite 2 of 2 (after the rerun).
- **Deploy 03** switched the query service only. Startup line (from the human's message, not in a collected file): ready=true, aws-hybrid, "graph=neptune vectors=s3-vectors analytics=image", semanticQueryVectors=stored-document, startupMs=232512.

**Smoke answers: 0 of 5 fully verified.** Too few for a rate.

| Smoke | Image | Answer | Claims kept | Detail |
|---|---|---|---|---|
| 6g | 1bcef4f | PARTIALLY_SUPPORTED | 1 of 5 | R7 on c1; R4 on c3, c4, c5 |
| 9a | 1bcef4f | ABSTAINED | not recorded | 504 first; reason not recorded |
| retry | 1bcef4f | ABSTAINED | not recorded | MALFORMED_MODEL_OUTPUT, uncertainty over 300 characters |
| 02 | 28185d3 | ABSTAINED | 0 of 3 | ALL_CLAIMS_FAILED: R9 (c1), R4 (c2, c3); semanticItems 0 |
| 03 | 8ba39db | PARTIALLY_SUPPORTED | 1 of 8 | c2 METRIC_VALUE verified (30 distinct coauthors); R9 (c1, c3), R10 (c4 to c7), R5b (c8) |

Smoke 03 counters: graphFacts 7, semanticItems 1, claims 8, kept 1, removed 7, llmCalls 2, input 15,126 and output 2,959 tokens. Its stage latencies sum to 17,404 ms (resolver 4,005, graph 414, semantic 1,488, synthesis 9,216), above the 15,000 ms synchronous deadline; the POST returned 504 and the first result poll returned 200. All 8 evidence IDs and the explain record resolved (`P15/smoke-resolve-03.txt`). Smoke 02, on image-standin, had graph 15 ms and semantic 1 ms; each is a single sample and no comparison is claimed.

**What semanticItems=1 shows and does not show.** One RESEARCHER_PROFILE item reached the evidence bundle with score 0.999994 (`P15/smoke-explain-03.json`). The answer's own text says the query vector is the first researcher's stored profile and that a self-match may be listed; the near-1 score and the reviewer's expectation (P15-9-4) are consistent with a self-match. With the startup line, this is consistent with one read from S3 Vectors. It does not show ranking quality or similarity to the question. **No verified claim cites it:** c8, the only claim that cites it, was removed (R5b). The verified claim c2 cites a METRIC_RECORD; in the hybrid, analytics come from the image by configuration. `neptune://` source URIs also appear in smoke 6g on image-standin, so they are not proof of a Neptune read.

**Abstained answers do keep resolvable IDs.** Smoke 02 abstained, yet its 7 evidence IDs and its explain record all returned 200, 8 of 8 (`P15/smoke-resolve-02.txt`). This is on a later image and another abstention code than the pre-D smokes, so it does not prove that those IDs would have resolved; it does weaken the stated D reason (below).

## Experiment D: query load and elasticity

Question: does the graph service scale out and in under target tracking (CPU 50%, min 1, max 3), and how do latency and errors change at 1, 10, 25 and 50 clients? Closed loop, 125 ms think time, seed p15-d-001, 360 s per level, 2400 s cooldown, at most 6 full queries (`D/manifest.json`). Runner commit efed1b81. The run record does not state the image; the last recorded deployment before D is 1bcef4f. 100 clients: not run; decision PENDING.

**Deviation (P15-R21), verbatim from the manifest:** "Deviation (P15-R21): no evidence or explain request is sent, because two pre-D smoke answers ABSTAINED and gave no evidence or query IDs; evidence-service scaling under load is NOT tested in D." Correction: the retry's log lists query ID `q:854256d5b36cd8dea00849dafadcb2e4` and 7 evidence IDs, and the first smoke's 504 body shows a query ID. Whether they resolved was not tested. The deviation stands as approved; its reason is not fully supported (repair-log E-5).

**Status partial for one reason:** 5 of 186,525 requests not 200 (200: 186,520; 409: 4; 504: 1). Loadgen exit 0, 7 of 7 phases, 269 polls with 0 failed, 0 failed reads, 0 unconfirmed actions (`D/run-record.json`).

| Phase | Clients | Window | Requests | node / neighbors | Non-200 |
|---|---|---|---|---|---|
| llm-latency | 1 | 05:38:40.164 to 05:39:44.089 | 11 (6 query, 5 polls) | none | 1 x 504, 4 x 409 |
| warmup | 1 | 05:39:44.090 to 05:41:44.103 | 762 | 365 / 397 | 0 |
| c1 | 1 | 05:41:44.104 to 05:47:44.125 | 2,259 | 1,093 / 1,166 | 0 |
| c10 | 10 | 05:47:44.126 to 05:53:44.144 | 22,935 | 11,548 / 11,387 | 0 |
| c25 | 25 | 05:53:44.144 to 05:59:44.151 | 56,262 | 28,188 / 28,074 | 0 |
| c50 | 50 | 05:59:44.151 to 06:05:44.256 | 104,296 | 51,967 / 52,329 | 0 |
| cooldown | 0 | 06:05:44.257 to 06:45:44.268 | 0 | none | 0 |

Sources: `D/phases.json`, `D/requests.jsonl.gz` (counts re-checked). Throughput: PENDING derive.py.

- The 504 is a query that passed the 15 s synchronous deadline (15,116.494 ms, DEADLINE_EXCEEDED). The four 409s are result polls for that job (JOB_NOT_COMPLETE); the fifth poll returned 200. derive.py counts them as failures.
- HTTP 200 on a query does not mean ANSWERED or verified; the log does not hold the answer status.
- The five queries that answered synchronously took 10,758.669, 3,944.272, 7,653.235, 6,112.587 and 6,576.617 ms end to end (client side: network, model calls and service), and the sixth timed out. Question mix: three distinct questions in six queries; the coauthor question once (the 504), k-core once (3,944.272 ms), the publication-count question four times (the other four). Too few for percentiles.

Server-side API Gateway Latency, ms per 60 s period, ranges over the full minutes of each level (`D/metrics/18`, `19`, `20`). These are minute values, not phase percentiles. Client percentiles: PENDING derive.py.

| Level | p50 | p95 | p99 |
|---|---|---|---|
| c1 (05:42 to 05:46) | 4.74 to 4.83 | 9.48 to 12.06 | 16.72 to 34.49 |
| c10 (05:48 to 05:52) | 2.96 to 3.83 | 9.58 to 12.39 | 15.57 to 43.49 |
| c25 (05:54 to 05:58) | 3.04 to 4.15 | 13.97 to 28.00 | 23.58 to 40.26 |
| c50 (06:00 to 06:04) | 7.21 to 9.27 | 51.66 to 132.89 | 71.74 to 337.50 |

The c50 maxima are minute 06:04, when the third task began to run; partial minute 06:05 has p95 175.29 and p99 327.76. The cause is not established.

| Event (graph) | Activity start | Activity end | First poll with the new running count | Lag |
|---|---|---|---|---|
| 1 to 2 | 05:59:47.258 | 06:00:52.261 | 06:00:24 | 37 to 39 s |
| 2 to 3 | 06:03:47.274 | 06:04:21.006 | 06:04:24 | 37 to 39 s |
| not scaled | 06:04:47.202 | none | AlreadyAtMaxCapacity (3) | |
| 3 to 2 | 06:23:24.142 | 06:23:58.919 | 06:23:24 | about 1 s |
| 2 to 1 | 06:25:24.106 | 06:25:59.071 | 06:25:24 | about 1 s |
| not scaled | 06:26:24.084 | none | AlreadyAtDesiredCapacity | |

Sources: `D/scaling-activities.json`, `D/ecs-services.jsonl`. Lags carry the unknown clock offset; "running" does not mean ready. `scaling-events.csv`: PENDING derive.py.

Graph CPU Average, percent, per minute (`D/metrics/06`): 05:53 34.47; 05:54 54.39; 05:55 53.07; 05:56 52.82; 05:57 49.72; 05:58 54.43; 05:59 67.75; 06:00 81.84; 06:01 98.41; 06:02 98.92; 06:03 98.22; 06:04 59.39; 06:05 68.90; 06:06 33.05; 06:07 0.45.

Interpretation, not proof: the first scale-out came 3.1 s after c50 began, and four of the five complete c25 minutes were above 50%, which is consistent with c25 driving it. Alarm history was not collected. The second follows c50 minutes of 81.84 to 98.92.

Other: Neptune OpenCypherRequestsPerSec is 0.0 in every period, and its CPU (12.65 to 15.48) is not graph load. No 429. Highest minute 18,110 requests (06:03). Metrics without data: graph-route p95 (cause not known) and the two DynamoDB throttle metrics. Query and evidence task counts over the run: PENDING derive.py. Memory, percent of task memory, per minute: query average 62.25 to 62.96, maximum 62.26 to 62.96 (`D/metrics/04`, `05`); graph average 38.84 to 74.45, maximum 63.48 to 83.85 (`09`, `10`; the averages mix starting and running tasks); evidence average and maximum 62.08 to 62.11 (`15`, `16`). **Not measured:** Neptune query latency (readers are image-standin, OpenCypherRequestsPerSec is 0.0 and the pending-request maximum is 0.0 in every period); vector-query latency (no CloudWatch metric listed, and D requested no vector route); server-side LLM latency (no metric listed; only the end-to-end query times above exist).

Limits: one client host, closed loop, one run, 300 rps throttle, maximum 3 tasks, image stand-in reads, six identifiers, six full queries on three questions, and no Neptune, vector-query or server-side LLM latency.

## Experiment F: graph task failure and recovery

**Design and what it can show.** 5 clients, 100 ms think time, 600 s of load; the human stopped the one running graph task; then one full query and one idempotent replay (`F/manifest.json`). **The graph service minimum is 1 task. Stopping it is an outage by design. F measures replacement and recovery time; it is not a failover test and shows no high availability.** No client retries, by design. The last recorded deployment before F is 8ba39db (deploy 03). One event, one run, no dead-letter path.

**Status partial, one reason:** 4,777 of 21,440 requests were not 200, which the runner's rule marks partial. Loadgen exit 0, 3 of 3 phases, 62 polls with 0 failed, 0 failed reads, 0 unconfirmed actions, 0 metrics without data (`F/run-record.json`).

### Timeline

| Time | Clock | Event | Source |
|---|---|---|---|
| 10:02:55.527 | host | load starts | `F/phases.json` |
| 10:04:57 | host | stop-task command printed (task c6ed1103...) | `F/actions.jsonl` |
| 10:05:55 | host | poll 13: desired 1, running 1 | `F/ecs-services.jsonl` |
| 10:06:10 | host | poll 14: desired 1, running 0, pending 0 | `F/ecs-services.jsonl` |
| 10:06:12.994 | host | first failed request starts (500) | `F/requests.jsonl` |
| 10:06:13 | host | human pressed Enter (confirmation, not the stop time) | `F/actions.jsonl` |
| 10:06:18.478 | AWS | ECS event "has started 1 tasks" (26b3aefa...) | `F/ecs-service-events.json` |
| 10:06:20.918 | host | last 200 before the gap ends | `F/requests.jsonl` |
| 10:06:46.583 | host | first NOT_READY answer completes | `F/requests.jsonl` |
| 10:06:53.334 | host | last 500 ends | `F/requests.jsonl` |
| 10:06:55 | host | first poll with running 1 (10:06:40 showed pending 1) | `F/ecs-services.jsonl` |
| 10:09:16.482 | host | last failed graph request ends (503) | `F/requests.jsonl` |
| 10:09:16.513 | host | first 200 starts (completes 10:09:16.619) | `F/requests.jsonl` |
| 10:10:30.458 | AWS | ECS "reached a steady state" | `F/ecs-service-events.json` |
| 10:12:47.285 | AWS | scale-out 1 to 2 (below) | `F/scaling-activities.json` |
| 10:12:55.563 | host | load ends | `F/phases.json` |

The stop call's own time is not recorded. It precedes the 10:06:10 poll, and poll 13 still saw running 1, so the stop took effect in the poll response between about 10:05:55 and 10:06:11 (host clock). The stopped task's "stopped" event is not among the graph events read.

### Failures by status, route and phase

| Phase, route | 200 | 500 | 503 | 504 | 409 |
|---|---|---|---|---|---|
| load, graph-node | 6,126 | 431 | 1,919 | 0 | 0 |
| load, graph-neighbors | 6,207 | 440 | 1,984 | 0 | 0 |
| load, evidence | 3,225 | 0 | 0 | 0 | 0 |
| load, explain | 1,104 | 0 | 0 | 0 | 0 |
| query-replay, query | 0 | 0 | 0 | 1 | 0 |
| query-replay, query-result | 1 | 0 | 0 | 0 | 1 |
| query-replay, replay | 0 | 0 | 0 | 1 | 0 |
| Total | 16,663 | 871 | 3,903 | 2 | 1 |

4,774 of 17,107 graph requests in the load phase failed (27.9%). Graph requests per 10 s by start time (200 / 500 / 503):

| Start | 200 | 500 | 503 |
|---|---|---|---|
| 10:06:00 | 308 | 0 | 0 |
| 10:06:10 | 175 | 125 | 0 |
| 10:06:20 | 3 | 265 | 5 |
| 10:06:30 | 0 | 263 | 0 |
| 10:06:40 | 0 | 204 | 45 |
| 10:06:50 | 0 | 14 | 224 |
| 10:07:00 to 10:07:59 (sum) | 0 | 0 | 1,626 |
| 10:08:00 to 10:08:59 (sum) | 0 | 0 | 1,549 |
| 10:09:00 | 0 | 0 | 279 |
| 10:09:10 | 79 | 0 | 175 |
| 10:09:20 | 232 | 0 | 0 |

### Which component answered

| Answer | Count, window | Recorded | Inferred |
|---|---|---|---|
| 500, no error code, 35 bytes | 871; 10:06:12.994 to 10:06:53.334 | status, size, median 19.2 ms (15.7 to 333.8) | API Gateway's own integration error: the size equals `{"message":"Internal Server Error"}`, the service envelope carries a code, and ECS reported running 0 (poll 10:06:10 to the poll 10:06:40); some target still answered until 10:06:20.918, presumably the stopping task. The graph integration is a VPC link to a Cloud Map service (`infra/terraform/modules/runtime/main.tf`, `readers.tf`); the most likely mechanism is a connection to a stopped target |
| 503, no error code, 33 bytes | 6; five at 10:06:23.5 to 10:06:27.1, one at 10:06:45.4 | status, size, 18.9 to 177.7 ms | API Gateway: the size equals `{"message":"Service Unavailable"}`; perhaps no target was registered |
| 503 NOT_READY, 181 bytes | 3,897; 10:06:45.789 to 10:09:16.482 | code, size, median 39.0 ms (17.6 to 2,236.7) | The replacement task. Startup fits best: an undecided runtime answers v1 routes with NOT_READY (`ServingRuntime.scala`) and the CPU was near 100%. The code also has other sources: no API-key digest yet (`Auth.scala:64`) and a failed DynamoDB record read (`Routes.scala:304`, records views only). The log cannot tell them apart |
| 504 DEADLINE_EXCEEDED | 2 | code, 15,226.603 ms and 29.594 ms | The query service's synchronous deadline, then its stored replay. Not part of the outage |
| 409 JOB_NOT_COMPLETE | 1 | code | A result poll for that job. Not part of the outage |

No CIRCUIT_OPEN was recorded, and API Gateway access logs were not collected, so the two API Gateway attributions rest on response size and timing. **500s and 503s are ordered but overlap:** the code-less 503s fall inside the 500 window, NOT_READY starts at 10:06:45.789, and both types mix for 7.5 s. From 10:06:12.994 to 10:06:20.918, 200s and 500s also mix: ECS reported running 0, but some target still answered until 10:06:20.918, presumably the stopping task. Clients reached the task before it was ready, so traffic did not wait for readiness. API Gateway agrees: 5xx 1,144, 1,627, 1,548, 455 for 10:06 to 10:09, plus 1 each at 10:12 and 10:13 (the two 504s), in all 4,776 = 871 + 3,903 + 2; 4xx 1 (`F/metrics/10`, `11`).

### Recovery time, by definition

| Metric | Value | Clock |
|---|---|---|
| Outage as seen by clients: first failure start to last failure end | 183.5 s (10:06:12.994 to 10:09:16.482) | host |
| No successful graph answer: last old 200 end to first new 200 end | 175.7 s | host |
| Replacement launched (ECS event) to first new 200 end | 178.1 s | AWS to host, offset unknown |
| First NOT_READY answer to last NOT_READY answer | 149.9 s | host |
| First 30 s with no failure | starts 10:09:16.482; no graph failure follows to the end of load (10:12:55.563) | host |
| Replacement RUNNING (poll) | between 10:06:40 and 10:06:55 | host |
| ECS steady state | 10:10:30.458, 252.0 s after launch | AWS |

/readyz was not polled; "ready" here means the first 200 on a graph route.

Expected startup: the manifest expected about 120 to 150 s of data loading. 232,512 ms is the **query** task on aws-hybrid and does not apply. The graph role on image-standin started in 185,383 ms in the local check (`R/20261124T021759Z-local-graph-check.txt`). The graph startup line in AWS was not collected; 178.1 s from launch to first answer is the closest figure and is longer than the manifest's expectation. Graph CPU was 99.96% at 10:07 and 10:08 (`F/metrics/01`), consistent with startup work.

### Other services and the scale-out

- evidence 3,225 and explain 1,104 all answered 200 throughout. Their services were at 1 running in every poll (`F/ecs-services.jsonl`). The query service got no request during the outage, so its behaviour then is not shown.
- A graph scale-out 1 to 2 followed at 10:12:47.285Z (AlarmHigh), task 5c74e85f launched 10:12:54.058, running 2 at the 10:13:25 poll, steady 10:16:40.171. CPU was 99.96, 99.96 and 67.77 at 10:07 to 10:09 and 15 to 17 at 10:10 to 10:12, so it was probably driven by the replacement's startup CPU (inference; alarm history not collected). **It is not load elasticity evidence.** No scale-in had been recorded by 10:23:21Z.

### Idempotent replay

Query at 10:12:55.568: 504 after 15,226.603 ms with job-258010eaf8fde218f509425b8941d444. Polls: 409, then 200 at 10:13:15.842. The replay with the same Idempotency-Key returned the stored 504 in 29.594 ms with Idempotent-Replayed true. `QueryService.scala` stores the 504 deadline response and replays it without running the query; the header and the 29.6 ms agree. The answer status of the result was not logged. The replay returns the stored 504, not the finished answer; the client reads the answer from the job.

loadgen counts 2 LLM calls because every POST /v1/query, including a replay, counts (`load-tests/loadgen.py` 24-25). One query ran.

## Experiment E: retrieval modes

PENDING, or cut (P15-R15 cuts E first). Design: `experiments/manifests/e-retrieval-modes.json`; ten fixed questions, graph-only, S3-Vectors-only, fused; no LLM and no Voyage call.

## LLM calls

| Source | Queries executed | Counted by loadgen's rule |
|---|---|---|
| Smokes 6g, 9a, retry | 3 | 3 |
| D | 6 | 6 |
| Smoke 02, smoke 03 | 2 | 2 |
| F (1 query, 1 replay) | 1 | 2 |
| Total | **12** | **13** |

P15-R1 P0-e limits full `/v1/query` calls to 20 in total across D and E (6 used); the project counts smokes and F against the same 20, so both totals are under it. Smoke replays were never counted. A query makes more than one model call (smokes 6g, 02 and 03 record 2 each); the total is not recorded.

## Scaling events, all

| Service | Event | Time | Reading |
|---|---|---|---|
| evidence | 1 to 2, 2 to 1 | 02:58:32Z, 03:19:07Z | After deploy 01; CPU policy triggered both; startup-driven per the human (`P15/evidence-scaling-activities-01.json`) |
| graph | 1 to 2, 2 to 3 | 05:59:47Z, 06:03:47Z | D load |
| graph | 3 to 2, 2 to 1 | 06:23:24Z, 06:25:24Z | D cooldown |
| graph | 1 to 2 | 10:12:47Z | F, after recovery; probably startup CPU |

## Cost

Estimates until Billing; the Billing figure is not committed. Allowance 8.00 USD AWS (P15-R20) and 1.00 external (P15-R7).

| Item | USD (estimate) | Source |
|---|---|---|
| Carried cumulative (Phase 14 and burn) | 2.48 | `P15/cost-ledger.md` |
| exp-a-hadoop-001 | 0.25 | ledger (P15-R20) |
| Experiment D | 0.50 | ledger |
| Load rerun and verifications | 0.10 | ledger |
| exp-a-hadoop-002 | 0.20 (0.50 in the cost rule) | ledger |
| exp-a-spark-001 | 0.20 (0.50 in the cost rule) | ledger |
| F | 0.12 AWS; about 0.003 external | ledger |
| Smoke 02, smoke 03 | about 0.003 external each | ledger |
| Neptune, from 02:16:51Z to 10:24Z, 8.12 h at 0.093 | 0.76, still accruing | ledger rate |
| EMR-created endpoint vpce-0546ed2ed603baaf0 | 0.05 at an assumed 0.01/h to 10:24Z, still accruing | `P15/morning-sheet.md`, `R/20261124T095653Z-smoke.txt` |
| All LLM queries together, 12 to 13 at about 0.003 (includes the F and smoke amounts above) | about 0.04, external | ledger rate |

Cost rule S (phase spend, morning-sheet formula): 3.49 before 002 and 3.99 with RUNS=0.50 at 08:47:30Z (ledger). Evaluated by hand at 10:24Z with RUNS=1.00: 4.87, or 4.99 with F's 0.12. Not comparable with the per-item table, which omits baseline and readers. Actual: PENDING Billing. `cost.csv`: PENDING derive.py.

## Accepted deviations (P15-R9, P15-R13, step 1b)

| Accepted item | Why | Hardening |
|---|---|---|
| Neptune SG egress TCP 443 to the S3 prefix list | The bulk loader reads load files from S3; need inferred | Confirm from a load attempt and flow logs; remove the rule or use a bucket-scoped endpoint policy |
| graph and evidence share the query task role and security group | Deadline; readers keep the query role's write actions | One role and one SG per service |
| trivy AWS-0104 on the shared SG | HTTPS to AWS and model APIs through NAT | Restrict reader egress to endpoints or prefix lists |
| Evidence and explain records expire after 3600 s (P15-R13) | `job-ttl-seconds` kept | A separate, longer evidence TTL |
| EMR primary and core egress, all TCP to the S3 prefix list (step 1b) | AWS documents it as the minimum for core; primary matches by choice | Narrow to 443 after a run shows it is enough; bucket-scoped endpoint policy |
| EMR 10-minute idle termination may not work (step 1b) | The metrics collector needs a public endpoint and the nodes have no internet egress. Remaining limits: auto-terminate after the last step, 2340 s step timeout, 3000 s script cutoff | A private path or scoped egress, and a server-side runtime limit |

## Failures list

1. check-01 schema gate failed; fixed, check-02 passed (repair-log C-1).
2. Load 01 s3-vectors; cause inferred (E-2).
3. exp-a-hadoop-001: missing EMR egress, found only on the first real EMR run (E-1).
4. Smokes: 0 of 5 fully verified; three abstained (9a reason unrecorded). Best explanation model variance, inferred (E-3); no tuning was done.
5. D partial: 1 x 504 and 4 x 409 polls. D manifest reason incorrect (E-5).
6. derive.py defects found before use (E-4, review rounds 2 to 6); repaired by reading and self-test (`R/20261124T074024Z-derive-selftest.txt`).
7. ER stop rule wrong, corrected (E-6).
8. Refused before any cluster (E-7): two Spark execute starts (dirty tree) and two Spark dry runs (ledger line that mentions the spend variable).
9. F partial: the induced outage; plus the 504 and 409 of the query phase.
10. Review findings still carried: P15-9-2 (one slow DynamoDB call can leave a query task unready for life), P15-9-3 (a denied document read is silent), P15-9-5 (504 plausible; observed), P15-9-6 (Neptune templates not run on real Neptune), P15-9-7 (switch values not pinned by a test), and P15-1-8, P15-2-3, 2-5, 2-6 (`P15/review-report.md`).

## Limits

Bounded slice; one environment; single runs; one client host; unknown host-to-AWS offset; readers on image-standin; aws-hybrid exercised by one smoke query and one F query; no failover, queue, dead-letter or EMR scaling evidence; no access logs, alarm history or AWS startup lines in the raw data.

## Reproduction

`python3 -B experiments/scripts/derive.py` (standard library, no network; output in `experiments/results/`). Human-run, from the repository root, Python 3.9 or newer. With A: `python3 -B experiments/scripts/derive.py --emr-hadoop "$HOME/scholarchain-exp-a/run_id=run-0a8c9d7d27edc29d44b2ac28e6a78691" --emr-spark target/pipeline-runs/dev-exp-a-spark-001`. These are local directories; they and the local comparison inputs are not in Git, so another machine cannot rebuild the A comparison. Not yet run. `F/requests.jsonl` is committed (sha256 540aaf8b...1245); D's plain log is kept in `R/d-raw/` and its gzip is committed (sha256 c249a61a...8db6).

**derive.py must still produce:** client p50/p95/p99 and throughput per phase (D, F); `scaling-events.csv`, `task-counts.csv`, `task-count-check.csv`; F status series; A Hadoop and Spark comparison tables; `cost.csv`, `missing.csv`, `runs.csv`, plots. Reading notes: failure_window_s runs from the END of the first failure (10:06:13.014) to the END of the first 200 (10:09:16.619), about 183.6 s, and so differs from the 183.5 s above (first failure start to last failure end); llm-latency and F query-phase error rates include job polls; `runs.csv` git_sha is the runner commit, not the image; E files do not exist yet.
