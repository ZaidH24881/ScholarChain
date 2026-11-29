# ScholarChain evaluation: entry page

Author: Zaid Haidry, zhaid3@uic.edu, CS441, UIC. Phase 17, work order 02.

This page is an index, not a copy (ruling P17-R3). The authoritative texts are:

- [experiments/results/summary.md](../experiments/results/summary.md): Phase 15 experiments A to F (EMR baseline, stores, query load, failure and recovery, retrieval modes), with every run, failure and cost estimate.
- [experiments/results/evaluation.md](../experiments/results/evaluation.md): Phase 16 evaluation groups 1 to 7 (entity resolution, graph correctness, retrieval, answer quality, performance, the agentic factory, reproducibility), each with Measured, Interpretation, Threats to validity and Missing data.
- [experiments/results/evaluation-summary.md](../experiments/results/evaluation-summary.md): a one-page summary of the Phase 16 groups.
- [experiments/results/tables.md](../experiments/results/tables.md): the tables written by `derive.py`.

If this page and those files disagree, those files win.

## Methods, one paragraph per group

**1. Entity resolution.** 282 queue rows from a stratified sample of candidate pairs; 193 labelled by one human annotator, 175 decided after five label corrections. The served policy er-v3 and the EMR policy er-v4 are scored on the same test split (author mentions, n = 85 decided pairs), unweighted and stratum-weighted, with bootstrap and Wilson intervals ([evaluation.md](../experiments/results/evaluation.md), section 1).

**2. Graph correctness.** A script recomputes coauthor edges, joint counts and gold values from the authored-works export, checks endpoints, duplicates and orphans, and audits 40 sampled all-years coauthor edges against DBLP records (seed 20261124) (section 2).

**3. Retrieval.** Experiment E ran 10 benchmark questions in three modes (graph-only, s3-vectors-only, fused) locally on image-standin with gold query plans and no LLM; Phase 16 scored Recall@K and MRR with and without self-hits (section 3; [summary.md](../experiments/results/summary.md), experiment E).

**4. Answer quality.** Two local runs of 15 questions (30 full queries, claude-haiku-5-5, prompt answer-synthesis-v4), scored on answer and abstention decisions, verifier claim support, and a recheck of kept claims; plus the 5 deployed smoke answers as a separate sample; plus one blind human rating of 10 answers (section 4).

**5. Performance and elasticity.** Experiment D (closed loop, 1, 10, 25 and 50 clients, graph routes, CPU target tracking on the graph service) and experiment F (one graph task stopped under 5 clients), re-derived with iid and block bootstrap intervals (section 5).

**6. Agentic factory.** A partial transcription of the phase records into a ledger (1,565 rows): first-pass acceptance by agent, refusal rows recounted into true violations, guard false positives, guard malfunctions and undetermined, and a human spot-check of 76 of 144 sampled rows with an AI assistant (section 6).

**7. Reproducibility.** A clean clone of tag phase-15 running `scripts/check.sh`, the derive script in the clone, the local-to-EMR Hadoop and Spark comparison, and the deploy-to-approval checksum chain (section 7).

## Raw data

