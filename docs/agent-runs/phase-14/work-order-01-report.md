# Work order 01 report: infra-engineer (final report, saved by the orchestrator; command list summarized, findings verbatim in substance)

STATUS: BLOCKED-ON
OWNER: infra-engineer
WORK ORDER: docs/agent-runs/phase-14/work-order-01-infra-engineer.md (Phase 14, Stage A, read-only readiness investigation)
FILES CREATED: none. FILES MODIFIED: none.

COMMANDS RUN: 63 read-only steps (Read of infra/terraform modules, tfvars, outputs, scripts, docs/reproduce.md, phase-12/13 evidence; rg searches; aws-docs MCP reads of API_TaskOverride, API_ContainerOverride, API_RunTask, Neptune bulk-load-data and manage-console-stop-start; terraform MCP registry read of aws_neptune_cluster_instance 6.70.0). Command 51 (`rg -n` with an alternation pattern on GraphVectorAdapters.scala) REFUSED by guard-dangerous.sh: "Blocked: Executing '/loader' is denied: it is outside the approved script locations." Not retried; own pattern broke common-rules.md:22-25; the question (Neptune data-plane calls of the loader) is covered by WO 02. See refusals.md row 2.

TEST / VALIDATION RESULTS: none run (read-only).
PLAN SUMMARY: no plan run. Baseline plan-04: add=173 change=0 destroy=0; plan_file_sha256 c71ac072269d6b88779fcad87565558e8ff4d3b4315cfbe5555f41b76d55201d; normalized 6d28bd9a93377393cdc6352438afb18c4d3300a1d0cdb3842bc24d4be6bd3fc1; account 653749717498; us-east-2 (plan-summary-04.txt:4-5,18-22). Plan-04 was made from a dirty tree (`source_git_clean: false`, plan-summary-04.txt:7-8), so deploy.sh can never apply it; a fresh plan is needed in any case.
STATEFUL REPLACEMENTS: none proposed.
IAM CHANGES (proposed, none made): optional iam:PassRole on the loader role for the reserved deployment role; optional removal of the tag condition on PutAutoTerminationPolicy. Both need security review.
HIGH-COST RESOURCES: Neptune db.t4g.medium (~$0.087/h, high $0.098), NAT gateway plus EIP (~$0.050/h); transient EMR in Phase 15. Estimates; human verifies (cost-estimate.md:9-11).
ENV VARS (names only): AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY, AWS_SESSION_TOKEN, AWS_CREDENTIAL_EXPIRATION (optional), AWS_REGION / AWS_DEFAULT_REGION (us-east-2), HOME, JAVA_HOME (package.sh), SC_SMOKE_API_KEY, CLAUDECODE (unset for human-only scripts).

