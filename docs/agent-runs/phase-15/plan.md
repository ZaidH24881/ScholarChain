# Phase 15 plan (orchestrator, 2026-11-23T23:54Z; target close 2026-11-24 12:00 CST = 18:00Z)

## Findings that shape the plan (read from the repository)
- F-a. API Gateway throttles at 10 rps, burst 20 (infra/terraform/variables.tf:519-529). Experiment D would measure 429s, not scaling. Fix: per-route throttle for the graph and evidence routes only; the LLM query route keeps 10/20.
- F-b. Neptune is in private subnets, so `sbt storageAwsLive` on the Mac cannot reach it. DynamoDB and S3 Vectors live tests run from the Mac (human); the Neptune live check runs inside the VPC as a one-off task (`verify-stores`). This is a stated substitution for the Neptune half of P1-a's "storageAwsLive" evidence.
- F-c. Evidence and explain records live in the query task's memory (services Ports.scala), so a separate evidence service could not serve them. They are written through to the existing DynamoDB table `query-records`, which the evidence service reads. No new table. This also closes "DynamoDB stores run or query state".
- F-d. New tasks take about 120-150 s to load the baked run. Cloud Map would route to them before they are ready. graph and evidence get a container health check on /readyz plus a Cloud Map custom health check, so only healthy tasks should be discovered (to be confirmed live; any scale-out 503s are reported).
- F-e. Target-tracking scale-in uses an AWS-managed low alarm of about 15 one-minute points; a short cooldown does not shorten it. Cooldown phase: 40 minutes.
- F-f. ER runs between Hadoop and Spark and has no cluster job. Spark refuses decisions made for another Hadoop run ID. Experiment A is therefore: EMR Hadoop, download j07-export, local `DecisionExportMain` with the recorded adjudications (no LLM call), upload, EMR Spark. Two transient clusters.
- F-g. Query embeddings are disabled at runtime, so vector retrieval returns nothing in an answer today. P1-a uses the subject's STORED vector from S3 Vectors as the query vector ($0 Voyage), a disclosed choice ("documents-as-query").
- F-h. No agent may execute files under load-tests/ or experiments/ (script authority). The human runs the load generator (through run-experiment.sh) and the derivation script. No constitutional change is needed.

## Task count evidence (P0-b choice)
Container Insights stays OFF. Evidence: (1) run-experiment.sh polls `ecs describe-services` desired/running/pending every 15 s during the window; (2) Application Auto Scaling activities; (3) ECS service events; (4) the SampleCount of AWS/ECS CPUUtilization per minute, which we expect to equal the running tasks (checked against (1)). All free. The running-below-desired alarms use (4), treat-missing as breaching.

## Deviations already known
B (P2, conditional) and C (cut, per ruling); Neptune live test in-VPC (F-b); documents-as-query (F-g); LLM-free load (ruled).

## Work orders, owners, estimates
| WO | Owner | Content | Est. | sbt slot |
|---|---|---|---|---|
| 01 | factory-engineer | State-read guard, limitation 19 (P0-a) | 60 min | no |
| 02 | infra-engineer | collect-evidence secret screen (CF 34); scripts/load-stores.sh | 90 | no |
| 03 | infra-engineer | Terraform: 3 services, routes, scaling, alarms, dashboard, loader task settings | 120 | no |
| 04 | infra-engineer | run-bounded-pipeline.sh: slice inputs, Spark stage, counters | 90 | no |
| 05 | infra-engineer | run-experiment.sh: `http-load` kind, task-count poller, manifest schema hook | 90 | no |
| 06 | domain-engineer | Core config keys (prep-interfaces section 1) | 30 | 1st |
| 07 | storage-engineer | Loader and verify subcommands' library; DynamoDB request records; hybrid AWS reads | 150 | 2nd |
| 08 | rag-engineer | Port-typed runtime reads; stored-document query vectors; retrieval-mode metrics tool (E) | 90 | 3rd |
| 09 | service-engineer | Role groups; DynamoDB records wiring; aws backend; `load-stores`/`verify-stores` subcommands | 120 | 4th |
| 10 | experiment-engineer | load generator, schema additions, manifests A/D/E/F (B drafted), derivation scripts | 120 | no |
| 11 | code-reviewer | Review of the whole prep diff (max 3 repair rounds) | 45 | no |
| 12 | documentation-engineer | reproduce.md, script exit codes, deviations, limitations | 45 | no |
| 13 | deploy-engineer | Command sheets; release-tree check; verification | 45 | no |
| 14 | test-engineer | Only if review asks for a cross-module test | 30 | 5th |
| 15 | deploy / experiment engineers | Verify runs; derive results; summary.md | 120 | no |

Work orders 01 to 05 and 10 run in parallel (different files); 06 to 09 share the sbt slot in order and may write code while waiting.

## The ONE consolidated deploy cycle (P15-R2)
prep commit (H) -> releasable package (H) -> plan 01 for phase 15 (H) -> approval record (H) -> verify-release-tree (agent) -> dry run (H) -> deploy (H) -> readiness of 3 services -> smoke (H) -> load-stores (H). The Track 2 switch is a second cycle (one tfvars change) only if the live checks pass by Tue 10:00 CST.
Plan counts: predicted by WO 03 before any plan; any unexplained replace stops.

## Timeline (CST; agents never wait for approval between rows)
| When | What |
|---|---|
| Mon 18:20-22:00 | WO 01-10 |
| 22:00-23:30 | full `sbt check` / check.sh, review, repairs; READY-FOR-PREP-COMMIT |
| 23:30-01:30 | H: commit, package, plan, approve, dry run, deploy, smoke; Neptune started before load-stores |
| 01:30-03:00 | H: load-stores; verify-stores; EMR A (Hadoop, ER, Spark) |
| overnight or 07:00 | H: experiment D (about 70 min incl. cooldown), then F and E |
| by 10:00 | Track 2 decision |
| 10:00-12:00 | Derivation, summary, evidence, close |

## Human-run steps
- H0 (now, 10 s): build standing-instructions.md; my shell redirect was refused (refusals.md row 1). In your own terminal:
```
cd /Users/zaidhaidry/ScholarChain && cp docs/agent-runs/phase-14/standing-instructions.md docs/agent-runs/phase-15/standing-instructions.md && printf '\n\n## Phase 15 human rulings (2026-11-23, verbatim from phase-15/prompt.md)\n\n' >> docs/agent-runs/phase-15/standing-instructions.md && sed -n '/^=== Human rulings for Phase 15/,$p' docs/agent-runs/phase-15/prompt.md >> docs/agent-runs/phase-15/standing-instructions.md && tail -3 docs/agent-runs/phase-15/standing-instructions.md
```
- H1 cost: put the Billing month-to-date figure into docs/agent-runs/phase-15/cost-ledger.md.
- H2 prep commit, package, plan, approval, dry run, deploy, smoke (exact commands from WO 13).
- H3 Neptune start (CORRECTED after WO 12): start it before `scripts/plan.sh`, deploy and smoke. A stopped cluster cannot be modified and smoke-test.sh requires status `available`. My earlier statement that it was not needed was wrong. Stop again after experiments if Track 2 is off.
- H4 load-stores; live tests; H5 pipeline approval record and EMR A (two runs plus the local ER step); H6 experiment approvals and runs D, F, E; H7 stop-task in F; H8 derivation script, collect-evidence.

## Stop conditions
P15-R0 only: time-box exceeded by 50%, decision outside the rulings, spend beyond R7, unlisted constitutional change.
