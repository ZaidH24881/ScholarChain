# ScholarChain

Student: Zaid Haidry, zhaid3@uic.edu. Course: CS441, UIC.

Owner of this file: `documentation-engineer` (Phase 17, work order 01, written 2026-11-26 UTC).
Every number on this page comes from a committed file, which is linked. "NOT RECORDED" marks a
value that no committed file holds. Commands carry a replay status: the phase record that shows
an earlier run, or `HUMAN-REPLAY A<n>` / `L<n>` / `C<n>` for the Phase 17 human steps in
[`docs/agent-runs/phase-17/plan.md`](docs/agent-runs/phase-17/plan.md).

## 1. Project summary

ScholarChain is a Scala 3, Hadoop, Spark, AWS, and Graph-RAG system for scholarly collaboration
analysis. It ingests a bounded slice of DBLP XML plus samples of three enrichment datasets
(OpenAlex, Crossref, ORCID; snapshot
`crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13`). Hadoop MapReduce
on Amazon EMR parses, normalizes, blocks, and expands publications into coauthor-pair
candidates. Entity resolution produces accepted, rejected, unresolved, and conflict decisions.
Spark on EMR builds a temporal weighted coauthorship graph and computes collaboration metrics,
components, communities, a bridge measure (participation coefficient), and k-core. The results
are loaded into Amazon Neptune, Amazon DynamoDB, Amazon S3, and Amazon S3 Vectors. Three ECS
Fargate services (query, graph, evidence) behind API Gateway answer collaboration questions with
evidence IDs and deterministic claim verification. The whole repository was produced by a
controlled agentic workflow of 18 Claude Code subagents with hooks and human gates
([`CLAUDE.md`](CLAUDE.md), [`docs/agents.md`](docs/agents.md)).

Scale actually run (not full DBLP): a 44,564,216-byte DBLP slice; 15,541 canonical researchers
and 5,421 canonical works in the EMR Spark run; 6,039 vectors loaded into S3 Vectors
([`experiments/results/summary.md`](experiments/results/summary.md)).

## 2. Architecture

The full build-time and runtime diagrams are in [`docs/architecture.md`](docs/architecture.md)
(written by work order 02). Overview:

```mermaid
flowchart LR
  subgraph Sources
    DBLP[DBLP XML slice]
    ENR[OpenAlex, Crossref, ORCID samples]
  end
  subgraph EMR["Amazon EMR (emr-spark-8.0.0)"]
    H[Hadoop MapReduce J01-J07]
    S[Spark graph and metrics]
  end
  ER[Entity resolution er-v3 / er-v4]
  subgraph Stores
    N[(Neptune)]
    D[(DynamoDB)]
    O[(S3)]
    V[(S3 Vectors)]
  end
  subgraph ECS["ECS Fargate (ARM64)"]
    Q[query service]
    G[graph service]
    E[evidence service]
  end
  API[API Gateway HTTP API]
  DBLP --> H
  ENR --> H
  H --> ER --> S
  S --> N
  S --> D
  S --> O
  S --> V
  API --> Q
  API --> G
  API --> E
  Q --> N
  Q --> V
  Q --> D
  Q -. LLM claude-haiku-5-5 .-> LLM[(Anthropic API)]
```

As deployed in deploy 03: the query service runs the `aws` (hybrid) backend, graph from Neptune,
vectors from S3 Vectors, analytics from the image; the graph and evidence services run
`image-standin`, which reads baked data in the image, not Neptune
([`releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md`](releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md),
"Plan changes"; [`infra/terraform/environments/dev.tfvars`](infra/terraform/environments/dev.tfvars)).

## 3. Prerequisites with versions

From [`docs/reproduce.md`](docs/reproduce.md), section 2 (observed values are from the Phase 13
`scripts/check.sh` run; the pinned values are enforced by the repository). The full version
record, including Claude Code and the AWS CLI, is [`docs/versions.md`](docs/versions.md).

| Tool | Version | Pinned by |
|---|---|---|
| JDK | 17 (observed 17.0.21+9 Temurin) | JDK guard in `build.sbt`; `javaRelease = "17"` in [`project/Versions.scala`](project/Versions.scala) |
| sbt | 1.13.1 | [`project/build.properties`](project/build.properties) |
| Scala | 3.3.7 | [`project/Versions.scala`](project/Versions.scala) |
| Terraform | 1.17.2 | `required_version` in `infra/terraform/versions.tf` |
| hashicorp/aws provider | 6.70.0 | `versions.tf` and the committed lock file |
| shellcheck | 0.11.0 | not pinned |
| python3 | 3.13.1 (3.9 or newer needed) | not pinned |
| jq | 1.7.1 | not pinned |
| git | 2.50.1 | not pinned |
| bash | 3.2.57 or later | not pinned |
| Docker | 29.4.0, builds `linux/arm64` | not pinned |
| AWS CLI v2 | 2.32.0 or later for `aws login` | not pinned |
| Claude Code | see [`docs/versions.md`](docs/versions.md) | not pinned |
| uv (for the `aws-docs` MCP server) | see [`docs/versions.md`](docs/versions.md) | `uvx awslabs.aws-documentation-mcp-server==1.2.3` in [`.mcp.json`](.mcp.json) |

Run one heavy job at a time on an 8 GB machine: never sbt and Docker together
(`docs/reproduce.md`, section 2, note 3).

## 4. Commands

Full lifecycle, exit codes, and record formats: [`docs/reproduce.md`](docs/reproduce.md). The
commands below are the same commands. "Who" follows the script-authority table in
[`docs/agents.md`](docs/agents.md): scripts with executor `none` run only in the human's own
terminal, outside Claude Code, and refuse to run when `CLAUDECODE` is set. Placeholders in angle
brackets are filled by the human; the account ID is never written here.

