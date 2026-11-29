# ScholarChain runbook (dev)

Owner: `documentation-engineer` (Phase 17, work order 01, 2026-11-26 UTC). Every cloud step is
run by the human, outside Claude Code, in profile mode (`aws login --profile scholarchain`, then
`SC_AWS_PROFILE=scholarchain-process`; [`reproduce.md`](reproduce.md), section 3.1). Agents prepare
commands and verify recorded output ([`agents.md`](agents.md), script-authority table). The live
steps L1 to L10 are on the human sheet
[`docs/agent-runs/phase-17/live-session-sheet.md`](agent-runs/phase-17/live-session-sheet.md)
(assembled by the orchestrator; not yet present when this page was written).

Resource names (dev): ECS cluster `scholarchain-dev`; services `scholarchain-dev-query`,
`scholarchain-dev-graph`, `scholarchain-dev-evidence`; Neptune cluster `scholarchain-dev-graph`;
API `https://gsaqqyw5g0.execute-api.us-east-2.amazonaws.com` (torn down on 2026-11-29, so it no
longer serves; section 7.1)
([deploy 03 report](../releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md);
[deploy 10 report](../releases/deployments/dev-20261123T090555Z-f159038ac0d1.md)).

## 1. Deployment

Follow [`reproduce.md`](reproduce.md), section 5 steps 3 to 7, with the Phase 15 order in section
15.1: package at a clean commit, `scripts/plan.sh`, the human-written approval record,
`scripts/verify-release-tree.sh`, the `--dry-run` of `scripts/deploy.sh`, then the real deploy.
The final deployment is deploy 03, commit `8ba39db96a7cf332e5bd5da6ef9745744d319499`, plan sha256
`34bf8934...55ab`, digest `sha256:57c44467...9d01`, task definitions query 8, graph 3, evidence 3
([deploy 03 report](../releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md)).

## 2. Smoke tests

- Agent-safe, no credentials: `scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json --http-only`
  (health, three readiness checks, error path).
- Release gate (human, one paid query): the `--require-query` command in
  [`reproduce.md`](reproduce.md), step 8, with `SC_SMOKE_API_KEY` set. Only `RESULT smoke=full`
  with exit 0 passes. Neptune must be `available`, or the `neptune` step fails.
- Last recorded: smoke 03, `RESULT smoke=full`, answer `PARTIALLY_SUPPORTED`, 1 of 8 claims
  verified, the `POST` returned `504` and the first job poll returned the answer
  ([deploy 03 report](../releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md), section 6).
- `/healthz` answering does not mean ready: use `/readyz` (deploy 10 report, item 6).

## 3. Common failures, with observed cases

| Symptom | Observed case | Cause (as recorded) | Action |
|---|---|---|---|
| EMR cluster ends `TERMINATED_WITH_ERRORS`, step `CANCELLED`, `VALIDATION_ERROR` | `exp-a-hadoop-001`, 2026-11-24, cluster `j-0357223HXCSFXNR9LF4` | the master security group "does not have any egress rule" ([`exp-a-hadoop-001-output.txt`](agent-runs/phase-15/exp-a-hadoop-001-output.txt), lines 176-177; [repair log](agent-runs/phase-15/repair-log.md) E-1) | fixed in Terraform (work orders 35 and 35b); rerun with a new label (`exp-a-hadoop-002`, proven). Never reuse a label |
| Store load reports S3 Vectors FAILED with rejects | load 01, 2026-11-24 03:35Z: Neptune and DynamoDB COMPLETE, S3 Vectors 0 of 6,039, 322 rejects ([`load-01-task.log`](agent-runs/phase-15/load-01-task.log)) | inferred: empty filterable metadata lists; the log holds no reason ([`summary.md`](../experiments/results/summary.md), Track 2) | fix in commit 95a4aca; rerun COMPLETE 6,039 of 6,039, verified twice ([`releases/load-runs/`](../releases/load-runs/)). `load-stores.sh` never deletes or reruns a task by itself |
| ECS service running below desired; deploy `verify` fails | deploy-03 to deploy-08 of Phase 14: the query service never had a running task; tasks exited with code 1 about 3 s after start ([incident](incidents/2026-11-23-deploy-07-query-crash-loop.md)) | `models.embedding-model-version` reached the container as `CHANGE_ME`; a second latent fault, a non-writable `/tmp` audit root | fixed forward in `633efd9`; the offline gate `query-task-env` in `scripts/check.sh` now blocks the gap. Read the task stop reason and logs read-only (`/incident`) |
| `/readyz` answers 503 | Phase 14 smoke 3: four 503s, then 200 after 41 s, during startup ([deploy 10 report](../releases/deployments/dev-20261123T090555Z-f159038ac0d1.md), line 86). Experiment F: 3,897 `NOT_READY` answers from the replacement graph task while it started ([`summary.md`](../experiments/results/summary.md), experiment F) | startup still loading data; or, with backend `aws`, no COMPLETE load of the same run ID: a refused open keeps `/readyz` 503 for the task's life ([`reproduce.md`](reproduce.md), section 15.2). A 503 caused by a missing COMPLETE run: no observed case in the files read | wait up to `--readyz-wait`; for `aws`, load first (COMPLETE record in `releases/load-runs/`), then switch the backend by plan and deploy |
| Smoke `neptune` step fails; graph reads of the `aws` backend fail | Neptune was stopped at 2026-11-25T01:09:57Z (requested; [Phase 16 human gate](agent-runs/phase-16/human-gate.md), Cost) | the cluster is stopped; a stopped cluster cannot be modified either | start it (L1) and poll until `available` (L2), commands in [`reproduce.md`](reproduce.md), section 13 "Neptune stop and start". AWS restarts a stopped cluster after seven days |
| Synchronous query `504 DEADLINE_EXCEEDED` | smoke 03 (17,404 ms of stages against 15,000 ms); experiments D and F | slow resolver and synthesis stages | poll `GET /v1/jobs/<jobId>/result`; an idempotent replay returns the stored 504 |
| Execute run refused, exit 4, before any AWS call | two Spark execute starts, 2026-11-24 08:51Z (dirty tree); two dry runs failed the budget step (ledger line form) ([repair log](agent-runs/phase-15/repair-log.md) E-7) | `run-bounded-pipeline.sh --execute` needs a fully clean tree and a ledger with exactly one `CUMULATIVE_AWS_SPEND_USD=` line | commit first; tee logs outside the repository |