## Q1 Loader runner (P14-R2 a)
Q1a loader-task role:
- S3 read of exports: yes, GetObject on graph/, rag/, semantic-context/, ListBucket on those prefixes (identity/main.tf:431-439, 450-470). Missing if manifests live under curated/, reports/ or artifacts/.
- Neptune staging write: PutObject on graph/neptune-staging/ (identity/main.tf:441-448; locals.tf:37).
- DynamoDB: Get/Query/BatchGet/Put/Update/BatchWrite/DescribeTable on analytics tables plus artifact-registry, run-ledger, entity-link-cache and GSIs (identity/main.tf:399-411; main.tf:116). No DeleteItem (suits P14-R4).
- S3 Vectors: PutVectors, Get, List, Query, GetIndex on the 5 indexes; ListIndexes, GetVectorBucket (identity/main.tf:413-429). No DeleteVectors.
- Neptune: connect, StartLoaderJob, GetLoaderJobStatus, ListLoaderJobs, CancelLoaderJob, ReadDataViaQuery, GetQueryStatus (identity/main.tf:385-397, 170). No WriteDataViaQuery or DeleteDataViaQuery; needed only if the loader writes through openCypher (WO 02).
- Neptune loader role ARN env only in `worker_extra_environment` (main.tf:245-247; runtime/main.tf:164,177); pass via `containerOverrides.environment`.
- Model keys injected by the execution role; logs via execution role on the query log group.
Q1b overrides: TaskOverride supports `taskRoleArn`, `executionRoleArn`, cpu, memory; overrides JSON max 8192 chars. `containerOverrides` has `command` and `environment` but no `entryPoint`; ENTRYPOINT `java -jar /opt/scholarchain/app.jar`, so the command is args to `scholarchain.services.Main`, which rejects unknown options. No loader mode exists: blocker, owned by storage/service. Loader role trust covers run-task (identity/main.tf:197-215, 378-382). PassRole needed only by the run-task caller (human, covered by AccountFullAccessRole); Neptune uses the cluster-associated bulk-load role (neptune/main.tf:198). Deployment role reserved and unused (identity/main.tf:580-590).
Q1c network: tasks reach Neptune 8182 from the query or worker SG (network/main.tf:322-348). Use the worker SG (no ingress; unconditional, in plan-04: network/main.tf:270-278; plan-normalized-04.txt:131,142,144,147). Its ID is not an output (outputs.tf:176-192). Bulk-load role associated with the cluster, reads graph/ only (neptune/main.tf:150-179, 198). S3 and DynamoDB gateway endpoints on app and data route tables (network/main.tf:216-227). S3 Vectors via NAT 443. run-task not registered in Cloud Map.
Q1d task definition: 256 CPU / 1024 MiB ARM64 (dev.tfvars:40-41); override at task level (e.g. 1024/4096). MaxRAMPercentage 75. Read-only root, writable /tmp. Logs on the query group; loader `Exception` lines feed `ServiceErrorLines`, can trip the `errors` alarm (threshold 5 in 5 min) (observability/main.tf:88-99,119-168).
Q1e alternatives: A run-task on the query task definition with overrides (pick; 0 new resources; required: one new root output, loader SG id; optional: loader role ARN in shared env, deployment PassRole). B separate loader task definition (+1 or +2 resources; entryPoint possible; cleaner logs). C Step Functions runTask.sync (+4, more IAM). D EMR step (widens EMR role, +2 SG rules, costlier). E SQS worker (rejected by ruling).
Q1f `scripts/load-stores.sh` sketch (human-only, does not exist): flags `--env dev`, `--terraform-outputs`, `--run-id`, `--load-manifest s3://...`, `--approval-ref releases/approvals/dev-load-<run-id>.md`, `--expect-account`, `--task-definition <family:revision>` (pinned), optional `--task-cpu/--task-memory`, `--timeout` (max 7200), `--phase`, `--dry-run`, `-h`. CLAUDECODE refusal exit 4 in every mode; settings denies in all 6 forms; script-authority row `none`, env-required yes (factory-engineer). STEPs: guard, args, tools, region, credentials, git-tree, approval (record committed at HEAD with run_id, load_manifest_sha256, env, account, region, approved_by, approved_utc, max_cost_usd), outputs, account, preflight (Neptune `available`, manifest head-object and sha256), run-task (FARGATE, `--client-token load-<run-id>`, app subnets, loader SG, no public IP, overrides: taskRoleArn loader, cpu, memory, command, env), wait (describe-tasks every 15 s up to timeout; on timeout one stop-task, store stays not-COMPLETE, exit 1), result (exitCode, stopCode, stoppedReason; log stream; bounded get-log-events for counts), record (path is a ruling, e.g. `releases/load-runs/dev-<run-id>.json`). Run log teed to `~/scholarchain-runs/phase-14/<utc>-load-stores.txt`. Exit codes 0-4. Every aws call 120 s. Effort: infra 6-8 h; factory 2-3 h; loader entry point per WO 02/03. Risk medium.

## Q2 Worker and SQS (P14-R2 d)
SQS queue, DLQ, policies, worker task definition, service, autoscaling, step policies, SQS alarms, worker log group, loader queue IAM, deployment PassRole on loader, DLQ alarm term and dashboard widget: all gated on `worker_queue_name != null` (default null), 0 in plan-04 (workflow/main.tf:186-187, 611-663; runtime/main.tf:197, 388-534; identity/main.tf:479-496, 584; observability/main.tf:79, 230, 257-269, 379-391; variables.tf:416-421). Worker SG and its 3 rules are unconditional (4 resources; reused by the loader). No script references SQS. Nothing in plan-04 depends on SQS; deviation already stated at dev.tfvars:38-39. Option 1 (recommended): leave gated code, 0.5 h docs, delta 0. Option 2: delete gated code, 2-3 h, delta still 0.

