# Phase 14 readiness plan (P14-R2)

Orchestrator, 2026-11-21. Stage A, before any change. Sources: `work-order-01-report.md` (infra-engineer), `work-order-02-report.md` (storage-engineer), `work-order-03-report.md` (service-engineer). All three were read-only; no file outside `docs/agent-runs/phase-14/` changed. AWS spend $0.00, external spend $0.00. Each item below cites the report that found it. Effort figures are the agents' estimates.

## 1. Summary

The infrastructure is close to deployable: two required Terraform fixes, both with no change to the resource count. The application is not. Three code gaps block a passing smoke test. All three agents found them independently:

- **G1. No AWS-backed runtime.** `scholarchain.services.Main` builds its Graph-RAG read ports only from `LocalRuntime.open` over local export files. The request-state stores are hard-coded to in-memory. The AWS adapters exist, but nothing composes them. The ECS task starts with no runtime arguments, so `/readyz` stays 503 forever, even after a correct load, and `/v1/query` answers 503 NOT_READY. The image also has no `prompts/` directory, and prompts load from the filesystem. (WO 03 G1; WO 02 headline 2.)
- **G2. No loader entry point.** The Neptune, DynamoDB and S3 Vectors loaders are library classes with no `main`. The image ENTRYPOINT is `java -jar app.jar`, and ECS `containerOverrides` cannot replace the entry point, so `run-task` can only pass arguments to `services.Main`, which rejects unknown options. (WO 01 Q1b; WO 02 headline 1 and 4; WO 03 Q3.)
- **G3. The validated DBLP-slice run is not loadable.** Its manifests are `load-manifest-v3`, with no `runId` and no `expectedCounts`, so `LoadGate.check` refuses them. They need regenerating to v3.1 with the current Spark job. (WO 02 headline 3, Q2.)

Without G1 to G3, Stage C can reach "/healthz 200, /readyz 503", but Stage D cannot reach "/readyz 200" or a smoke answer. The cloud burn is about $0.15/h while Neptune runs, so **the apply should wait until G1 to G3 are built and reviewed**. Stage A then takes longer, but no money is spent waiting on code.

## 2. Ordered runbook: from now to a passing smoke test

Each step carries `[gap id]` when something it needs does not exist yet. "Agent" means the owner named in section 3.

**Stage A (agents, no AWS)**
- A1. Human rulings on section 5 (this stop).
- A2. Prep work orders, in dependency order:
  1. domain: the index-prefix key (G6);
  2. spark: prepare the v3.1 regeneration (G3), then the human runs it locally;
  3. storage: the AWS runtime and the loader main (G1, G2, G5);
  4. rag: a port-typed runtime and classpath prompts (G1);
  5. services: the runtime selector and loader dispatch (G1, G2);
  6. build: prompts in the image, if that route is chosen (G1);
  7. infra: Terraform T1 to T3 plus the rulings, `scripts/load-stores.sh` with the upload, and the script carry-forwards (G4, G7, G8);
  8. factory: the constitutional items (G9);
  9. documentation: the reproduce.md rows.
- A3. Narrow sbt per owner. Then one full `scripts/check.sh` by the orchestrator (rule 11), a code-reviewer pass on the full diff (at most 3 repair rounds per finding), and a final check. Ends: **STATUS: READY-FOR-PREP-COMMIT**.

**Stage B (human)**
- B1. Commit the prep.
- B2. Verify the Neptune db.t4g.medium and NAT us-east-2 prices and the free-trial eligibility, and record them in `cost-ledger.md`.
- B3. `scripts/package.sh --env dev` at the prep commit; it must be releasable.
- B4. ECR bootstrap plan: `scripts/plan.sh --env dev --phase 14 --target ecr-bootstrap --expect-account <id>`. Expect add=5: the ECR repository, its lifecycle policy, and 3 secrets. [T1 must land first. Otherwise `-target` pulls in all of `module.workflow`, and `deploy.sh` refuses a bootstrap plan with more than 5 resources.]
- B5. Write and commit `releases/approvals/dev-<plan-sha12>.md`.
- B6. Agent: `scripts/verify-release-tree.sh --env dev --source-sha <sha> --plan-sha256 <sha256>`.
- B7. `deploy.sh --dry-run --bootstrap-ecr ...` and `rollback.sh --dry-run ...` from the clean tree (Phase 13 carry-forward). The rollback dry run can check only local inputs, because no rollback plan exists before a first deploy.
- Ends: **STATUS: READY-FOR-HUMAN-APPLY** for the bootstrap only (see decision D8).