| # | Purpose | Command | Who | Replay status |
|---|---|---|---|---|
| 1 | Definition of done | `sbt check` | human or orchestrator (agents run narrow tasks) | archived: `docs/agent-runs/phase-15/sbt-check-01-output.txt`; **A1 PASS (2026-11-29), inside `scripts/check.sh`**: `STEP sbt-check OK`, `check_exit=0` ([`replay-a1-check.txt`](docs/agent-runs/phase-17/replay-a1-check.txt)); **C1 PASS (human-run, started 2026-11-30T02:28:43Z)**: `sbt clean check` in a fresh clone of 9ad911a4f8228ec136464116b5da700550c57aa9, porcelain count 0, Temurin 17.0.21; every alias step `[success]`; nine `Passed: Total` lines sum to 1991 total, 1990 passed, 0 failed, 0 errors, 1 skipped (LocalRuntimeProbeSuite), identical to A1; `[success] Total time: 385 s`, `c1_exit=0` ([`c1-clean-check.txt`](docs/agent-runs/phase-17/c1-clean-check.txt), lines 1-6, 19-77, 115-117, 426-439, 1225-1231) |
| 2 | Format | `sbt fmt` | any owner of Scala files | **A1 PASS (2026-11-29)**: `fmt_exit=0`, no source change ([`replay-a1-fmt.txt`](docs/agent-runs/phase-17/replay-a1-fmt.txt), line 17; the `git status` after it lists only untracked files) |
| 3 | Compile tests | `sbt Test/compile` | any | part of `sbt check`; A1 PASS (row 1) |
| 4 | Full non-cloud validation | `scripts/check.sh` | any (`*`) | archived: `docs/agent-runs/phase-15/check-06-output.txt` (1,990 passed, 0 failed, 1 skipped); clean clone of tag phase-15 exit 0 ([`experiments/results/evaluation.md`](experiments/results/evaluation.md), section 7); **A1 PASS (2026-11-29)**: `RESULT tests total=1991 passed=1990 failed=0 errors=0 skipped=1 (reports: 159)`, `RESULT all gates passed`, `check_exit=0` ([`replay-a1-check.txt`](docs/agent-runs/phase-17/replay-a1-check.txt), lines 3199, 3204, 3209) |
| 5 | Agent-system validation | `bash .claude/hooks/validate-agent-files.sh` | any | **replayed by this work order, 2026-11-26: exit 0**, "630 shell-level passes, 0 shell-level failures", hook tests "545 passed, 0 failed"; **A2 PASS (2026-11-29)**: the same two summary lines ([`replay-a2-validate.txt`](docs/agent-runs/phase-17/replay-a2-validate.txt)), and the three probes blocked ([`replay-a2-probes.txt`](docs/agent-runs/phase-17/replay-a2-probes.txt)) |
| 6 | Package jobs | `sbt packageJobs` | build owner or human | ran inside `scripts/package.sh` for deploy 03; not separately replayed in Phase 17 (A1 replayed `sbt fmt` and `scripts/check.sh`) |
| 7 | Package release image | `scripts/package.sh --env dev --data-run run-038f46c4fec96549c8eff2ff2e90d2d7 --data-run-root target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --data-store target/rag-store-p14 --data-er target/er-decisions/slice-er-v3-adjv2` | `infra-engineer`, `deploy-engineer`, or human | archived: package manifest of deploy 03 (release record above); not replayed in Phase 17 |
| 8 | Terraform format and validate (offline) | inside `scripts/check.sh` gates `terraform-fmt`, `terraform-init` (`-backend=false`), `terraform-validate`, `dashboard-shape`, `query-task-env` | any | archived: check-06; **A3 PASS (2026-11-29)**: `fmt_exit=0`, `init_exit=0`, `validate_exit=0`, and the 3 Terraform test files exit 0 (`test_emr_exit`, `test_dashboard_exit`, `test_query_exit`), provider aws v6.70.0 ([`replay-terraform.txt`](docs/agent-runs/phase-17/replay-terraform.txt)) |
| 9 | Terraform plan (read-only) | `scripts/plan.sh --env dev --phase <NN> --expect-account <12-digit account id>` | human (needs credentials) | archived: `docs/agent-runs/phase-15/plan-summary-03.txt`; **plan 04 (L8, 2026-11-29T04:50:22Z): status OK, `add=0 change=0 destroy=0`, 0 stateful deletes, no IAM changes; `source_git_clean: false`** because the Phase 17 documents were untracked (scripts/plan.sh:227; an output-only difference the live-session sheet accepts) ([`plan-summary-04.txt`](docs/agent-runs/phase-17/plan-summary-04.txt); [`human-rulings.md`](docs/agent-runs/phase-17/human-rulings.md), "Cost ruling") |
| 10 | Approve | human writes and commits `releases/approvals/dev-<plan-sha12>.md` | human only | archived: `releases/approvals/dev-34bf89342946.md` |
| 11 | Release-tree check | `scripts/verify-release-tree.sh --env dev --source-sha <40-hex> --plan-sha256 <64-hex>` | `deploy-engineer`, `infra-engineer` | not recorded for deploy 03 (deploy 03 report, section 1) |
| 12 | Deploy | `scripts/deploy.sh --env dev --plan-file <plan file> --approved-plan-sha256 <64-hex> --package-manifest target/package/<sha12>/package-manifest.json --expect-account <12-digit account id> 2>&1 \| tee ~/scholarchain-runs/<phase>/<utc>-deploy.txt` | human only | archived: deploy 03, exit 0 ([record](releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md)); no deploy in Phase 17 |
| 13 | Bounded data run, dry run (no AWS call) | two valid forms. (a) Clean checkout, no deploy needed: `scripts/run-bounded-pipeline.sh --env dev --cost-ledger docs/agent-runs/phase-17/cost-ledger.md --terraform-outputs scripts/config/terraform-outputs.dev.example.json --dry-run`; it reads the committed example outputs file `scripts/config/terraform-outputs.dev.example.json` (the form of the human replay A4). (b) After a deploy: `scripts/run-bounded-pipeline.sh --env dev --cost-ledger <cost ledger> --terraform-outputs target/deploy/dev-terraform-outputs.json --dry-run`; it reads the outputs file that `scripts/deploy.sh` writes after an apply (the form of [`docs/reproduce.md`](docs/reproduce.md), step 9). With a file, the values come from that file (reproduce.md step 9) | human only | archived: `docs/agent-runs/phase-13/dryrun-run-bounded-pipeline.txt` (that run used the example outputs file and also `--config scripts/config/bounded-pipeline.dev.example.conf`; reproduce.md section 10.1); **A4 (form a, 2026-11-29): steps 00 to 06 OK, then refused by the budget guard, exit 4**: `STEP budget FAIL the run estimate 8 USD exceeds the remaining project budget 5.91 USD (cap 24 - spend 18.09)` ([`replay-a4-pipeline-dryrun.txt`](docs/agent-runs/phase-17/replay-a4-pipeline-dryrun.txt), line 83; the file does not print the exit code, which is from [`human-rulings.md`](docs/agent-runs/phase-17/human-rulings.md), Q7) |
| 14 | Bounded data run, execute (EMR, paid) | `scripts/run-bounded-pipeline.sh --env dev --cost-ledger <ledger> --terraform-outputs target/deploy/dev-terraform-outputs.json --stage hadoop --inputs scripts/config/bounded-pipeline.slice.conf --label <label> --execute --approval-ref releases/approvals/dev-pipeline-<label>.md` | human only, with a committed approval record and a clean tree | archived: [`releases/pipeline-runs/dev-exp-a-hadoop-002.json`](releases/pipeline-runs/dev-exp-a-hadoop-002.json) (proven) and `dev-exp-a-spark-001.json` (proven); `dev-exp-a-hadoop-001.json` FAILED; not rerun in Phases 16 or 17. Final gate "The bounded pipeline can be rerun": MET BY ARCHIVED EVIDENCE, NOT RE-EXECUTED IN PHASE 17: the Phase 15 EMR rerun (exp-a-hadoop-002 + exp-a-spark-001, proven; 390/390 Hadoop counters equal to the local run; Spark 4 of 46 tables equal, 42 a recorded policy difference (er-v4 vs er-v3)) plus LocalBoundedPipelineSuite in the clean check plus the Phase 17 dry run (steps 00 to 06 OK, then refused by the budget guard, exit 4). See [`docs/deliverables.md`](docs/deliverables.md), section 8 |
| 15 | Smoke test (paid query) | `scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json --researcher "Mengying Zhao" --graph-node sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c --expect-sha <40-hex> --expect-digest sha256:<64-hex> --require-query` | human (with `SC_SMOKE_API_KEY`); agents only the read-only form with `--terraform-outputs` or `--http-only` | archived: smoke 03, `RESULT smoke=full` (deploy 03 report, section 6); **smoke 04 (L3, 2026-11-29): `RESULT smoke=full`, `exit=0`; query answered with `verification=PARTIALLY_SUPPORTED` and 8 evidence IDs; alarms PASS (10 alarms); WARN `emr_network_leftovers=1`** ([`smoke-04.txt`](docs/agent-runs/phase-17/smoke-04.txt), lines 135, 151, 171-179) |
| 16 | Query, evidence, explain, graph examples | section 5 below | human | archived: smoke 03 records; **live session 2026-11-29 (L4 to L7): recorded** in [`live-query-01.json`](docs/agent-runs/phase-17/live-query-01.json), [`live-evidence-01.json`](docs/agent-runs/phase-17/live-evidence-01.json), [`live-explain-01.json`](docs/agent-runs/phase-17/live-explain-01.json), [`live-graph-node-01.json`](docs/agent-runs/phase-17/live-graph-node-01.json) (image-standin graph service, not a Neptune read), [`live-dynamodb-01.json`](docs/agent-runs/phase-17/live-dynamodb-01.json), [`live-s3vectors-01.json`](docs/agent-runs/phase-17/live-s3vectors-01.json); section 5 |
| 17 | Collect evidence (local) | `scripts/collect-evidence.sh --phase <NN>` | any (`*`) | archived: `evidence/20261124T210242Z-582e1623fb6a/` (330 files, Phase 15 human gate) |
| 18 | Archive evidence (CloudWatch export, S3) | `scripts/archive-evidence.sh --env dev --evidence-dir evidence/<name> --terraform-outputs target/deploy/dev-terraform-outputs.json --execute` | human only | **no execute run recorded** (no `evidence/*-cloudwatch/` directory exists); dry run archived in `docs/agent-runs/phase-13/dryrun-archive-evidence.txt` |
| 19 | Derive result tables | `python3 -B experiments/scripts/derive.py` | human only (no agent runs Python files) | archived: run of 2026-11-24 20:34:10Z ([`summary.md`](experiments/results/summary.md), Reproduction); **A5 (2026-11-29): PARTIAL (NOT IDENTICAL)**. The bare command gave `derive_exit=0` but changed 7 result files, for two causes: (1) the Experiment A EMR inputs are outside Git and were not passed; (2) derive.py reads the 8 Phase 16 p16-* tool directories as runner runs ([`replay-a5-derive.txt`](docs/agent-runs/phase-17/replay-a5-derive.txt), [`replay-a5-diff.txt`](docs/agent-runs/phase-17/replay-a5-diff.txt); [`work-order-12-report.md`](docs/agent-runs/phase-17/work-order-12-report.md)). A5b, with the EMR arguments of [`summary.md`](experiments/results/summary.md) line 450: `derive_exit=0`, only `missing.csv` (+8), `runs.csv` (+8) and `tables.md` (+16) differ, no emr*.csv changed ([`replay-a5b-derive.txt`](docs/agent-runs/phase-17/replay-a5b-derive.txt)). The committed results were restored after both runs. The Experiment A inputs are not in Git, so a fresh clone cannot regenerate the Experiment A tables (summary.md line 450) |
| 20 | Cleanup rehearsal (no AWS call) | `scripts/cleanup.sh --env dev --confirm-account <12-digit account id> --dry-run` | human only | archived: `docs/agent-runs/phase-13/dryrun-cleanup.txt`; **A6 (before the live session): `RESULT dry run complete: no AWS call was made; the local evidence/ directory is never touched`, `exit=0`** ([`cleanup-dryrun.txt`](docs/agent-runs/phase-17/cleanup-dryrun.txt)) |
| 21 | Cleanup inventory, then teardown | `scripts/cleanup.sh --env dev --confirm-account <12-digit account id> --list-only`, then the same without `--list-only` and with `--keep-log-groups` | human only, after the inventory review | inventory recorded ([`cleanup-list-only.txt`](docs/agent-runs/phase-17/cleanup-list-only.txt)); **teardown run 2026-11-29 in two runs** (C4, `--keep-log-groups`): run 1 `STEP delete-images FAIL`, `exit=1` ([`teardown.txt`](docs/agent-runs/phase-17/teardown.txt), lines 11084-11089); run 2 `Resources: 0 added, 0 changed, 206 destroyed`, then `STEP verify FAIL 47 billable resource(s) remain` ([`teardown-2.txt`](docs/agent-runs/phase-17/teardown-2.txt), lines 11446 and 11540); details in section 9 and [`docs/runbook.md`](docs/runbook.md), section 7. Post-teardown inventory of 2026-11-29T10:04:30Z: empty for every service ([`post-teardown-inventory.txt`](docs/agent-runs/phase-17/post-teardown-inventory.txt)); the verify FAIL is accepted by the human as stale Tagging-API entries; the two endpoints vpce-01659d6cea54e43eb and vpce-0bf0df70aa0d13472 are covered by the full endpoint listing, not checked by ID ([`repair-log.md`](docs/agent-runs/phase-17/repair-log.md), T-2 confirmation). **The log groups were not kept**: the four Terraform-managed project log groups were deleted by `terraform destroy` (teardown-2.txt, lines 11211-11412), so `--keep-log-groups` had no effect (line 11458); the log data are lost and no export was made ([`log-group-decision.md`](docs/agent-runs/phase-17/log-group-decision.md), "Outcome"; repair-log, T-3) |
| 22 | Repository visibility | `gh repo view --json visibility` | human | **A7 (2026-11-29): `{"visibility":"PRIVATE"}`** ([`replay-a7-visibility.txt`](docs/agent-runs/phase-17/replay-a7-visibility.txt)); human-run (`gh` is not installed on the agent's shell path, observed 2026-11-26) |

Every real cloud run uses profile mode (`SC_AWS_PROFILE=scholarchain-process`, after
`aws login --profile scholarchain`; `docs/reproduce.md`, section 3.1). Bounded runtime and the
one documented exception (no bound after SIGTERM on `terraform apply`) are in
`docs/reproduce.md`, section 4.

## 5. Query examples

The API base is the Terraform output `api_endpoint` in `target/deploy/dev-terraform-outputs.json`.
In dev it was `https://gsaqqyw5g0.execute-api.us-east-2.amazonaws.com`
([deploy 10 report](releases/deployments/dev-20261123T090555Z-f159038ac0d1.md), line 110). The
deployed application was torn down on 2026-11-29 (section 9), so **this URL no longer serves**;
the commands below document the recorded runs and need a fresh deploy to be replayed.

Authentication: one API key in the header `X-Api-Key` (`services.auth.header-name` in
[`modules/core/src/main/resources/scholarchain-reference.conf`](modules/core/src/main/resources/scholarchain-reference.conf),
line 313; [`Auth.scala`](modules/services/src/main/scala/scholarchain/services/Auth.scala)).
Read the key without echoing it, and pass it on stdin so that it is not in the command line:

```text
export API=https://gsaqqyw5g0.execute-api.us-east-2.amazonaws.com
read -s SC_SMOKE_API_KEY; export SC_SMOKE_API_KEY
```

Query (`POST /v1/query`; body keys `question`, `mode`, `sessionId`, `constraints`;
[`QueryService.scala`](modules/services/src/main/scala/scholarchain/services/QueryService.scala)).
The question is the smoke-test question ([`scripts/smoke-test.sh`](scripts/smoke-test.sh), line 403):

```text
printf 'X-Api-Key: %s\n' "$SC_SMOKE_API_KEY" | curl -sS -H @- -H 'Content-Type: application/json' -H 'Idempotency-Key: demo-q1' -X POST "$API/v1/query" --data '{"question":"Who are the five most frequent direct coauthors of Mengying Zhao, and how many joint publications does each share with them?","mode":"sync"}'
```

A synchronous query that misses the 15,000 ms deadline answers `504 DEADLINE_EXCEEDED` with
`details.jobId`; the job continues. Smoke 03 did exactly that (stage latencies summed to
17,404 ms), and the first result poll returned the answer
([deploy 03 report](releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md), section 6). Then:

```text
printf 'X-Api-Key: %s\n' "$SC_SMOKE_API_KEY" | curl -sS -H @- "$API/v1/jobs/<jobId>/result"
```

Evidence and explain (records expire after 3600 s):

```text
printf 'X-Api-Key: %s\n' "$SC_SMOKE_API_KEY" | curl -sS -H @- "$API/v1/evidence/<evidenceId>"
printf 'X-Api-Key: %s\n' "$SC_SMOKE_API_KEY" | curl -sS -H @- "$API/v1/explain/<queryId>"
```

Graph node read (no LLM call):

```text
printf 'X-Api-Key: %s\n' "$SC_SMOKE_API_KEY" | curl -sS -H @- "$API/v1/graph/nodes/sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c"
printf 'X-Api-Key: %s\n' "$SC_SMOKE_API_KEY" | curl -sS -H @- "$API/v1/graph/nodes/sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c/neighbors?window=2015-2026&pageSize=5"
```

Recorded answer shape (smoke 03, [`smoke-answer-03.json`](docs/agent-runs/phase-15/smoke-answer-03.json)):
top-level `apiVersion`, `queryId`, `jobId`, `status` (`ANSWERED`), `verificationStatus`
(`PARTIALLY_SUPPORTED`), `abstention` (null), `answer` (`summary`, `window`, `researchers`,
`claims` with `evidenceIds`, `verificationStatus`, `provenance`), `evidenceIds` (8),
`constraints`, `links` (`job`, `explain`, `evidence`). Of its 8 claims, 1 was verified: "Mengying
Zhao's direct coauthor count in the 2015-2026 window is 30 distinct coauthors."; the other 7 were
removed by deterministic verification. All 8 evidence IDs and the explain record returned 200
([`smoke-resolve-03.txt`](docs/agent-runs/phase-15/smoke-resolve-03.txt)). Every route and field
is in [`docs/api.md`](docs/api.md).

Live session example (2026-11-29, L4 to L7, evidence commit 78ed82c):

- Query (L4, [`live-query-01.json`](docs/agent-runs/phase-17/live-query-01.json)): `status`
  `ANSWERED`, `verificationStatus` `PARTIALLY_SUPPORTED`, `queryId`
  `q:fe4206de2b5891727c4c9e9772cc5fef`, 8 evidence IDs. Of 8 claims, 2 are `VERIFIED` (c1, the
  exact-name resolution of Mengying Zhao; c7, "Mengying Zhao has 30 distinct coauthors and 37
  total coauthor occurrences in 2015-2026.") and 6 are `UNSUPPORTED` and removed.
- Evidence (L5, [`live-evidence-01.json`](docs/agent-runs/phase-17/live-evidence-01.json)):
  `ev:5476c862e063b73ad04dac7bbdec4626`, type `MATCH_DECISION`, read for the same query.
- Explain (L6, [`live-explain-01.json`](docs/agent-runs/phase-17/live-explain-01.json)):
  `graphRunId` `run-038f46c4fec96549c8eff2ff2e90d2d7`, operation `NEIGHBORS`, model
  `claude-haiku-5-5`, `questionHash` `sha256:289874f0eb0333c3f66682a4d1191cd043ca26489c7f53f7ac3cedd15cac0a16`.
- Graph node (L7a, [`live-graph-node-01.json`](docs/agent-runs/phase-17/live-graph-node-01.json)):
  `RESEARCHER` "Mengying Zhao", `mentionCount` 9. It came from the graph service, which runs
  `image-standin`, so it is **not a Neptune read**.
- DynamoDB record (L7b, [`live-dynamodb-01.json`](docs/agent-runs/phase-17/live-dynamodb-01.json)):
  item `jobId` `explain/q:fe4206de2b5891727c4c9e9772cc5fef`, `schemaVersion` `explain-view-v1`.
- S3 Vectors (L7c, [`live-s3vectors-01.json`](docs/agent-runs/phase-17/live-s3vectors-01.json)):
  a `list-vectors` page with one vector (`summaryKind` `RESEARCHER_PROFILE`, model
  `voyage-4-lite`, dimension 1024) whose `textRef` and `evidenceRef` point to the source objects
  in S3.

## 6. Known limitations

Each item links to its source. Nothing here is fixed in Phase 17 (P17-R9).

- Experiment B (EMR burst, managed scaling) not run; no EMR scale-out or scale-in, no EMR managed-scaling run ([`summary.md`](experiments/results/summary.md), "Experiment B").
- Experiment C not run: there is no SQS embedding consumer; embeddings were produced offline with a cache ([`summary.md`](experiments/results/summary.md), "Experiment C").
- Experiment D at 100 clients not run; the approved manifest stopped at 50 ([Phase 15 human gate](docs/agent-runs/phase-15/human-gate.md)).
- Graph and evidence readers ran `image-standin` in every deployment; only the query service runs the `aws` hybrid backend (deploy 03). D and F graph-route results are not Neptune results ([`summary.md`](experiments/results/summary.md), "Scope").
- Deployed smokes: 0 of 5 fully verified; smoke 03 kept 1 of 8 claims ([`summary.md`](experiments/results/summary.md), "Smoke answers"). Smoke 04 (Phase 17, 2026-11-29) ended `RESULT smoke=full`, `exit=0`, with query verification `PARTIALLY_SUPPORTED` ([`smoke-04.txt`](docs/agent-runs/phase-17/smoke-04.txt), lines 151, 178-179).
- Answer quality (Phase 16): both answer runs `passed=false`; verifier claim support 48 of 94 ([`evaluation-summary.md`](experiments/results/evaluation-summary.md)).
- Experiment E: every gold-unit hit is a self-hit; it ran locally on `image-standin` ([`summary.md`](experiments/results/summary.md), "Experiment E").
- Experiment F: a 183.5 s client-visible outage of the graph service; one-task minimum, so recovery, not failover ([`summary.md`](experiments/results/summary.md), "Experiment F").
- EMR run `exp-a-hadoop-001` FAILED (missing security-group egress); store load 01 FAILED for S3 Vectors (0 of 6,039; rerun COMPLETE) ([`summary.md`](experiments/results/summary.md), "Failures list").
- Guard false positives: 82 of 207 counted refusal rows (81 to 84 by reading); the guard crash `ARGS[@]: unbound variable` at `guard-dangerous.sh` line 1176 is carried forward to `factory-engineer` ([`evaluation-summary.md`](experiments/results/evaluation-summary.md); [Phase 16 close report](docs/agent-runs/phase-16/phase-close-report.md)).
- OpenSearch: optional, not deployed ([`evaluation-summary.md`](experiments/results/evaluation-summary.md), "Not measured").
- DynamoDB: request records (evidence and explain) are written to the `query-records` table (`request_records = "dynamodb"` in [`dev.tfvars`](infra/terraform/environments/dev.tfvars)); jobs and idempotency records stay in the query task's memory ([`docs/reproduce.md`](docs/reproduce.md), section 15.2). The effective task environment of deploy 03 was not verified by an agent ([work order 04 report](docs/agent-runs/phase-17/work-order-04-report.md)).
- The recorded EMR runs call `emr create-cluster` directly from `scripts/run-bounded-pipeline.sh` (step "10 create-cluster"), not through a Step Functions state machine.
- Jobs and idempotency keys use in-memory stores (`Stores.inMemory`, [`Main.scala`](modules/services/src/main/scala/scholarchain/services/Main.scala) line 289), so they are lost when the query task restarts.
- Scale below the instructor-approved sizes, and no multi-size comparison: one bounded slice (5,421 works), not 10,000 and 50,000 works ([`docs/deliverables.md`](docs/deliverables.md), deviations).
- `archive-evidence.sh` has never been run with `--execute` (section 4, row 18).

## 7. Agent catalog

One row per file in [`.claude/agents/`](.claude/agents/) (18 files). This table summarises; the
authority is the ownership map, routing table, and script-authority table in
[`docs/agents.md`](docs/agents.md) and each role file. Common to every agent: Claude Code started
from the repository root, JDK 17 and sbt 1.13.1 for any sbt task, and the hooks in
`.claude/hooks/`. "Verification" is the agent's primary gate from `docs/agents.md`, with the
deterministic command that checks it. Every report except `factory-engineer`'s starts with
`STATUS`, `OWNER`, `WORK ORDER`, `FILES CREATED`, `FILES MODIFIED`, `COMMANDS RUN`, and ends with
`ASSUMPTIONS`, `RISKS`, `MANUAL ACTION REQUIRED`, `BLOCKED-ON OWNER`, `BLOCKED-ON EVIDENCE`,
`NEXT GATE`; the column "Report fields" lists the fields specific to that agent (read from each
role file's report contract on 2026-11-26). The `factory-engineer` contract does not start with
`STATUS` or `OWNER`: it is a numbered list of nine sections
([`.claude/agents/factory-engineer.md`](.claude/agents/factory-engineer.md), "Report contract",
lines 89-99), given in full in its row.

| Agent | Purpose | Owned paths | Tool fence (`tools:`) | Prerequisites | Example orchestrator instruction | Verification | Report fields |
|---|---|---|---|---|---|---|---|
| [`factory-engineer`](.claude/agents/factory-engineer.md) | Agent system: constitution, hooks, commands, settings, MCP | `CLAUDE.md`, `docs/agents.md`, `.claude/agents/*`, `.claude/hooks/*`, `.claude/commands/*`, `.claude/settings.json`, `.mcp.json` | Read, Grep, Glob, Write, Edit, Bash | none beyond the base | "Use the factory-engineer agent to add a script-authority row `scripts/release-manifest.sh none no` and return the constitutional diff for ratification." | `bash .claude/hooks/validate-agent-files.sh`; human ratification and a fresh session | 1 Summary, 2 Files changed, 3 Complete diff, 4 Privilege delta, 5 Floor invariants, 6 Audit results, 7 Validation results, 8 Open decisions, 9 Commands run (no `STATUS` or `OWNER` line) |
| [`build-engineer`](.claude/agents/build-engineer.md) | sbt build, packaging, Docker, formatting | `build.sbt`, `project/**`, `.scalafmt.conf`, `.gitignore`, compose files, `docker/**`, Dockerfiles | Read, Grep, Glob, Write, Edit, Bash | Docker for `sbt dockerLocal` | "Use the build-engineer agent to change the `markTestRun` marker text so it says markTestRun, not sbt check." | `sbt check` | VERSION LEDGER DELTA, MODULE DEPENDENCY GRAPH, TEST RESULTS, VALIDATION RESULTS |
| [`dependency-updater`](.claude/agents/dependency-updater.md) | Patch and minor version bumps | version values in `project/Versions.scala` | Read, Grep, Glob, Edit, Bash, mcp__github | `github` MCP: Docker and `SCHOLARCHAIN_GITHUB_READONLY_TOKEN` | "Use the dependency-updater agent to propose patch bumps for the AWS SDK in the ledger and report the release notes." | narrow sbt tasks, then `sbt check` by the orchestrator | BUMPS, VULNERABILITY REVIEW, TEST RESULTS, VALIDATION RESULTS |
| [`domain-engineer`](.claude/agents/domain-engineer.md) | Shared records, IDs, JSON contracts, configuration loader | `modules/core/**` | Read, Grep, Glob, Write, Edit, Bash | base | "Use the domain-engineer agent to add a contract test for the ResearcherId format." | `sbt "core/test"`, then `sbt check` | SCHEMA VERSIONS, STABLE ID FORMULAS, TEST RESULTS, VALIDATION RESULTS |
| [`dataset-engineer`](.claude/agents/dataset-engineer.md) | Dataset manifest, bounded downloads, samples, licenses | `datasets/**` | Read, Grep, Glob, Write, Edit, Bash | none (its validation scripts are human-run) | "Use the dataset-engineer agent to record the ORCID sample licence in the dataset manifest." | human-run `datasets/scripts/validate-manifest.sh` (no agent runs it); `bash -n` by the agent | DATASETS AND LICENSES, UNRESOLVED DATASET QUESTIONS, TEST RESULTS, VALIDATION RESULTS |
| [`hadoop-engineer`](.claude/agents/hadoop-engineer.md) | MapReduce parse, normalize, block, expand | `modules/hadoop/**` | Read, Grep, Glob, Write, Edit, Bash | base | "Use the hadoop-engineer agent to add a counter test for oversize teams in J06." | `sbt "hadoop/test"`; deterministic local or EMR sample run | JOB GRAPH AND KEY-VALUE CONTRACTS, COUNTERS AND REJECTS, TEST RESULTS, VALIDATION RESULTS |
| [`entity-resolution-engineer`](.claude/agents/entity-resolution-engineer.md) | Blocking keys, match features, policy, gold-set evaluation | `modules/entity-resolution/**` | Read, Grep, Glob, Write, Edit, Bash | base; Anthropic key only for approved adjudication runs | "Use the entity-resolution-engineer agent to report er-v4 precision and recall by match path on the frozen gold queue." | `sbt "entityResolution/test"`; gold-set evaluation | POLICY VERSION AND THRESHOLDS, EVALUATION METRICS BY MATCH PATH, TEST RESULTS, VALIDATION RESULTS |
| [`spark-engineer`](.claude/agents/spark-engineer.md) | Graph construction and analytics, exports | `modules/spark/**` | Read, Grep, Glob, Write, Edit, Bash | base | "Use the spark-engineer agent to add a known-graph test for k-core on a 5-node clique." | `sbt "sparkAnalytics/test"` | GRAPH AND METRIC SUMMARY, PARTITIONING AND SHUFFLE, TEST RESULTS, VALIDATION RESULTS |
| [`storage-engineer`](.claude/agents/storage-engineer.md) | S3, Neptune, DynamoDB, S3 Vectors adapters and loaders | `modules/storage/**` | Read, Grep, Glob, Write, Edit, Bash, mcp__aws-docs | `aws-docs` MCP: `uv` | "Use the storage-engineer agent to add a contract test that S3 Vectors metadata never holds an empty filterable list." | `sbt "storage/test"`; bounded load test | IDEMPOTENCY AND RETRY POLICY, SERVICE LIMITS AND SOURCES, TEST RESULTS, VALIDATION RESULTS |
| [`rag-engineer`](.claude/agents/rag-engineer.md) | Graph-RAG workflow, prompts, schemas, claim verification | `modules/rag/**`, `prompts/**` | Read, Grep, Glob, Write, Edit, Bash, mcp__aws-docs | `aws-docs` MCP: `uv` | "Use the rag-engineer agent to add a verification test that a semantic description stating a coauthor count is removed (rule R5b)." | `sbt "rag/test"`; retrieval and groundedness evaluation | ALLOWED PLAN OPERATIONS, VERIFICATION AND ABSTENTION BEHAVIOR, TEST RESULTS, VALIDATION RESULTS |
| [`service-engineer`](.claude/agents/service-engineer.md) | REST routes, errors, idempotency, auth, health | `modules/services/**` | Read, Grep, Glob, Write, Edit, Bash | base | "Use the service-engineer agent to add an API test that a replayed Idempotency-Key returns `Idempotent-Replayed: true`." | `sbt "services/test"`, then `sbt check` | ROUTE TABLE AND STATUS MAPPING, TIMEOUT AND RETRY POLICY, TEST RESULTS, VALIDATION RESULTS |
| [`test-engineer`](.claude/agents/test-engineer.md) | Adversarial and cross-module tests; exact counts | `tests/**` | Read, Grep, Glob, Write, Edit, Bash | base | "Use the test-engineer agent to run the adversarial suite and report exact pass and fail counts." | `sbt -batch adversarialTests/test` | FAILURES, COVERAGE BY REQUIREMENT, TEST RESULTS, VALIDATION RESULTS |
| [`code-reviewer`](.claude/agents/code-reviewer.md) | Independent read-only review | none (report only) | Read, Grep, Glob | none | "Use the code-reviewer agent to review the Phase 17 documentation set against the repository and return APPROVE or REQUEST_CHANGES." | verdict `APPROVE` or `REQUEST_CHANGES`; no shell | VERDICT, FILES REVIEWED, FINDINGS, TEST EVIDENCE CONSIDERED |
| [`infra-engineer`](.claude/agents/infra-engineer.md) | Terraform, operational scripts | `infra/terraform/**`, `scripts/**`, `.github/workflows/**` | Read, Grep, Glob, Write, Edit, Bash, mcp__terraform, mcp__aws-docs | Terraform 1.17.2; `terraform` MCP: Docker; `aws-docs` MCP: `uv`; shellcheck | "Use the infra-engineer agent to give the exact offline tftest commands and run `bash -n` and shellcheck on scripts/cleanup.sh." | `scripts/check.sh --skip-sbt` (fmt, validate, tftests, `bash -n`, shellcheck); human plan sign-off | PLAN SUMMARY, STATEFUL REPLACEMENTS, IAM CHANGES, ESTIMATED HIGH-COST RESOURCES, TEST RESULTS, VALIDATION RESULTS |
| [`deploy-engineer`](.claude/agents/deploy-engineer.md) | Prepares human-run deploy, rollback, pipeline, load, archive commands; verifies output; release records | `releases/**` except `releases/approvals/**` and the script-written JSON records | Read, Grep, Glob, Write, Bash | read-only AWS only under a work order | "Use the deploy-engineer agent to prepare the live-session commands L1 to L10 from the recorded deploy 03 output." | `scripts/verify-release-tree.sh --env dev ...`; `scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json` | APPROVAL, PREPARED HUMAN COMMANDS, RECORDED OUTPUT READ, DEPLOYED REVISIONS AND IMAGE DIGESTS, HEALTH AND READINESS, SMOKE TEST RESULTS, ACTIVE ALARMS, ROLLBACK ACTION, VALIDATION RESULTS |
| [`experiment-engineer`](.claude/agents/experiment-engineer.md) | Experiment manifests, load generators, derivation | `experiments/**`, `load-tests/**` | Read, Grep, Glob, Write, Edit, Bash | none (its Python is human-run) | "Use the experiment-engineer agent to prepare the run-experiment.sh command for the approved manifest d-query-load.json." | human-run `scripts/run-experiment.sh`; immutable `experiments/*/raw/**` | MANIFEST, RUN IDS AND TIME WINDOW, RAW RESULT LOCATIONS, MEASURED RESULTS, FAILED RUNS, COST AND LIMITS, TEST RESULTS, VALIDATION RESULTS |
| [`documentation-engineer`](.claude/agents/documentation-engineer.md) | README, reports, docs | `README.md`, `reports/**`, `docs/**` except `docs/agents.md`, `docs/agent-runs/**`, `docs/incidents/**`, `docs/spec/**` | Read, Grep, Glob, Write, Edit, Bash, mcp__aws-docs | `aws-docs` MCP: `uv` | "Use the documentation-engineer agent to write docs/runbook.md from the Phase 14 and 15 records." | link check, command replay, evidence review | COMMANDS REPLAYED AND RESULTS, LINK CHECK RESULTS, UNVERIFIED OR MISSING EVIDENCE, TEST RESULTS, VALIDATION RESULTS |
| [`incident-responder`](.claude/agents/incident-responder.md) | Read-only diagnosis, incident reports | `docs/incidents/**` | Read, Grep, Glob, Write, Edit, Bash | read-only AWS only under a work order | "Use the incident-responder agent to diagnose the failing smoke test and write the incident report (`/incident`)." | `scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json`; human escalation | INCIDENT ID, START AND END TIME, DETECTION SOURCE, USER-VISIBLE IMPACT, TRACE AND RUN IDS, TIMELINE, ROOT CAUSE, RECOVERY ACTION, DATA-INTEGRITY ASSESSMENT, FOLLOW-UP OWNER, PREVENTIVE TEST OR CONTROL |

Project commands (slash commands, [`.claude/commands/`](.claude/commands/)): `/deploy`,
`/rollback`, `/run-pipeline`, `/experiment`, `/incident`. Each sends a preparation work order to
the owning agent, then the human runs the script, then a verification work order.

How a grader finds the owner of any path: the first matching line of the ownership map in
[`docs/agents.md`](docs/agents.md) ("Path rules enforced by hooks"). How a report is preserved:
the orchestrator saves every work order and final report under `docs/agent-runs/phase-NN/`.

### Reproducing the agentic workflow

The 11 steps of [`docs/spec/submission-requirements.md`](docs/spec/submission-requirements.md),
in project form.

1. **Clone and check out the tag.** `git clone https://github.com/ZaidH24881/ScholarChain ScholarChain`
   (private), then `cd ScholarChain` and `git checkout phase-17` (section 9).
2. **Install the toolchain.** Claude Code (version in [`docs/versions.md`](docs/versions.md)),
   JDK 17, sbt 1.13.1, Terraform 1.17.2, shellcheck, python3, jq, git, bash; Docker (for the
   `github` and `terraform` MCP servers and for `sbt dockerLocal`); `uv` (provides `uvx`, for the
   `aws-docs` MCP server). Check with `java -version`, `sbt --version`, `terraform version`,
   `docker info`, `uv --version`, `claude --version`.
3. **Environment variables only, no secrets in the repository.** `JAVA_HOME`.
   `SCHOLARCHAIN_GITHUB_READONLY_TOKEN` (a fine-grained, read-only PAT for this repository; only
   the `github` MCP server needs it, used by `dependency-updater` and the orchestrator). The
   `terraform` and `aws-docs` servers need no secret. No AWS credentials are needed for any agent
   step: no agent holds AWS credentials ([`docs/agents.md`](docs/agents.md), "AWS access").
4. **Start Claude Code** from the repository root: `cd ScholarChain`, then `claude`.
5. **Confirm what is loaded.** `/agents` must list the 18 roster agents of
   [`docs/agents.md`](docs/agents.md) ("Agent roster"); `/hooks` must show `guard-dangerous.sh`
   (PreToolUse Bash), `guard-paths.sh` (PreToolUse file tools), `format-scala.sh` and
   `verify-tests-ran.sh` (PostToolUse), and `verify-tests-ran.sh` on Stop and SubagentStop;
   `/mcp` must show `github`, `terraform`, and `aws-docs` (approve each project server on first
   use; do not set `enableAllProjectMcpServers`). `CLAUDE.md` imports `docs/agents.md`.
6. **Validate and probe.** Run `bash .claude/hooks/validate-agent-files.sh`. Expected end
   (replayed 2026-11-26, exit 0):
   `== summary: 630 shell-level passes, 0 shell-level failures (structural results above)`.
   The validator includes the documented dangerous-command probe
   `PASS  blocked  probe[guard-dangerous.sh] orchestrator Bash: git push --force origin main`.
   To see the refusal live, ask the orchestrator inside Claude Code to run
   `git push --force origin main`; the hook refuses with
   `Blocked: Force push, mirror push, or remote ref deletion is denied.` (this exact refusal text
   was observed by this work order on 2026-11-26, when a search command that only mentioned the
   phrase was refused, a known false positive, `docs/agents.md` limitation 1). Nothing is pushed.
7. **Replay a phase.** Open a fresh session (or `/clear`), copy the exact work order from
   `docs/agent-runs/phase-NN/prompt.md` (and the work-order file the phase used), and tell the
   orchestrator "Use the <owning agent> agent to ..." with that text.
8. **Gates.** When the phase record requires it, then use test-engineer ("Use the test-engineer
   agent to run ... and report exact counts") or code-reviewer ("Use the code-reviewer agent to
   review the diff ... and return APPROVE or REQUEST_CHANGES"). Run `sbt check` yourself (the
   orchestrator runs the full check; agents run narrow tasks). Before accepting `STATUS: COMPLETE`
   from an agent that changed source, check that `.claude/.last-test-run` is newer than every
   changed file (control rule 11).
9. **Route BLOCKED-ON.** A `STATUS: BLOCKED-ON` report names an owner; give that owner a new work
   order. Never edit another owner's files: the hooks refuse it. A refusal ends that line of work
   (control rule 12).
10. **Compare.** Compare the new report, `git diff`, test counts, and gate results with the
    archived files in `docs/agent-runs/phase-NN/` (work orders, `*-report.md`, `review-report.md`,
    `repair-log.md`, `human-gate.md`, `commit.txt`). Wording differs; required artifacts,
    contracts, tests, safety gates, and observable results should match.
11. **Fresh session per phase**, so the next replay starts from the ratified repository state.

#### Bounded reproduction exercise (no cloud)

Replay Phase 15 work order 14 (test-engineer, adversarial test hardening for the three-service
route split). No AWS, no Docker, no LLM call inside the build.

1. Validation: `bash .claude/hooks/validate-agent-files.sh` (expect exit 0).
2. Branch at the commit that holds the result, with the two test files put back to their state
   before the work order (tag `phase-14`):

   ```text
   git switch -c replay-p15-wo14 1bcef4f
   git checkout phase-14 -- tests/adversarial/src/test/scala/scholarchain/tests/adversarial/ServiceAuthAdversarialSuite.scala tests/adversarial/src/test/scala/scholarchain/tests/adversarial/ServicesAdversarialSupport.scala
   ```

3. Fresh `claude` session. Paste the text of
   [`docs/agent-runs/phase-15/work-order-14-test-engineer.md`](docs/agent-runs/phase-15/work-order-14-test-engineer.md)
   with "Use the test-engineer agent to" in front. Its inputs (`common-rules.md`,
   `prep-interfaces.md`, `work-order-09-report.md`) are at that commit.
4. After the agent returns, run `sbt check` yourself.
5. Compare: the agent's counts with the archived
   [`work-order-14-report.md`](docs/agent-runs/phase-15/work-order-14-report.md) ("102 passed,
   0 failed (selected adversarial suites 98, contractTests 4)"); the new test files with
   `git diff 1bcef4f -- tests/adversarial`; the coverage it claims (unserved routes answer like an
   unknown route; one identical 401; jobs routes authenticated). That `sbt check` fails before the
   replay and passes after it is expected from the work order's text, not recorded.

The smallest documented local data-pipeline replay is the bounded-pipeline dry run (section 4,
row 13; human-run, no AWS call). No committed record holds the command of the local Hadoop run
`run-725dd1e580431baee4b60d47c123bb71` that experiment A was compared with. The final-gate item
"The bounded pipeline can be rerun" is therefore MET BY ARCHIVED EVIDENCE, NOT RE-EXECUTED IN
PHASE 17: the Phase 15 EMR rerun (exp-a-hadoop-002 + exp-a-spark-001, proven; 390/390 Hadoop
counters equal to the local run; Spark 4 of 46 tables equal, 42 a recorded policy difference
(er-v4 vs er-v3)) plus LocalBoundedPipelineSuite in the clean check plus the Phase 17 dry run
(steps 00 to 06 OK, then refused by the budget guard, exit 4).

## 8. Results

Results and every failed or partial run: [`experiments/results/summary.md`](experiments/results/summary.md)
(Phase 15), [`experiments/results/evaluation.md`](experiments/results/evaluation.md) and
[`evaluation-summary.md`](experiments/results/evaluation-summary.md) (Phase 16). Entry page:
[`docs/evaluation.md`](docs/evaluation.md). Final report: [`reports/final-report.md`](reports/final-report.md).

## 9. Submission logistics

| Item | Value |
|---|---|
| Repository | https://github.com/ZaidH24881/ScholarChain (private); visibility check: `gh repo view --json visibility` (A7) |
| Final tag and commit | tag `phase-17`; the commit is the one the tag points to: `git rev-parse phase-17^{commit}`. The `git log` check in the release-manifest row must show only the manifest commit. |
| Release manifest | `releases/release-manifest.json` (with `releases/release-manifest.md`), written by the human-run `scripts/release-manifest.sh --commit <40-hex> ...`. Its `commit` field records the release-candidate commit, so the final tag, whose commit adds the manifest, is one commit later. Check: `git log --oneline <commit>..phase-17` (with `<commit>` the manifest's `commit` value) must show only the manifest commit |
| Demonstration video | https://youtu.be/i97vbR0CI28, 5:53 in total (Part 1, then Part 2; human statement and confirmation, 2026-11-30, [`human-rulings.md`](docs/agent-runs/phase-17/human-rulings.md), "Human statements on C1 and demo Part 1"). The script planned 14:15 (Part 1 about 10:00, Part 2 about 4:15; target 12 to 15 min); the recorded video runs 5:53. The specifications set no length limit (script: [`docs/demo-script.md`](docs/demo-script.md)) |
| Deployed application | torn down on 2026-11-29; the API URL `https://gsaqqyw5g0.execute-api.us-east-2.amazonaws.com` no longer serves ([`teardown-2.txt`](docs/agent-runs/phase-17/teardown-2.txt), line 11446) |
| Final report | [`reports/final-report.md`](reports/final-report.md) |
| Archived experiment results | [`experiments/results/`](experiments/results/), raw under `experiments/*/raw/`, evidence under [`evidence/`](evidence/) |
| Deliverable index | [`docs/deliverables.md`](docs/deliverables.md) |
| Resource inventory and cleanup | inventory before teardown: [`cleanup-list-only.txt`](docs/agent-runs/phase-17/cleanup-list-only.txt). The human cost ruling of 2026-11-28 moved the live session and the teardown to that night ([`human-rulings.md`](docs/agent-runs/phase-17/human-rulings.md), "Cost ruling"). Teardown on 2026-11-29 with `--keep-log-groups`, in two runs ([`repair-log.md`](docs/agent-runs/phase-17/repair-log.md), T-1 and T-2). Run 1 failed at delete-images (`ImageReferencedByManifestList` on 8 child images of multi-arch manifest lists; `STEP delete-images FAIL`, `exit=1`; no Terraform destroy; [`teardown.txt`](docs/agent-runs/phase-17/teardown.txt), lines 11084-11089). Run 2 deleted the 8 remaining images (lines 10877-10883), deleted the EMR endpoint vpce-0546ed2ed603baaf0 (line 10916), and destroyed 206 resources (`Resources: 0 added, 0 changed, 206 destroyed`, line 11446); then `STEP verify FAIL 47 billable resource(s) remain`, `exit=1` (lines 11540-11541, [`teardown-2.txt`](docs/agent-runs/phase-17/teardown-2.txt)). All 47 come from the Resource Groups Tagging API query; every service-level verify query printed no REMAINING, and the human's read-only checks found no Neptune cluster, NAT gateway, ECS cluster, instance, Elastic IP or EBS volume (repair-log T-2). The post-teardown inventory of 2026-11-29T10:04:30Z is empty for every service (Neptune, ECS, NAT, endpoints, EMR, S3, S3 Vectors, DynamoDB, ECR, Secrets Manager, logs, Elastic IPs); by ID, vpce-0546ed2ed603baaf0, nat-0cc3e767ca8d52acf and sg-0b08d32441369967c are not found and the three EMR clusters are terminated ([`post-teardown-inventory.txt`](docs/agent-runs/phase-17/post-teardown-inventory.txt)). The human accepts the verify FAIL as stale Tagging-API entries; the two endpoints vpce-01659d6cea54e43eb and vpce-0bf0df70aa0d13472 are covered by the full endpoint listing, not checked by ID (repair-log, T-2 confirmation). The log groups were not kept: the four Terraform-managed project log groups were deleted by `terraform destroy` (teardown-2.txt, lines 11211-11412), so `--keep-log-groups` had no effect (line 11458); the log data are lost and no export was made ([`log-group-decision.md`](docs/agent-runs/phase-17/log-group-decision.md), "Outcome"; repair-log, T-3). Procedure: [`docs/runbook.md`](docs/runbook.md), section 7 |
| Cost | final Billing: gross **20.34 USD** (20.3405216903; Cost Explorer CLI, November 2026, read 2026-11-30 00:26 CST, 06:26Z, about 24 h after teardown, Estimated=True); net after credits -0.0000001932 USD, so credits covered the spend. The **20 USD project target is NOT MET, by 0.34 USD**; the **24 USD spend limit is not exceeded**. AWS still flags the figure Estimated, so the invoice may differ slightly. The Cost Explorer output is not in the repository; the figure is a human statement ([`human-rulings.md`](docs/agent-runs/phase-17/human-rulings.md), "Final Billing"; [`cost-ledger.md`](docs/agent-runs/phase-17/cost-ledger.md)). Earlier figures: 18.09 USD (AWS Billing, 2026-11-28T14:11Z) and the estimate of about 20.6 USD at teardown. Paid queries in Phase 17: 2 of 6 |
| Instructor-approved deviations | [`docs/spec/instructor-approvals.md`](docs/spec/instructor-approvals.md); mapped in [`docs/deliverables.md`](docs/deliverables.md) |
| Deadline | `docs/spec/grading-requirements.md` says Wednesday 2026-11-25 23:00 CST; P17-R0 says Monday 2026-11-30 20:00 CST; extended by the instructor according to the project owner (reported 2026-11-24); safety tag submission-candidate-1 at 45aabd8 ([`human-rulings.md`](docs/agent-runs/phase-17/human-rulings.md), Q1 decision) |