| Data | Location | Checksums |
|---|---|---|
| Experiment D raw | [experiments/d-query-load/raw/](../experiments/d-query-load/raw/) | gzip log sha256 c249a61a...8db6 ([summary.md](../experiments/results/summary.md), Reproduction) |
| Experiment F raw | [experiments/f-failure-recovery/raw/](../experiments/f-failure-recovery/raw/) | `requests.jsonl` sha256 540aaf8b...1245 (same) |
| Experiment E raw | [experiments/e-retrieval-modes/raw/](../experiments/e-retrieval-modes/raw/) | `provenance.md` in the run directory |
| Phase 16 raw, groups 1 to 6 | [experiments/p16-er/raw/](../experiments/p16-er/raw/), [p16-graph/raw/](../experiments/p16-graph/raw/), [p16-retrieval/raw/](../experiments/p16-retrieval/raw/), [p16-answers/raw/](../experiments/p16-answers/raw/), [p16-performance/raw/](../experiments/p16-performance/raw/), [p16-factory/raw/](../experiments/p16-factory/raw/) | freeze manifest [p16-evaluation.json](../experiments/evaluation/p16-evaluation.json), sha256 a75ddf5a4dd409c698e33aaf35a110b713c75b51ae3daf0a5d89e403670b2d61; tag phase-16-raw at 04c0341 |
| Derived tables | [experiments/results/*.csv](../experiments/results/) (27 files from `derive.py`, plus the `p16-*` CSVs) | |
| Pipeline, load and deploy records | [releases/pipeline-runs/](../releases/pipeline-runs/), [releases/load-runs/](../releases/load-runs/), [releases/deployments/](../releases/deployments/) | sha256 values inside each record |
| Evidence copies | [evidence/20261122T005935Z-7fcb210ff858](../evidence/20261122T005935Z-7fcb210ff858/SHA256SUMS), [evidence/20261123T092545Z-5302d996b9b0](../evidence/20261123T092545Z-5302d996b9b0/SHA256SUMS), [evidence/20261124T210242Z-582e1623fb6a](../evidence/20261124T210242Z-582e1623fb6a/SHA256SUMS) | each directory's `SHA256SUMS`; Phase 14 SHA256SUMS sha256 b3dbd2dd... ([Phase 14 close](agent-runs/phase-14/phase-close-report.md)); Phase 15 SHA256SUMS sha256 cf5a6294... ([Phase 15 gate](agent-runs/phase-15/human-gate.md)) |

Outside Git (named in the texts, not reproducible from the repository alone): the human's run logs under `~/scholarchain-runs/phase-15/` and `phase-16/`, `target/` (E's inputs, the local pipeline runs), and `~/scholarchain-exp-a`.

## Headline numbers

Each number is copied from the linked file, not recomputed.

| Group | Headline | Source |
|---|---|---|
| ER | er-v3 test precision 1.0000 of 29 (Wilson 0.8830 to 1.0000), recall 0.5686 of 51; er-v4 recall 0.5490 | [p16-er-metrics.csv](../experiments/results/p16-er-metrics.csv) |
| Graph | 39 MATCH, 0 MISMATCH, 2 not recomputable (15 subset questions); 40 of 40 audited edges pass; 29 of 20,977 nodes orphans | [p16-graph-gold-recompute.csv](../experiments/results/p16-graph-gold-recompute.csv), [p16-graph-provenance.csv](../experiments/results/p16-graph-provenance.csv), [p16-graph-integrity.csv](../experiments/results/p16-graph-integrity.csv) |
| Retrieval | gold units beyond the query's own document: 0 of 7 in all three modes; vectors-only 6 of 7 with self-hits | [p16-retrieval.csv](../experiments/results/p16-retrieval.csv) |
| Answers | 18 of 30 answered; claim support 48 of 94 = 0.5106 (0.3491 to 0.6709); false abstention 4 of 22; false answer 0 of 8; both runs `passed=false` | [p16-answers-metrics.csv](../experiments/results/p16-answers-metrics.csv) |
| Deployed answers | 5 smokes, 0 fully verified | [p16-answers-deployed.csv](../experiments/results/p16-answers-deployed.csv) |
| Load (D, c50) | 289.63 rps, p50 30.67 ms, p95 92.50 ms, p99 213.26 ms, 0 errors of 104,296 | [p16-perf-levels.csv](../experiments/results/p16-perf-levels.csv), [http-load-phases.csv](../experiments/results/http-load-phases.csv) |
| Elasticity (D) | graph service 1 to 2 to 3, then 3 to 2 to 1; effect 38.7, 38.7, 0.9, 0.9 s | [scaling-events.csv](../experiments/results/scaling-events.csv), [p16-perf-scaling.csv](../experiments/results/p16-perf-scaling.csv) |
| Recovery (F) | client-visible outage 183.5 s; first new 200 178.1 s after the replacement launched | [p16-perf-recovery.csv](../experiments/results/p16-perf-recovery.csv), [recovery.csv](../experiments/results/recovery.csv) |
| Factory | first-pass 90 accepted, 79 not, 94 unknown (263); refusal rows 207: true 5, false positive 82 (81 to 84), malfunction 10, undetermined 110 | [p16-factory-first-pass.csv](../experiments/results/p16-factory-first-pass.csv), [p16-factory-violations.csv](../experiments/results/p16-factory-violations.csv) |
| Reproducibility | clean clone of phase-15: 1,990 passed, 1 skipped of 1,991; Hadoop counters 390 of 390; J07 tables 28 of 28 with run IDs masked | [evaluation.md](../experiments/results/evaluation.md), section 7; [emr-counter-comparison.csv](../experiments/results/emr-counter-comparison.csv), [emr-hash-comparison.csv](../experiments/results/emr-hash-comparison.csv) |

## Plots

- [latency-d-query-load-20261124t053839z-efed1b81a3dd.svg](../experiments/results/latency-d-query-load-20261124t053839z-efed1b81a3dd.svg)
- [timeline-d-query-load-20261124t053839z-efed1b81a3dd.svg](../experiments/results/timeline-d-query-load-20261124t053839z-efed1b81a3dd.svg)
- [latency-f-failure-recovery-20261124t100254z-29f2de7b2c5e.svg](../experiments/results/latency-f-failure-recovery-20261124t100254z-29f2de7b2c5e.svg)
- [timeline-f-failure-recovery-20261124t100254z-29f2de7b2c5e.svg](../experiments/results/timeline-f-failure-recovery-20261124t100254z-29f2de7b2c5e.svg)

No plot exists for experiments A or E or for the Phase 16 groups ([summary.md](../experiments/results/summary.md), Reproduction).

## Uncertainty

- **Every run is a single run**, except group 4 (two repeats). Intervals cover sampling only, not run-to-run variation.
- Bootstrap intervals: 1,000 resamples, seed 20261124, percentile 95%. Units: labelled pairs (ER), sampled edges (graph), questions (retrieval, answers, both repeats in one cluster), requests and 10 s windows (performance). Wilson intervals for proportions; none for factory n below 5 ([evaluation.md](../experiments/results/evaluation.md), Methods appendix).
- Zero-width bootstrap intervals appear wherever no error was observed; read the Wilson interval beside them.
- Percentile methods differ by script (nearest rank, order statistics, linear interpolation; review finding m4).
- Experiments B and C, D at 100 clients, Neptune query latency, vector-query latency and server-side LLM latency have no measurement and so no interval.

## Threats to validity (summary; details in the linked texts)

- Graph and evidence readers on **image-standin** in D and F: no Neptune latency; E ran locally on image-standin; answer runs ran locally, not on aws-hybrid.
- **One subject** (Mengying Zhao) for every named question; gold values copied from the same run, so agreement is a consistency check; the question set was used in Phase 9 development and is not held out.
- **One annotator** for ER labels; the five corrections favour the policy; the test split was reused in development.
- Retrieval has **one query vector** (a stored profile), so every gold-unit hit is a self-hit; no ranking quality is shown.
- One client host, unknown host-to-AWS clock offset, closed-loop load with think time.
- The factory figures are a partial transcription, lower bounds, classified by one agent and reviewed by an agent in part; the spot-check is human plus LLM-assisted and not a random sample.
- Costs are **estimates**; Billing shows credits, about 0, which is not the gross cost.

## Not run or not implemented

Experiment B (EMR managed scaling) not run; experiment C not run (no SQS consumer); D at 100 clients not run; OpenSearch not deployed; EMR hadoop-001 and store load 01 failed and are kept in the record ([summary.md](../experiments/results/summary.md), All runs).