**Stage C (human executes; agents verify)**
- C1. `scripts/deploy.sh --env dev --bootstrap-ecr ...`: the EMR service-linked role, ECR, the 3 secret containers, the image push, and the record JSON.
- C2. Put the 3 secret values (P14-R5; `read -s` lines in section 6). This must happen before C8: a missing API token crash-loops the task (no `/healthz`), and a secret with no version blocks the task start (WO 03 Q5).
- C3. Commit the bootstrap evidence and `releases/deployments/dev-...json`.
- C4. `scripts/package.sh` at the new HEAD.
- C5. Full plan; expect add=168 (5 + 168 = 173 against plan-03/04).
- C6. Write and commit the approval record.
- C7. Agent: `verify-release-tree.sh`.
- C8. `deploy.sh --dry-run`, then the real `deploy.sh`: apply, push, outputs file, `ecs wait` (at most 1200 s), revision check, `/healthz`.
- C9. Agent: compare the image digest and task revision from the deployment record against the package manifest. [G8: the script compares only the tag suffix, not `imageDigest` against `pushed_digest`.]
- C10. Agent: `scripts/smoke-test.sh --env dev --terraform-outputs ...`. Expect `/healthz` 200 and `/readyz` 503. [G8: smoke-test reports that state as FAIL. Either add a flag that accepts the expected unready state, or deploy-engineer interprets the result.]

**Stage D (human executes; agents verify)**
- D1. Upload the approved run's export and the embedding cache. [G4]
- D2. Write and commit the load approval record. [G9: format]
- D3. `scripts/load-stores.sh --dry-run`, then the real run: one-off `ecs run-task`. [G2, G4, T2]
- D4. `GET /readyz` returns 200. [G1]
- D5. `scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json --researcher "Mengying Zhao" --expect-sha <sha> --require-query`, with the API key redacted. Expect Zhenge Jia among the coauthors, with 2 joint publications.
- D6. Alarm check. [G8: there is no read-only `describe-alarms` step yet. Exclude the target-tracking AlarmLow, which normally sits in ALARM.]
- D7. Stop Neptune unless Phase 15 starts within 2 h.

**Stage E (agents)**
- E1. The deployment report.
- E2. `collect-evidence.sh` with the runs directory.
- E3. The cost ledger.
- E4. Phase close. Ends: **STATUS: READY-FOR-HUMAN-GATE**.

## 3. Gaps blocking the runbook

