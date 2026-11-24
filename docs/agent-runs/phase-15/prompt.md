Phase 15: run the data pipeline and elasticity experiments.

First, save this message verbatim to docs/agent-runs/phase-15/prompt.md, and copy docs/agent-runs/phase-14/standing-instructions.md to docs/agent-runs/phase-15/standing-instructions.md, adding the Phase 15 rulings below. All constitutional files, control rules, hooks, permission denies, the one-sbt/one-docker-at-a-time rule (8 GB RAM), and every Phase 11-14 ruling stay in force. Read docs/spec/grading-requirements.md and docs/spec/submission-requirements.md: they define the minimum acceptance criteria this phase must close.

Purpose:
Demonstrate that the system processes real data and changes resource levels in response to load.

Why:
An architecture diagram with autoscaling arrows proves only that the student knows how to draw arrows. The project must show measured scaling events, throughput, latency, backlog, and cost behavior.

=== Work order (verbatim) ===

Use the experiment-engineer agent to execute approved ScholarChain data and elasticity experiments without modifying production algorithms.

Experiment A: Hadoop and Spark baseline
- Run the bounded corpus at minimum EMR capacity.
- Record input records, output records, task counts, duration, shuffle, failures, and estimated cost.

Experiment B: Hadoop and Spark burst
- Run a larger manifest or higher partition count.
- Observe EMR managed scaling or the approved instance-fleet response.
- Record requested, provisioned, and released capacity over time.

Experiment C: embedding backlog
- Enqueue a controlled number of text chunks.
- Observe SQS queue depth, embedding-worker task count, throughput, retry count, and drain time.

Experiment D: query load
- Run at least four concurrency levels such as 1, 10, 50, and 100 concurrent clients, adjusted for budget.
- Measure p50, p95, p99 latency, throughput, error rate, ECS task count, CPU, memory, Neptune latency, DynamoDB throttles, vector-query latency, and LLM latency.

Experiment E: retrieval modes
- Compare graph-only, S3-Vectors-only, and fused retrieval.
- If OpenSearch is implemented, compare the hot or hybrid tier as a fourth mode.

Experiment F: failure and recovery
- Trigger one safe failure such as a worker termination, transient downstream failure, or poison message.
- Show retry, dead-letter, idempotency, and recovery behavior.

Rules:
- Every experiment has a committed YAML or JSON manifest.
- Raw metrics are immutable after collection.
- Derived plots and tables are reproducible from scripts.
- Record commit SHA, dataset snapshot, configuration, resource limits, start and end time, Region, and run IDs.
- Never silently discard failed runs.
- Do not tune the implementation during a run and report the result as one experiment.

Produce raw data, plots, a results summary, and a limitations section.

Required scaling rules include:
- EMR: managed scaling or justified fleet policy with bounded minimum and maximum. Evidence: node or capacity units over time, pending work, duration.
- Embedding workers: ECS target tracking or step scaling on SQS backlog per task. Evidence: queue depth, desired and running tasks, drain time.
- Graph retriever: ECS target tracking on CPU or request count with latency alarm. Evidence: task count, CPU, p95 latency.
- Vector retriever: ECS target tracking on CPU or request count. Evidence: task count, query latency, errors.
- Rank and synthesis services: queue depth, CPU, or request-based scaling with bounded maximum. Evidence: task count, queue, p95 latency, LLM latency.
- DynamoDB: on-demand or autoscaled provisioned capacity. Evidence: consumed capacity and throttles.
- Step Functions and SQS: retry and dead-letter policy rather than manual polling loops. Evidence: execution state, retries, dead-letter count.

=== Gate (verbatim) ===
- At least one scale-out and one scale-in event are shown.
- Metrics use synchronized timestamps.
- Raw experiment data is preserved.
- Costs and limits are stated.
- Failures are reported, not edited out of existence.

=== Human rulings for Phase 15 ===