## 4. Rollback

Human-run only, through [`/rollback`](../.claude/commands/rollback.md) and
[`reproduce.md`](reproduce.md), step 12: a rollback plan
`scripts/plan.sh --env dev --phase <NN> --image-tag <earlier approved sha> --expect-account <id>`,
its approval record, `scripts/verify-release-tree.sh`, then `scripts/rollback.sh ... --dry-run`
and the real run. No rollback has been run in this project. From deploy 03 the earlier approved
image is `28185d37c89b2edddd841763ee81da018bd54a28`; whether a plan for it would also restore the
serving settings was not checked
([deploy 03 report](../releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md), section 9).

## 5. Incident escalation

The orchestrator sends `/incident` to `incident-responder`: read-only diagnosis, the report under
`docs/incidents/`, re-verification with `scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json`.
It may recommend a rollback, which goes to `deploy-engineer` through `/rollback`. Data, security, or
destructive actions stop at a human gate ([`agents.md`](agents.md), "Escalation policy"). The one
recorded incident is [2026-11-23-deploy-07-query-crash-loop](incidents/2026-11-23-deploy-07-query-crash-loop.md).

## 6. Neptune stop and start

[`reproduce.md`](reproduce.md), section 13. Cost while running: about 0.093 USD per hour
([Phase 17 plan](agent-runs/phase-17/plan.md), finding 5, an estimate).

## 7. Cleanup

Order (P17-R5; [`reproduce.md`](reproduce.md), step 13). Every step is human-run.

1. **Rehearsal, A6** (no AWS call): `scripts/cleanup.sh --env dev --confirm-account <12-digit account id> --dry-run 2>&1 | tee docs/agent-runs/phase-17/cleanup-dryrun.txt`.
   Earlier rehearsal: [`dryrun-cleanup.txt`](agent-runs/phase-13/dryrun-cleanup.txt) (Phase 13).
   Recorded in Phase 17: [`cleanup-dryrun.txt`](agent-runs/phase-17/cleanup-dryrun.txt), `exit=0`.
2. **Preconditions:** the demo is recorded (L9); the evidence is committed; the log-group export
   decision is recorded under `docs/agent-runs/phase-17/`. `--keep-log-groups` does not keep the
   Terraform-managed log groups (section 7.2, CF-15), so keeping log data needs an export before
   the teardown.
3. **Inventory** (read-only): `scripts/cleanup.sh --env dev --confirm-account <12-digit account id> --list-only`.
   Review it for: the EMR-created interface endpoint `vpce-0546ed2ed603baaf0` (reported by smoke 03
   as an EMR network leftover, billed per hour); any EMR clusters, security groups, or endpoints
   left by `exp-a-*`; the Neptune cluster (start it first if needed: a stopped cluster cannot be
   modified, and whether `cleanup.sh` handles a stopped cluster was not determined,
   [work order 04 report](agent-runs/phase-17/work-order-04-report.md)).
4. **Teardown, C4:** `scripts/cleanup.sh --env dev --confirm-account <12-digit account id> 2>&1 | tee ~/scholarchain-runs/phase-17/<utc>-cleanup.txt`.
   Irreversible. It backs up the state before and after, preserves the `reports/` prefix to
   `~/scholarchain-cleanup-preserve/<utc>/`, empties buckets, deletes images, terminates EMR
   clusters, removes EMR-created network resources, applies the destroy, removes leftovers, then
   `verify` (`STEP verify OK` or `REMAINING` lines).
