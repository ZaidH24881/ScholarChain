# Template for human-gate.md (orchestrator draft; not a decision)

Prepared 2026-11-24 about 20:30Z, before E, derive.py, the summary and the evidence copy finished. Everything below the marker is proposed text. The human copies it, fills every `<<...>>`, strikes what they do not agree with, and signs. A `<<` left in human-gate.md means it is not finished.

<!-- GATE START -->
# Phase 15 human gate: run the data pipeline and elasticity experiments

Date: 2026-11-24
Decision: <<ACCEPTED / NOT ACCEPTED>>

## Gate checklist
- At least one scale-out and one scale-in: <<MET / NOT MET>>. Experiment D, graph service: 1 to 2 at 05:59:47Z, 2 to 3 at 06:03:47Z, 3 to 2 at 06:23:24Z, 2 to 1 at 06:25:24Z (Application Auto Scaling, CPU target tracking; scale-outs under load, scale-ins in the zero-client cooldown). Not counted: the evidence pair (02:58:32Z, 03:19:07Z, startup-driven) and the unplanned graph scale-out in F (10:12:47Z).
- Synchronized timestamps: <<MET WITH CAVEAT>>. UTC throughout; two clocks (load-generator host and AWS); their offset was not recorded.
- Raw data preserved: <<MET WITH CAVEAT>>. D (dcccef4) and F (47fd2fc) and E (8c71bb3) committed; evidence directory <<evidence/... , file count, SHA256SUMS sha256>>. Outside Git: the run logs in ~/scholarchain-runs/phase-15 (including D's plain log), target/ (including E's input data), ~/scholarchain-exp-a. The two CloudWatch metrics of the A manifest were not collected.
- Costs and limits stated: <<MET, as estimates>>. No usable Billing figure (credits, about 0); see Cost.
- Failures reported: <<MET>>. experiments/results/summary.md (all runs, failures list), repair-log.md, refusals.md.

## Experiments
- A: exp-a-hadoop-001 FAILED (missing EMR security-group egress); exp-a-hadoop-002 and exp-a-spark-001 PROVEN. Bounded slice, 1 primary and 1 core; no EMR scaling shown. Derived comparison with the local run: Hadoop 390 of 390 counter comparisons match; 28 of 28 J07 tables match with run IDs masked (0 of 28 raw). Spark 4 of 46 tables match, 42 labelled policy difference (er-v4 against the served er-v3), which is no evidence for or against determinism.
- B: NOT RUN, justified deviation: the bounded corpus is too small for managed scaling within budget.
- C: not run, justified deviation (P15-R1): no SQS consumer exists; embeddings are produced offline.
- D: partial (5 of 186,525 requests not 200). Levels 1, 10, 25, 50. Graph-only mix (P15-R21); graph readers were image-standin, so D is not a Neptune result. Not measured: Neptune query, vector-query and server-side LLM latency.
- D, 100 clients: not run; the approved manifest stopped at 50 (P15-R1 made 100 conditional). <<accepted as a deviation / other>>.
- E: exit 0, e-retrieval-modes-20261124t202535z-da95dc40575f, 30 of 30 OK (no error), 6 empty. Gold values: graph-only 25 of 25, vectors-only 0, fused 25. Gold units: 0, 6 and 5 of 7, every one a self-hit. A wiring and consistency check: it shows no vector ranking quality and no gain from fusion. Local, on image-standin (not S3 Vectors or Neptune), no LLM.
- F: partial (4,777 of 21,440 not 200; 4,774 in the induced outage). Graph task stopped; 183.5 s client-visible outage, first 200 178.1 s after ECS launched the replacement. One task minimum, so recovery, not failover. The idempotent replay returned the stored 504.
- Track 2: stores loaded (load 01 FAILED for S3 Vectors, rerun COMPLETE, verified twice); deploy 03 runs the query service as aws-hybrid. Smoke 03: PARTIALLY_SUPPORTED, 1 of 8 claims verified, semanticItems 1 (consistent with a self-match; no verified claim cites it). 0 of 5 smokes fully verified.
- LLM: 12 full queries executed (13 by the load generator's rule), limit 20.

## Deployments
01 1bcef4f, 02 28185d3, 03 8ba39db (digest sha256:57c44467..., verified running). Checks: check-05 and check-06 passed (1,991 tests: 1,990 passed, 0 failed, 1 skipped); check-01 failed and is kept. At da95dc4 nothing had changed since 8ba39db under modules, tests, project, prompts, scripts, infra or build.sbt.

## Execution model
I executed every AWS-mutating or paid step outside Claude Code (P15-R6). Agents held no AWS credentials.

## Ratifications
- Constitutional diff of factory-engineer WO 01 (guard-dangerous.sh, guard-paths.sh, lib-policy.sh, validate-agent-files.sh, hooktest.sh, docs/agents.md limitation 19 and changelog): <<ratified; diff reviewed at summary level, six files in 1bcef4f / not ratified>>. The evidence secret screen is WO 02 (scripts/collect-evidence.sh), not part of this diff. A fresh session follows.
- Rulings P15-R0 to P15-R22, the step 1b decisions, the Spark decision, the E and B decisions of 2026-11-24: <<ratified>>.
- The three deployment reports: <<accepted>>.

## Judgements
- Control rule 12 violations, self-reported, read-only: rows 16, 29, 30, 41; row 28 borderline. P15-R14 noted those known when it was given: <<noted, no action / other>>.
- Refusals and disclosures 43 to 51 (51: totals of a refused command obtained by hand), and the names-only find under infra/terraform: <<noted / other>>.
- D manifest reason wrong (E-5; manifest unchanged, summary corrects it): <<accepted>>.
- Guard broken during WO 01 (I-13; caused by live edits in parallel work): <<noted>>.
- Orchestrator errors E-5, E-6, E-7, P15-7-1, P15-9-1, P15-11-1: <<noted>>.

## Disclosed limitations
Bounded slice, single runs, one environment; graph and evidence readers on image-standin; shared query role and security group for the readers; Neptune and EMR egress to the S3 prefix list; trivy AWS-0104; EMR idle termination may not work without a public endpoint; evidence and explain records expire after 3600 s; deploy 03's startup line is not saved in a file <<unless startup-line-03.txt was saved>>.

## Cost
CUMULATIVE_AWS_SPEND_USD=2.48 (carried, Phase 14 and burn to 00:30Z). Billing shows credits, about 0. Phase 15 estimate: cost-ledger.md, <<S at close>> of the 9.00 allowance (P15-R22, raised from 8.00 of P15-R20). External about $0.04 of $1. Phase 15 cost closes at <<HH:MMZ>>; from then, always-on cost (Neptune, services, NAT, leftover endpoint) is ledgered under Phase 16/17. Neptune is stopped after the demo is recorded. Project target at most $20 and the $24 limit stand.

## Carry-forwards
P15-9-2, 9-3, 9-5, 9-6, 9-7; P15-1-8, 2-3, 2-5, 2-6; answer quality (0 of 5 smokes fully verified); the desired count of the graph service after F; endpoint vpce-0546ed2ed603baaf0 (cleanup.sh); Neptune stop after the demo.

## Sign-off
Signed: <<name, role, date>>