P15-R0. Deadline and operating mode. The submission is due Wednesday 2026-11-25 23:00 CST; Phases 16-17 and a demo video still follow. The target is for Phase 15 to close by Tuesday 2026-11-24 12:00 CST. Start with a 30-minute plan (docs/agent-runs/phase-15/plan.md) listing the work orders, owners, estimates, the ONE consolidated deploy cycle, and the human-run steps. Then PROCEED without waiting for me. Stop only for: an item exceeding its time-box by more than 50%; a decision outside these rulings; any AWS spend beyond R7; or a constitutional change not listed here. Batch questions; do not stop for each one.

P15-R1. Priorities (strict order; later items are cut first if time runs out):
 P0-a. Carry-forward 0: the state-read guard fix (factory-engineer), with hook tests. Carry-forward 34: the collect-evidence secret screen must exclude files under ~/scholarchain-secrets/ and any file whose name or content looks like a token (key, token, secret in the name; a 64-hex single-line file), with tests.
 P0-b. Three independently deployable runtime services from the same image, by role: query (max 1, in-memory request state, as ruled), graph (graph retrieval and graph API routes), evidence (evidence and explain routes). Separate ECS services, task definitions, Cloud Map entries and API Gateway routes. graph and evidence are stateless and autoscale: target tracking on CPU (or ALBRequestCount-equivalent if available) with min 1, max 3, a short scale-in cooldown suitable for a demo, and a p95-latency alarm on graph. Add an alarm on running task count below desired (Phase 14 incident). Task-count evidence: enable ECS Container Insights during the experiment window only (or justify the alternative: ECS service events plus Application Auto Scaling activities, which are free). Dashboard: per-service running tasks, CPU, memory, API latency p50/p95, 5xx, and the autoscaling alarms.
 P0-c. Loaders (carry-forward D3/D4): the loader subcommand on Main plus human-only scripts/load-stores.sh (--upload-only, --load-only, --dry-run; CLAUDECODE refusal, settings denies, STEP markers, timeouts) that loads the approved run (run-038f...) into Neptune (bulk loader from S3, triggered inside the VPC via ecs run-task with the loader role), DynamoDB, and S3 Vectors, through the load-manifest COMPLETE gate, recording per-store expected vs loaded counts. Its approval record: releases/approvals/dev-load-<run-id>.md already exists.
 P0-d. Experiment A on EMR: run-bounded-pipeline.sh with a DBLP-slice inputs config (the 8 MiB slice plus the OpenAlex, Crossref and ORCID samples), Hadoop MapReduce stage then Spark stage consuming the Hadoop outputs, minimum capacity (1 primary + 1 core), the $8 per-run cap and budget check, and a committed pipeline approval record. Record the counters, durations, shuffle and failures; compare the outputs' logical hashes with the local run-038f... where the inputs match, and explain any difference honestly. If emr-spark-8.0.0 fails, try the documented emr-7.x fallback once, and record both.
 P0-e. Experiment D (elasticity): a load generator under load-tests/ (manifest-driven, run by me via run-experiment.sh) at concurrency 1, 10, 25 and 50 (100 only if the graph service handles 50 under the 3-task max without errors), mostly against non-LLM graph and evidence endpoints, so the scaling is CPU-driven and cheap. Hold each level long enough for target tracking to scale out, then a cooldown phase long enough to show scale-in. A small fixed number of full /v1/query calls (at most 20 in total across D and E) for LLM latency. Measure everything the work order lists that exists; for anything that does not exist (SQS backlog, for example), say so.
 P1-a. Track 2-min (the AWS read path), now required for the minimum criteria ("graph loaded into Neptune and answers graph queries", "embeddings stored and queried in S3 Vectors", "runtime executes a graph plus vector RAG workflow"): graph retrieval reads Neptune (openCypher) and vector retrieval queries S3 Vectors, behind serving backend = aws for exactly the ports the query path uses; everything else may stay on the baked data. Prove it with the storageAwsLive tests against the loaded stores, then switch the dev query service to aws and rerun smoke (Mengying Zhao) to smoke=full. Time-box: Tuesday 2026-11-24 10:00 CST. If not passing by then, keep image-standin and record the deviation honestly, with the live-test evidence that Neptune, DynamoDB and S3 Vectors are loaded and answer queries.
 P1-b. Experiment E: graph-only vs S3-Vectors-only vs fused, on a small fixed question set (at most 10 questions x 3 modes, counting toward the 20-call LLM limit only if the modes need the LLM; otherwise retrieval-level metrics only). Use whichever backend is live at the time, and say which.
 P1-c. Experiment F: during a low-concurrency load run, stop one graph task (aws ecs stop-task, run by me), and show ECS replacing it, the error and latency blip and recovery on the dashboard, plus an idempotent query replay. Document it as the second failure-and-recovery example.
 P2. Experiment B: only if everything above is done by Tuesday 08:00. One run with EMR managed scaling (min 1, max 3 core) on a larger partition count or the full slice. Otherwise record it as not run, with the reason (the bounded corpus is too small to trigger managed scaling meaningfully within the budget).
 CUT. Experiment C: record it as a justified deviation. No SQS consumer exists (Phase 14 ruling D-worker); embeddings are produced offline in the pipeline with a cache, so there is no runtime embedding backlog. State it in the results and the README.

