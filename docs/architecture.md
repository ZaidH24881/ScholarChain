# ScholarChain architecture

Author: Zaid Haidry, zhaid3@uic.edu, CS441, UIC. Written in Phase 17 (work order 02) from committed records; every status links its source. Values that no committed file holds are marked NOT RECORDED.

Related documents: [README](../README.md), [data lineage](data-lineage.md), [threat model](threat-model.md), [service limits](service-limits.md), [evaluation](evaluation.md), [API reference](api.md), [runbook](runbook.md), [reproduction guide](reproduce.md), [agent ownership map](agents.md) (owned by `factory-engineer`, referenced and not rewritten here), [final report](../reports/final-report.md).

## 1. What is deployed and what is not

| Component | State at the final deploy (deploy 03, commit 8ba39db) | Source |
|---|---|---|
| Query service (ECS Fargate, ARM64) | Deployed, serving backend `aws` (startup line `aws-hybrid`, "graph=neptune vectors=s3-vectors analytics=image"); the startup line is in the human's message only | [deploy 03 report](../releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md), section 5; [dev.tfvars](../infra/terraform/environments/dev.tfvars) line 50 |
| Graph and evidence reader services | Deployed, serving backend **`image-standin`** (the run baked into the image), not Neptune | [dev.tfvars](../infra/terraform/environments/dev.tfvars) lines 56-57; deploy 03 report, "Plan changes" |
| Neptune (db.t4g.medium, engine 1.4.8.1) | Deployed and loaded with run-038f46c4fec96549c8eff2ff2e90d2d7; read by the query service only | [Phase 14 close](agent-runs/phase-14/phase-close-report.md); [load record](../releases/load-runs/dev-run-038f46c4fec96549c8eff2ff2e90d2d7.json) |
| DynamoDB (16 on-demand tables) | Deployed and loaded (analytics tables); the `query-records` table holds evidence and explain records (`request_records = "dynamodb"`) | [dev.tfvars](../infra/terraform/environments/dev.tfvars) line 58; [storage contract](../modules/storage/docs/storage-contract.md), section 3.4 |
| DynamoDB `service-jobs` and `idempotency-keys` | Tables exist, **not used by deploy 03**: jobs and idempotency keys are held in memory per task (`Stores.inMemory` in [Composition.scala](../modules/services/src/main/scala/scholarchain/services/Composition.scala); [Main.scala](../modules/services/src/main/scala/scholarchain/services/Main.scala) builds `Stores.inMemory(rc, clk).copy(shared = shared)`) | code read 2026-11-25; dev.tfvars lines 38-44 ("the request-state stores are in memory") |
| S3 Vectors (5 indexes, dimension 1024, cosine) | Deployed, loaded with 6,039 vectors (load rerun), queried at runtime by the query service | [summary](../experiments/results/summary.md), Track 2; smoke 03 |
| S3 data lake (7 buckets) | Deployed | [Phase 12 close](agent-runs/phase-12/phase-close-report.md), section 1 |
| EMR transient clusters (emr-spark-8.0.0) | Created by the human-run `scripts/run-bounded-pipeline.sh` with `emr create-cluster`; terminate after the run | [run-bounded-pipeline.sh](../scripts/run-bounded-pipeline.sh) step 10; [pipeline runs](../releases/pipeline-runs/) |
| Step Functions state machine for transient EMR | Defined in Terraform (workflow module, Phase 12); **the recorded EMR runs did not use it** (the script calls `create-cluster` directly) | Phase 12 close, section 1; run-bounded-pipeline.sh |
| OpenSearch | **Not deployed** (optional, cut) | [Phase 16 close](agent-runs/phase-16/phase-close-report.md) |
| SQS embedding queue and worker | **Not implemented**: no SQS consumer exists; embeddings were produced offline with a cache | [summary](../experiments/results/summary.md), experiment C; dev.tfvars line 44 |
| EMR managed scaling | **Not run**: experiment B was not run (justified deviation) | [summary](../experiments/results/summary.md), experiment B |
| CloudWatch alarms and dashboard | Deployed; 10 of 10 listed alarms not active at smoke 03 | deploy 03 report, section 7 |

## 2. Build-time architecture: the agentic factory

The code, infrastructure and documents were produced by a hub-and-spoke set of Claude Code subagents under a constitution ([CLAUDE.md](../CLAUDE.md), [agents.md](agents.md)). The main session is the orchestrator; it writes work orders and routes them to exactly one owning roster agent. Subagents never call each other. Hooks in `.claude/hooks/` enforce ownership, block dangerous commands, and refuse to stop while tests are stale. The human ratifies constitutional changes, approves plans and runs, and personally executes every AWS-mutating script outside Claude Code.