## Q3 Query service sizing
desired already 1 (dev.tfvars:42; runtime/main.tf:324, ignore_changes 351-353). `query_max_count = 1` in dev.tfvars:43 (validation [1,2], variables.tf:405-414): value change on `module.runtime.aws_appautoscaling_target.query`, 173 unchanged. Rolling overlap min 100 / max 200 (runtime/main.tf:327-328): 2 tasks briefly during each deploy; strict single task needs min 0 / max 100 (module change, downtime). Recommend disclose, not change. CPU target-tracking stays inert at min=max; its AlarmLow normally sits in ALARM, so exclude it from the "no critical alarm" check.

## Q4 Phase 13 carry-forwards (infra part)
- P13-3-2 `sc_on_err` exit status: scripts/lib/common.sh:202-207, 250; 1 h; exit 1 makes docs/agents.md:190 true; documentation-engineer updates reproduce.md:972-979.
- P13-3-3 state-backup paragraphs: deploy.sh:91-94, rollback.sh, cleanup.sh headers; 0.5 h.
- P13-3-4 verify-release-tree header: verify-release-tree.sh:23-24; 0.25 h.
- Run logs at `~/scholarchain-runs/<phase>/`: keep the human `tee` (reproduce.md:278-281); collect-evidence.sh:151-172 gains `--runs-dir` (default `~/scholarchain-runs/phase-<NN>`) with the secret screen; 2 h; factory wording note (collect-evidence reads outside the repo). Self-teeing inside scripts not recommended.
- collect-evidence collects only `*.json` release records (collect-evidence.sh:172); add `*.md`; 0.25 h.
- Pipeline `--approval-ref` bound to a committed record (run-bounded-pipeline.sh:527-532; reproduce.md:737-738): record `releases/approvals/dev-pipeline-<label>.md` with label, inputs_sha256, env, account, max_cost_usd, approved_by, approved_utc; 3 h; factory text for /run-pipeline.
- Dry-run WARN wrap: run-bounded-pipeline.sh:807,809 with `IFS=$'\n\t'` at :130; join with `local IFS=' '`; 0.25 h.
- PutAutoTerminationPolicy tag condition (workflow/main.tf:538-547): drop now, 0.25 h, value change; needs human security review.
- Metric-math alarm billing: about 14 alarm metrics vs a free tier of 10 (unverified), about $0.03 for 60 h; accept.
- Reviewer additions (`*.tfplan` read deny; `generated` for releases/deployments/** and releases/pipeline-runs/**): factory only. Conflict: P14-R9 has deploy-engineer write `releases/deployments/dev-<utc>-<sha12>.md` but marks it generated. Human ruling needed.

## Q5 Terraform changes (against plan-04: 173/0/0)
- T1 (required): remove `depends_on = [module.workflow]` from module "runtime" (main.tf:255). `plan.sh --target ecr-bootstrap` targets `module.runtime.aws_ecr_repository.services` (plan.sh:151-153); module-level depends_on plus `-target` pulls all of module.workflow and its dependencies into the bootstrap plan, and deploy.sh refuses a bootstrap plan with more than 5 resources (deploy.sh:74-76). Reasoned, not observed. Delta 0.
- T2 (required): output `loader_security_group_id` = `module.network.security_group_ids["worker"]` (outputs.tf). Delta 0.
- T3: `query_max_count = 1` (dev.tfvars:43). Value change.
- T4 (optional): loader role ARN in shared env (main.tf:206-247), or use an override.
- T5 (optional): deployment PassRole incl. loader (identity/main.tf:584).
- T6 (optional): drop PutAutoTerminationPolicy tag condition (workflow/main.tf:538-547).
- T7 (optional): remove SQS/worker code.
Expected plans: bootstrap add=5 (ECR repository, lifecycle policy, 3 secrets); full plan add=168 (5 + 168 = 173). The task definition always differs from plan-04 (new image_tag). Explain the approval plan as a line diff of plan-normalized-04.txt.

## Q6 Cost and time
- Apply 20-30 min (Neptune about 10-25 min, estimate); script apply bound 3600 s (deploy.sh:110-111); ecs wait at most 1200 s (deploy.sh:111; common.sh:1861).
- Burn, Neptune running: $0.1505/h (NAT 0.045 + EIP 0.005 + Neptune 0.087 + Fargate 0.0117 + Secrets 0.0017 + Cloud Map 0.0001; high $0.1615) (cost-estimate.md:17-30).
- Burn, Neptune stopped: about $0.0635/h; still billed NAT, EIP, Fargate, Secrets, Cloud Map, Route 53 zone ($0.50 flat), Neptune storage and backups, ECR storage, API Gateway requests.
- Loader run about $0.15; smoke well under $0.05; Phase 15 pipeline $1.50 typical, $2.14 cap case; EMR endpoint up to $0.24/AZ-day (cost-estimate.md:36-49, 127-138). CPU-credit risk expected $0, worst $14.40 (cost-estimate.md:96-108).
- 60 h projection: always on $9.72 point / $10.57 high; plus loader, smoke, one Phase 15 pipeline, EMR endpoint $12.06 / $14.16; same with Neptune stopped 20 h overnight $10.32 / $12.20. All under $20 and $24 unless CPU credits approach worst case.
- Neptune commands (cluster `scholarchain-dev-graph`, output `neptune_cluster_identifier`, neptune/main.tf:92): status `aws neptune describe-db-clusters --region us-east-2 --db-cluster-identifier scholarchain-dev-graph --query 'DBClusters[0].Status' --output text`; stop `aws neptune stop-db-cluster --region us-east-2 --db-cluster-identifier scholarchain-dev-graph`; start `aws neptune start-db-cluster --region us-east-2 --db-cluster-identifier scholarchain-dev-graph`, then poll to `available`. Auto-restart after 7 days. A stopped cluster cannot be modified: start before any plan or apply (README.md:175). smoke-test.sh fails its `neptune` step on a stopped cluster (smoke-test.sh:424).

## Q7 Runbook, Stages B to D ([M] = missing)
B1 human commits prep. B2 human verifies prices and free trial. B3 package.sh --env dev (releasable). B4 human bootstrap plan `scripts/plan.sh --env dev --phase 14 --target ecr-bootstrap --expect-account <id>`, expect add=5 [M: T1 first]. B5 human approval record. B6 agent verify-release-tree.sh. B7 human deploy.sh and rollback.sh dry runs (rollback dry run checks local things only; no rollback plan before a first deploy). C1 human `deploy.sh --env dev --bootstrap-ecr ...`. C2 human puts secrets `scholarchain-dev/anthropic-api-key`, `scholarchain-dev/voyage-api-key`, `scholarchain-dev/api-auth-token` (identity/main.tf:181-191). C3 human commits bootstrap evidence and the deployment record JSON. C4 package.sh at new HEAD. C5 full plan, expect add=168. C6 approval record. C7 verify-release-tree.sh. C8 deploy.sh dry run then real. C9 digest and revision check [M: script compares only the image tag suffix of running tasks (common.sh:1871, 1889), not `imageDigest` vs `pushed_digest`; 0.5 h]. C10 smoke-test.sh with `--api-endpoint`; /readyz 503 is reported as FAIL (smoke-test.sh:313-317) [M: no expected-unready flag]. D1 upload the approved run [M]. D2 load approval record [M: format]. D3 load-stores.sh [M: script, loader entry point, T2]. D4 /readyz 200 [M: services use in-memory stores and the local runtime stand-in; WO 03]. D5 smoke-test.sh `--require-query --researcher <gold-pair id> --expect-sha <sha>`. D6 alarm check [M: no script reads alarm state; add a read-only describe-alarms step over `alarm_names`, excluding target-tracking alarms]. D7 stop Neptune unless Phase 15 starts within 2 h.

## Assumptions
T1 semantics reasoned, not observed; Neptune bulk loader needs no caller PassRole; prices and durations are estimates.

## Risks
T1 bootstrap refusal (high likelihood, fail-safe); no loader entry point and no AWS-backed runtime; loader logs trip the `errors` alarm; brief 2-task overlap at deploy; CPU-credit tail; sequencing: only the bootstrap plan can be approved in Stage B, the full approval plan follows the bootstrap commit.

## Decisions needed (agent recommendations)
1. T1 remove runtime depends_on (yes). 2. Loader option A with worker SG plus T2 (yes). 3. SQS keep gated code (recommended) or delete. 4. `query_max_count = 1` (yes), accept and disclose deploy overlap. 5. T6 now; T4 as override; T5 optional. 6. Deployment-report `.md` ownership conflict. 7. Whether "the approval plan" in Stage B is the bootstrap plan. 8. Load approval-record format and load run-record path.

BLOCKED-ON OWNER: orchestrator (refused search; covered by WO 02); human (rulings 1-8).
NEXT GATE: human rulings, prep work orders, fresh human plan, approval, code review.