P15-R2. One consolidated deploy cycle. Batch every Terraform and image change (P0-b, P0-c, plus P1-a code paths behind config) into one prep commit, then: package, plan, approval, release tree, dry run, deploy, the readiness checks, and the smoke test, exactly like Phase 14. Predict the plan counts first; any unexplained replace stops. Then load-stores.sh. Then the Track 2 switch, as a config/env change in a second small cycle only if P1-a passes its live tests.

P15-R3. Experiment manifests. Each experiment (A, D, E, F, and B if run) has a committed JSON manifest under experiments/manifests/ with approval: a committed releases/approvals/dev-experiment-<id>.md (mine), resource limits, a cost estimate, and the stop conditions. run-experiment.sh refuses unapproved manifests (already built). Raw output goes to ~/scholarchain-runs/phase-15/ and is copied immutably into evidence/ by collect-evidence.sh with SHA256SUMS. Plots and tables come from committed scripts (Python with pinned versions, or Scala) that read only the raw data; the outputs go under experiments/results/.

P15-R4. Timestamps: all metrics in UTC ISO-8601 with the same clock source, aligned on CloudWatch metric periods (60 s); the load generator logs per-request UTC timestamps.

P15-R5. Honesty rules: report every run, including failed and partial ones, with its reason; never re-run silently; no tuning mid-experiment; state the data scale honestly (a bounded slice, not full DBLP).

P15-R6. Human-run steps: I run every AWS-mutating or paid step outside Claude Code: load-stores.sh, run-bounded-pipeline.sh, run-experiment.sh, aws ecs stop-task, the Container Insights toggle if it is a CLI step, and deploys. Neptune is currently STOPPED: tell me when to start it (about 10 minutes). Give me commands in the same unwrapped style as Phase 14, with one variable-free approval command per record (no reliance on earlier shell variables).

P15-R7. Budget. AWS spend so far: about $1.25 conservative (I will put in the Billing figure); the spend limit is $24; the project target is at most $20 total. Phase 15 allowance: at most $6 AWS (EMR A plus B if run, the extra Fargate tasks, Container Insights, NAT data) and at most $1 external APIs (at most 20 full queries; Voyage $0, using the cache). Estimate before each run; stop if the ledger projection exceeds the allowance.

P15-R8. Results: experiments/results/summary.md (each experiment's question, setup, results, plots, cost, limitations, deviations B and C), plus the plots. These feed Phase 16 and the final report.

Deliverables in docs/agent-runs/phase-15/: prompt.md, standing-instructions.md, plan.md, human-rulings.md, review-report.md, repair-log.md, cost-ledger.md, phase-close-report.md, phase-15-status.md, the work-order files and reports; plus experiments/manifests/*, experiments/results/*, load-tests/*, the evidence directory, the deployment and load records. Do not commit, tag, push, or run AWS-mutating or paid steps. I write human-gate.md.