| Id | Gap | Owner(s) | Files | Effort | Risk | Minimal option |
|---|---|---|---|---|---|---|
| G1 | AWS-backed runtime: an `AwsRuntime` composition from the existing adapters (Neptune openCypher, DynamoDB, S3 Vectors, S3) and the active-run pointers over `artifact-registry`; rag reads typed on ports, not on `LocalRuntime`; a config-selected runtime in `Main`, with the snapshot from S3 or the pointer; prompts on the classpath or in the image | storage, rag, service (+ build or infra) | `modules/storage/.../aws/*`, `local/LocalRuntime.scala`; `modules/rag/.../runtime/Reads.scala`, `Prompts.scala`; `modules/services/.../Main.scala`; `docker/services/Dockerfile` | storage 10-20 h; rag 4-8 h; services 4-6 h; build or infra about 1 h | High: first live use of every adapter, and found only at Stage D | Read-only runtime for exactly the ports the smoke query and `/readyz` use; keep the request-state stores in memory (G10) |
| G2 | Loader entry point: a storage `LoadStoresMain` composing the 3 loaders over `ObjectStoreExportFiles`, the COMPLETE gate, and one greppable count line per store; reachable from the image | storage; service (dispatch) | `modules/storage/**`; `services/Main.scala` | storage 12-16 h (shares composition with G1); dispatch 1-2 h | High | A first-argument subcommand in `Main` (no Terraform). Alternatives: an ENTRYPOINT change (build) or a separate task definition (infra, +1 resource) |
| G3 | Regenerate run `run-038f46c4fec96549c8eff2ff2e90d2d7` as load-manifest v3.1 with the same inputs, config and nonce (expected: same run id and hashes, so the gold plans stay valid) | spark (prepares), human (runs locally) | `target/spark-graph-p8/...` (output) | 1-2 h | Medium: if the run id changes, the gold plans in `collab-benchmark-v2.json` must be re-pinned | Rerun. Do not hand-edit manifests (provenance) |
| G4 | Upload of the export (about 170 MB) and the embedding cache to S3, then `scripts/load-stores.sh` (human-only): `ecs run-task` on the query task definition with overrides (loader task role, worker SG, task CPU/memory 1024/4096, the loader command and `SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN`), a `--client-token`, a bounded wait, exit code, log counts, approval record | infra; factory (authority row, denies) | `scripts/load-stores.sh`, `scripts/lib/common.sh`, `docs/reproduce.md` | infra 8-10 h; factory 2-3 h | Medium: first use of overrides; loader log lines can trip the `errors` alarm | Option A of WO 01 (0 new resources) |
| G5 | Entity-resolution data in AWS: the runtime resolves researchers through ER decisions (`entity-link-cache`), which have only a local loader (`LocalErDecisions`) | storage | `modules/storage/**` | 2-4 h (estimate; to be confirmed in the prep work order) | Medium: name resolution fails at the smoke query | Load the ER decisions through the same loader main |
| G6 | `dynamodb.index-prefix` core key (default `""`) plus the env var `SCHOLARCHAIN_DYNAMODB_INDEX_PREFIX`. Otherwise the AWS runtime would reuse the rag `local-` prefix and name missing GSIs | domain; infra (task env) | `modules/core/**` config; `infra/terraform/main.tf` | 1-2 h | Low | As stated |
| G7 | Terraform: **T1** remove `depends_on = [module.workflow]` from module `runtime` (required for the bootstrap plan); **T2** output `loader_security_group_id`; **T3** `query_max_count = 1`; the index-prefix env (G6); optional T4 to T6 (decision D6) | infra | `infra/terraform/main.tf`, `outputs.tf`, `environments/dev.tfvars`, `modules/identity`, `modules/workflow` | 1-2 h | Low; 0 change to the resource count | T1 to T3 plus G6 only |
| G8 | Script gaps: digest check against `pushed_digest`; a smoke-test expected-unready mode for C10; a read-only alarm-state step; P13-3-2 (`sc_on_err` exits 1); P13-3-3; P13-3-4; `collect-evidence.sh --runs-dir ~/scholarchain-runs/phase-<NN>` and `*.md` release records; the pipeline `--approval-ref` bound to a committed record; the dry-run WARN wrap | infra; documentation (`docs/reproduce.md`) | `scripts/**`, `docs/reproduce.md` | 8-10 h | Low | All, because Stages C to E rely on them |
| G9 | Constitutional: a script-authority row `scripts/load-stores.sh none yes` plus settings denies in 6 forms; a `*.tfplan` read deny; ownership for deployment records (see D9); `releases/pipeline-runs/**` generated; the pipeline approval record; `collect-evidence.sh` reading `~/scholarchain-runs/` (wording); B16-4 | factory; human ratification | `docs/agents.md`, `.claude/settings.json`, hooks, `/deploy`, `/run-pipeline` | 4-6 h | Low | As stated; ratified at the gate |
| G10 | Request-state stores (P14-R2 c): DynamoDB adapters for jobs, idempotency and query records would cost about 1.5 to 2 days plus a new evidence-by-id GSI (Terraform). **Default taken:** keep the in-memory stores, with T3 `query_max_count = 1`, and disclose the limitation | infra (T3); documentation | `dev.tfvars` | 0.25 h | Residual: a rolling deploy briefly runs 2 tasks; a restart loses jobs and evidence. Never run the smoke test during a deployment | Default |
| G11 | Secrets and config drift: a missing API token crash-loops the task; Voyage is injected but unused (embeddings disabled at query time); Terraform `SCHOLARCHAIN_SYNTHESIS_MODEL_ID` does not select the model (rag `runtime.llm.model-id` is unbound) | infra; domain or rag | `infra/terraform/main.tf`; core and rag config | 1 h | Low | Put all 3 secrets before C8; bind the model-id key, or document the rag default (`claude-haiku-5-5`) |