```mermaid
flowchart LR
  H[Human architect] -->|phase prompt, rulings| O[Orchestrator: main session]
  O -->|one work order| A[Roster agent, 18 roles]
  A -->|final report| O
  A -. every tool call .-> HK{{Hooks: guard-dangerous, guard-paths, verify-tests-ran}}
  HK -->|allow| FS[(Owned files only)]
  HK -->|deny, verbatim refusal| A
  O -->|review work order| CR[code-reviewer, read-only]
  O -->|test work order| TE[test-engineer]
  CR -->|APPROVE or REQUEST_CHANGES| O
  O -->|repair work order| A
  O -->|close report| G[Human gate: human-gate.md]
  G -->|commit, ratify, fresh session| H
  H -->|runs outside Claude Code| SCR[deploy.sh, run-bounded-pipeline.sh, run-experiment.sh, load-stores.sh, cleanup.sh]
```

Why this design: one owner per artifact makes every change attributable and reviewable; a reviewer without write tools cannot approve its own fixes; hooks turn written rules into refusals that cannot be argued with in the session; and keeping the AWS-mutating scripts human-run makes spend and destructive actions a human decision. The cost is friction: in the Phase 16 recount, 82 of 207 counted refusal rows were guard false positives and 110 were undetermined ([evaluation](../experiments/results/evaluation.md), section 6).

### sbt modules and the release path

```mermaid
flowchart TB
  core[core: records, IDs, contracts, config]
  er[entity-resolution] --> core
  hadoop[hadoop: MapReduce J01-J07] --> core
  hadoop --> er
  spark[spark: graph analytics] --> core
  storage[storage: S3, Neptune, DynamoDB, S3 Vectors adapters] --> core
  rag[rag: Graph-RAG runtime] --> core
  rag --> storage
  services[services: REST routes] --> core
  services --> rag
  services --> storage
  hadoop -. versioned files only .-> spark
```

Hadoop and Spark exchange data only through versioned files described by `core` contracts ([CLAUDE.md](../CLAUDE.md), Module dependency boundaries). Hadoop and Spark libraries are `Provided` because EMR supplies them.

```mermaid
flowchart LR
  C[sbt check / scripts/check.sh] --> P[scripts/package.sh: image linux/arm64 + package manifest]
  P --> PL[scripts/plan.sh: saved plan, clean tree]
  PL --> AP[Human approval record releases/approvals/dev-plan-sha12.md]
  AP --> VR[scripts/verify-release-tree.sh]
  VR --> D[Human runs scripts/deploy.sh]
  D --> R[releases/deployments/*.json + deploy-engineer report]
  R --> S[scripts/smoke-test.sh]
```

The release tree rule and the exit codes are in [agents.md](agents.md) ("Release tree rule") and [reproduce.md](reproduce.md), section 5.

## 3. Runtime architecture

```mermaid
flowchart LR
  U[Client with X-Api-Key] -->|HTTPS| AGW[API Gateway HTTP API, throttled]
  AGW -->|VPC link| CM[Cloud Map service discovery]
  subgraph VPC [VPC, private subnets, us-east-2]
    CM --> Q[query service, ECS Fargate ARM64, backend aws-hybrid]
    CM --> GS[graph service, 1-3 tasks, image-standin]
    CM --> EV[evidence service, 1-3 tasks, image-standin]
    Q --> NEP[(Neptune db.t4g.medium)]
    Q --> SV[(S3 Vectors, 5 indexes, 1024-dim)]
    Q --> DDB[(DynamoDB query-records)]
    EV --> DDB
    Q --> S3[(S3 data lake)]
    Q --> NAT[NAT gateway]
    EMR[EMR transient cluster, emr-spark-8.0.0] --> S3
  end
  NAT --> ANT[Anthropic API: claude-haiku-5-5]
  NAT --> VOY[Voyage API: voyage-4-lite]
  Q -. logs, metrics .-> CW[CloudWatch alarms and dashboard]
  GS -. CPU target tracking .-> CW
  SF[Step Functions state machine, defined, not used by recorded runs] -.-> EMR
```

Notes on the diagram, all from records:

- The graph and evidence services read the run baked into the image, not Neptune ([dev.tfvars](../infra/terraform/environments/dev.tfvars)). Experiments D and F therefore measured the image-standin readers, and "D and F graph-route results are not Neptune results" ([summary](../experiments/results/summary.md), Scope).
- The query service in deploy 03 uses `semanticQueryVectors=stored-document`: the stored profile vector of the first resolved researcher is the query vector; no question embedding is made at runtime ([deploy 03 report](../releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md), "What this says about Track 2"). Voyage is reached only if query embeddings are enabled, which deploy 03 does not do; this is my reading of that setting, not a recorded network trace.
- API Gateway integration timeout is set to 29,000 ms ([runtime main.tf](../infra/terraform/modules/runtime/main.tf) line 607, [readers.tf](../infra/terraform/modules/runtime/readers.tf) lines 249 and 263); the service's own synchronous deadline is 15,000 ms ([scholarchain-reference.conf](../modules/core/src/main/resources/scholarchain-reference.conf) line 287). Smoke 03's POST returned 504 DEADLINE_EXCEEDED for that reason, and the answer came from the first job poll.
- Reader throttling: burst 300, rate 300 per second (dev.tfvars lines 64-65); reader autoscaling 1 to 3 tasks at 50% CPU (lines 60-63); query service fixed at 1 task (lines 47-48) because its job and idempotency stores are in memory.