5. **Post-teardown inventory:** run `--list-only` again and record it under
   `docs/agent-runs/phase-17/`; the tagging API can lag by minutes, so rerun to confirm a
   `REMAINING` tagged resource.
6. README section 9: replace `TEARDOWN-DATE` (done: torn down on 2026-11-29).

### 7.1 Recorded teardown, 2026-11-29

The teardown ran with `--keep-log-groups` in two runs, recorded in
[`teardown.txt`](agent-runs/phase-17/teardown.txt) and
[`teardown-2.txt`](agent-runs/phase-17/teardown-2.txt)
([`repair-log.md`](agent-runs/phase-17/repair-log.md), rows T-1, T-2 and T-3). Run 2 destroyed 206
resources (`Resources: 0 added, 0 changed, 206 destroyed`, teardown-2.txt line 11446). The API
URL above no longer serves.

The log groups were not kept. The four project log groups are Terraform-managed, and
`terraform destroy` deleted them (teardown-2.txt, lines 11211-11412), so `--keep-log-groups` had
no effect: its keep message lists no group (line 11458). The log data are lost and no export was
made ([`log-group-decision.md`](agent-runs/phase-17/log-group-decision.md), "Outcome"; repair-log
T-3).

The post-teardown inventory of 2026-11-29T10:04:30Z
([`post-teardown-inventory.txt`](agent-runs/phase-17/post-teardown-inventory.txt)) is empty for
every service (Neptune, ECS, NAT, endpoints, EMR, S3, S3 Vectors, DynamoDB, ECR, Secrets
Manager, logs, Elastic IPs). By ID, vpce-0546ed2ed603baaf0, nat-0cc3e767ca8d52acf and
sg-0b08d32441369967c are not found, and the three EMR clusters are terminated. The two endpoints
vpce-01659d6cea54e43eb and vpce-0bf0df70aa0d13472 were not checked by ID; the full endpoint
listing covers them. The human accepts the verify FAIL below as stale Tagging-API entries
(repair-log, T-2 confirmation).

### 7.2 Known issues of `scripts/cleanup.sh`

All three were observed in the recorded teardown and are not repaired in Phase 17. The script
owner is `infra-engineer`.

- **delete-images fails on multi-arch manifest lists (CF-11).** `batch-delete-image` sends the
  manifest lists and their child images in one batch; ECR reported `ImageReferencedByManifestList`
  for 8 child images, and the step ended `STEP delete-images FAIL batch-delete-image reported failures`,
  `exit=1`, before any Terraform destroy ([`teardown.txt`](agent-runs/phase-17/teardown.txt), lines
  11084-11089). A rerun of the same command completed it: run 2 deleted the 8 remaining images
  and printed `ECR scholarchain-dev-services is empty` and `STEP delete-images OK`
  ([`teardown-2.txt`](agent-runs/phase-17/teardown-2.txt), lines 10877-10883). Carry-forward CF-11
  (repair-log T-1).
- **verify counts Tagging-API entries for deleted resources as REMAINING (CF-12).** After the
  destroy, run 2 ended `STEP verify FAIL 47 billable resource(s) remain (listed above as REMAINING)`,
  `exit=1` (teardown-2.txt, lines 11540-11541). All 47 came from the single Resource Groups Tagging API
  query (18 security-group rules, 14 task definitions, 3 ECS tasks, 3 ECS services, 3 EMR
  clusters, 2 VPC endpoints, 1 security group, 1 NAT gateway, 1 flow log, 1 ECS cluster); every
  service-specific verify query printed no REMAINING, and the human's read-only checks found no
  Neptune cluster, NAT gateway, ECS cluster, instance, Elastic IP or EBS volume. `verify` treats
  every Tagging-API ARN as billable. Carry-forward CF-12 (repair-log T-2). The post-teardown
  inventory of 2026-11-29T10:04:30Z is empty for every service, and the human accepts the 47 as
  stale Tagging-API entries (section 7.1).
- **`--keep-log-groups` does not protect Terraform-managed log groups (CF-15).** The option acts
  only in the remove-leftovers step. The four project log groups are in the Terraform state, so
  the destroy plan lists them and the terraform-destroy step deletes them before remove-leftovers
  runs (teardown-2.txt, lines 11211-11412; the keep message at line 11458 lists none). In the
  recorded teardown the log data were lost and no export was made
  ([`log-group-decision.md`](agent-runs/phase-17/log-group-decision.md), "Outcome"). Operational
  meaning: to keep the log data, an export has to be made before the teardown. Carry-forward
  CF-15 (repair-log T-3).