**Effort total (agents' estimates):** about 55 to 85 agent-hours across storage (25 to 40), rag (4 to 8), service (6 to 10), infra (18 to 24), factory (4 to 6), domain (2 to 4), spark (1 to 2), and build (1). G1 and G2 are the critical path, and both carry high risk. Nothing has run live yet, so defects first surface in Stage D, while AWS is billing.

## 4. P14-R2 items (a) to (g)

**(a) Loader runner.**
- Choice: WO 01 Option A. A human-run `scripts/load-stores.sh` calls `ecs run-task` on the existing query task definition, overriding the task role to the existing `<p>-loader-task` role, in the app subnets with the existing worker security group. That means 0 new resources.
- The loader role already has every action the loaders need: neptune-db connect, StartLoaderJob and GetLoaderJobStatus; DynamoDB writes with no DeleteItem; S3 Vectors PutVectors with no DeleteVectors; S3 reads; and the staging put.
- Network: Neptune 8182 is reachable from the worker SG. The bulk-load role is associated with the cluster, and the S3 gateway endpoint is present.
- iam:PassRole is needed only by the caller (the human's AccountFullAccessRole). Neptune uses its cluster-associated role.
- Terraform: only T2, an output for the worker SG ID.
- Rejected:
  - a separate task definition (+1 resource, cleaner logs; the fallback if decision D3 rejects the subcommand);
  - Step Functions (+4 resources and IAM);
  - EMR (widens the EMR roles);
  - SQS (ruled out).
- It also needs G2, a loader entry point in the image.

**(b) Which data.**
- The Phase 8/9 DBLP-slice run `run-038f46c4fec96549c8eff2ff2e90d2d7`, at `/Users/zaidhaidry/ScholarChain/target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7`.
- Snapshot `crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13`. Export 226 MB, upload about 170 MB.
- Expected counts (P14-R4): Neptune 20,977 vertices and 108,091 edges (`expectedCounts.neptune` 129,068), DynamoDB 184,161 analytics items, and S3 Vectors 6,039 vectors.
- It fails v3.1 and the COMPLETE gate today; G3 regenerates it.
- Embeddings exist: Voyage `voyage-4-lite`, 1024-d, 6,038 plus 1 duplicate. The cache is keyed without the run ID, so uploading the local embedding cache should give 100% cache hits and $0 Voyage spend. A full recompute is about $0.0087, worst case $0.038, and within the free tier.
- The bounded-fixture alternative is not recommended, because it breaks the link to the Phase 15 and 16 gold data.

**(c) DynamoDB request-state stores.** The effort is high (about 1.5 to 2 days, plus a new evidence GSI and a plan), so the ruling's default applies: in-memory stores, with desired=1 and `query_max_count = 1` (T3). Disclosed limitations:
- The rolling deploy (minimum 100%, maximum 200%) briefly runs two tasks.
- A restart loses jobs, idempotency replay, and evidence.
- The smoke test's evidence fetch and replay work because one task serves the whole sequence.

**(d) Worker and SQS.**
- Per the ruling, no SQS. Every SQS, DLQ, worker-service, worker-autoscaling, SQS-alarm and loader-queue resource is gated on `worker_queue_name` (default null), and all are 0 in plan-04. No script references SQS.
- Justified deviation: no consumer exists; async jobs run in the query service; pipeline loaders run as one-off tasks.
- The unconditional worker SG (4 resources in plan-04) is kept and reused as the loader SG.
- Recommendation: keep the gated code (0 delta) and document the deviation.

**(e) Carry-forwards.** Every listed item is in G8 and G9:
- the reviewer's three additions;
- P13-3-2 to P13-3-4;
- run logs outside the repo;
- the loader PassRole, which is moot for Option A (the human passes the role) and optional as T5;
- the storage-contract wording, which is fixed apart from one scaladoc residue at `RuntimeTables.scala:503` (fix it in the storage work order);
- `dynamodb.index-prefix` (G6).

The B16-2 CLAUDECODE quoting gap stays limitation 18.

**(f) Terraform changes, against plan-04 (173/0/0).**

| # | Change | Required? | Count delta |
|---|---|---|---|
| T1 | Remove the module-level `depends_on` on `runtime` | Required | 0 |
| T2 | Loader SG output | Required | 0 |
| T3 | `query_max_count = 1` | Required | 0; value change on `aws_appautoscaling_target.query` |
| G6 | Index-prefix env | Required | 0; value change on `aws_ecs_task_definition.query` |
| T4 | Loader role ARN in the shared env | Optional | 0 (can be a run-task override instead) |
| T5 | Deployment-role PassRole | Optional | 0 |
| T6 | Drop the PutAutoTerminationPolicy tag condition | Optional; IAM security review | 0 |
| T7 | Delete the gated SQS code | Optional | 0 |
| G11 | Drop the Voyage injection | Optional | 0 |

- Expected: bootstrap plan add=5, then full plan add=168, totalling 173. The approval plan is explained as a line diff of `plan-normalized-04.txt`: only the T3, G6 and chosen optional addresses differ, plus the task-definition image tag.
- Plan-04 came from a dirty tree, so deploy.sh can never apply it. A fresh plan is needed anyway.

**(g) Cost and time.** All figures are estimates; the human verifies them at B2.
- Apply: 20 to 30 minutes, mostly Neptune. The script bound is 3600 s, and the stabilization wait is at most 1200 s.
- Burn with Neptune running: about $0.1505/h (high $0.1615). That is NAT $0.045, EIP $0.005, Neptune $0.087, Fargate $0.0117, Secrets $0.0017, Cloud Map $0.0001.
- Burn with Neptune stopped: about $0.0635/h.
- Loader run: about $0.15. Smoke test: under $0.05 (2 Anthropic calls, haiku, output bounded at 2,100 tokens; no Voyage call; the replay is free).
- DynamoDB loads are capped at 200 WRU per table, so the 82,282 coauthor-edge items take at least about 7 minutes. Throttling is absorbed by the retrier.

60-hour projection, from apply on Sunday 2026-11-22 to teardown on Tuesday 2026-11-24:

| Scenario | Point | High |
|---|---|---|
| Always on | $9.72 | $10.57 |
| Plus loader, smoke and one Phase 15 pipeline run | $12.06 | $14.16 |
| Same, with Neptune stopped 20 h overnight | $10.32 | $12.20 |

- All scenarios are under the $20 projection limit and the $24 cap. The tail risk is the CPU-credit worst case (+$14.40), which the ledger must watch.
- If G1 and G2 slip, every extra day applied costs about $3.60 (about $1.50 with Neptune stopped). This is why the apply should come after the prep commit.

Neptune commands (the human runs them; cluster `scholarchain-dev-graph`, from output `neptune_cluster_identifier`):
- status: `aws neptune describe-db-clusters --region us-east-2 --db-cluster-identifier scholarchain-dev-graph --query 'DBClusters[0].Status' --output text`
- stop: `aws neptune stop-db-cluster --region us-east-2 --db-cluster-identifier scholarchain-dev-graph`
- start: `aws neptune start-db-cluster --region us-east-2 --db-cluster-identifier scholarchain-dev-graph`, then poll the status until it is `available`.

Caveats:
- Neptune automatically restarts a stopped cluster after 7 days.
- A stopped cluster cannot be modified, so start it before any plan or apply.
- `/readyz` is 503 while the cluster is stopped. smoke-test.sh's `neptune` step already fails on a stopped cluster, which is the P14-R6 status check.

## 5. Decisions needed from the human (STATUS: BLOCKED-ON human rulings)

| # | Decision | Options | Recommendation |
|---|---|---|---|
| D1 | G1, the AWS-backed runtime | (a) Build it now as Stage A prep: storage, rag, services, build. (b) The task copies the run root from S3 into /tmp and runs the local stand-in; this needs new download code and does not serve from Neptune, DynamoDB or S3 Vectors. (c) Redefine the Stage D gate: load and COMPLETE only, and move the smoke answer to Phase 15 | **(a)**, scoped to the read ports that the smoke query and `/readyz` use. (b) and (c) miss the spec gate. Note that (a) is about 55 to 85 agent-hours with high risk, against a Tuesday teardown |
| D2 | G3, the data | (a) Regenerate run-038f... as v3.1 locally (spark prepares, you run it). (b) A bounded fixture | **(a)**. If the run ID changes, re-pin the gold plans (rag) |
| D3 | G2, the loader entry point | (a) A `Main` subcommand dispatching to a storage `LoadStoresMain` (no Terraform). (b) An ENTRYPOINT change. (c) A separate task definition (+1 resource) | **(a)** |
| D4 | G4, loader runner and upload | (a) `scripts/load-stores.sh` (human-only) with Option A run-task, which also uploads the export and embedding cache with conditional puts. (b) A separate upload script | **(a)**: one script, one approval record |
| D5 | G10, request-state stores | (a) In-memory plus `query_max_count = 1`, disclosed. (b) DynamoDB adapters now | **(a)** (your default) |
| D6 | Optional Terraform | T4, T5, T6, T7, and dropping the Voyage injection | **T6 yes** (avoids a Phase 15 re-plan; IAM review); T4 as a run-task override, not Terraform; T5, T7 and the Voyage drop no. Keep the plan delta minimal |
| D7 | Request-state deployment overlap | (a) Accept the brief two-task overlap at deploy and disclose it. (b) Deployment minimum 0 / maximum 100 percent (downtime per deploy) | **(a)** |
| D8 | Stage B "approval plan" | Only the bootstrap plan can be approved in Stage B. The full plan needs the bootstrap commit (C3), so its approval happens inside Stage C. Confirm that Stage B approves the bootstrap plan and that Stage C holds a second plan and approval | **Confirm** |
| D9 | Deployment-record ownership (P14-R9 conflict) | (a) `releases/deployments/*.json` generated (written by deploy.sh), and `releases/deployments/*.md` (the deployment report) owned by deploy-engineer. (b) All of `releases/deployments/**` generated, with the report moved to another path | **(a)**. Same pattern for `releases/pipeline-runs/**` and the new `releases/load-runs/**` |
| D10 | Load approval record and run record | Proposed: `releases/approvals/dev-load-<run-id>.md` (human), with keys run_id, load_manifest_sha256, env, account, region, approved_by, approved_utc, max_cost_usd; the run record `releases/load-runs/dev-<run-id>.json` (generated) | **Approve as proposed** |
| D11 | Model ID drift (G11) | (a) Bind `runtime.llm.model-id` to the Terraform env var. (b) Document that the rag default `claude-haiku-5-5` is used and drop the unused env var | **(a)**, a small domain/rag change |
| D12 | Timing | (a) No apply until the prep is reviewed, checked and committed. (b) Bootstrap now, and build in parallel | **(a)** for the full apply. The bootstrap apply (ECR and secret containers, a few cents a day) may go ahead once T1 is committed, if you want the secrets in place early |

After your rulings, the orchestrator writes `human-rulings.md` verbatim and issues the prep work orders in the order of section 2, A2.

## 6. Secret-put commands (P14-R5; for Stage C2, recorded here for review)

Run each line on its own, in your own terminal (not Claude Code), with the scholarchain temporary credentials exported and `AWS_REGION=us-east-2`. No value is echoed or written to a file.

**Superseded by ruling S1 (2026-11-22, human-rulings.md):** the command-line `--secret-string "$SC_SECRET_VALUE"` form originally drafted here is withdrawn, because it puts the value in the aws process's argv. Use only the stdin form in `stage-b-commands.md` ("First Stage C command"), which passes the value as `printf '%s' "$SC_SECRET_VALUE" | aws secretsmanager put-secret-value ... --secret-string file:///dev/stdin`.

The `printf` line keeps the API token in a mode-600 file outside the repository, so that later `SC_SMOKE_API_KEY` can be read from it with `read -r SC_SMOKE_API_KEY < ~/scholarchain-runs/phase-14/smoke-api-key` without displaying it. Skip it if you prefer to keep the token in a password manager. Record only the ARN and version ID that each put prints. The secret names follow `identity/main.tf:181-191` and will be re-checked against the final Terraform outputs before Stage C.