## 4. Data pipeline

```mermaid
flowchart LR
  DB[DBLP XML 2026-11-01 slice] --> J01
  OA[OpenAlex API 2026-11-12] --> J02
  CR[Crossref API 2026-11-12] --> J02
  OR[ORCID PDF 2026-10-13] --> J02
  subgraph HADOOP [Hadoop MapReduce on EMR or local]
    J01[J01 dblp-extract] --> J03[J03 identifier-extract]
    J02[J02 source-normalize] --> J03
    J03 --> J04[J04 blocking]
    J04 --> J05[J05 candidate-features]
    J03 --> J06[J06 team-expansion]
    J05 --> J07[J07 export]
    J06 --> J07
  end
  J07 --> ER[Entity resolution: er-v3 served, er-v4 on EMR run]
  ER --> SP[Spark graph build and analytics]
  J07 --> SP
  SP --> EX[Export tables + load manifest]
  EX --> NEPL[(Neptune bulk load)]
  EX --> DDBL[(DynamoDB analytics tables)]
  EX --> SVL[(S3 Vectors from the offline embedding cache)]
  EX --> IMG[Image-baked copy for image-standin]
```

The job names and their order J01 to J07 are from the EMR run record; the arrows between individual jobs are a simplified reading, not a recorded dependency graph. The job order and counters of the EMR run are in [summary](../experiments/results/summary.md), experiment A. The full trace from source to answer is in [data-lineage.md](data-lineage.md).

## 5. Why each major technology is used

- **Hadoop MapReduce for raw processing.** DBLP XML parsing, normalization, blocking and pair expansion are record-at-a-time transforms with large shuffles (J04 shuffled 32,739,484 bytes on the bounded slice, [summary](../experiments/results/summary.md)). MapReduce gives counters, explicit reject outputs and deterministic per-key reduction, and the counters made the local-to-EMR comparison possible (390 of 390 counter comparisons equal).
- **Spark for graph analytics.** Components, label-propagation communities, bridge measures and k-core iterate over the whole edge set; Spark keeps that in memory across 2,200 jobs in one run (exp-a-spark-001). The DataFrame and Java APIs are used because Scala-specific Spark APIs do not compile under Scala 3 ([CLAUDE.md](../CLAUDE.md), Runtime platform invariants).
- **EMR transient clusters.** The batch work runs a few minutes per run (Hadoop step 788.1 s, Spark step 670.1 s), so a cluster that exists only for the run bounds cost; idle cost is zero between runs.
- **Neptune.** Path, neighbor and window queries are graph traversals; a graph store answers them by template without loading the whole graph into the service. Deterministic graph facts must come from a graph or metric store, never from vector similarity ([CLAUDE.md](../CLAUDE.md), Provenance).
- **DynamoDB.** Key-value reads of precomputed metrics and of evidence and explain records by ID, with conditional writes and TTL; on-demand billing fits a bursty, low-volume course workload.
- **S3 Vectors.** Semantic context needs nearest-neighbor search over 1024-dimension embeddings with source-pointer metadata; S3 Vectors provides it without a running cluster, unlike OpenSearch, which was not deployed.
- **ECS Fargate on ARM64 behind an HTTP API.** Three independently deployable services without servers to manage; ARM64 is the cheaper Fargate architecture and matches the arm64 image built by `dockerLocal`. The HTTP API with a VPC link and Cloud Map avoids a load balancer charge ([runtime main.tf](../infra/terraform/modules/runtime/main.tf) comment at line 581).
- **Anthropic API (claude-haiku-5-5).** Used for planning and answer synthesis; the instructor guidance allows the Anthropic API when the Bedrock quota is not raised ([instructor approvals](spec/instructor-approvals.md)). Every model output is validated against a versioned JSON schema and every claim is verified deterministically against evidence.
- **Terraform.** All AWS infrastructure is reviewable code with a saved, checksummed plan that the human approves before any apply.

## 6. Known architectural limits

- Readers on image-standin; the Neptune read path is exercised only by the query service, by one smoke query (smoke 03) and one F query ([summary](../experiments/results/summary.md), Limits).
- Query service at one task with in-memory job and idempotency stores; a restart loses jobs and replay protection ([storage contract](../modules/storage/docs/storage-contract.md), section 3).
- Graph and evidence share the query task role and security group (accepted deviation, [summary](../experiments/results/summary.md), Accepted deviations).
- EMR 10-minute idle termination may not work without a public endpoint (same table).
- The EMR-created endpoint vpce-0546ed2ed603baaf0 is outside Terraform and left for cleanup ([Phase 15 cost ledger](agent-runs/phase-15/cost-ledger.md)).
