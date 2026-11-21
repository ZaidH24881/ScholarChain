# Phase 12 carry-forward list (orchestrator, 2026-11-20; completed at phase close)

| Id | Owner | Target | Reason |
|---|---|---|---|
| Worker and SQS (human rulings Q1) | storage-engineer, service-engineer, then infra-engineer | Phase 14 | The application has no SQS consumer. Async jobs run in the query-service process, and the loaders have no runner yet. If a queue is needed, storage and service define the queue/DLQ config keys and a worker entry point, and infra sets `worker_queue_name`. Otherwise the SQS/DLQ item is documented as a justified deviation: "not used by the implemented architecture". Do not build an unused queue. |
| Loader runner (WO 03; B08-2) | storage-engineer, infra-engineer | Phase 14 | The `<p>-loader-task` role exists (ECS-task trust, attached to no service). Phase 14 chooses where the DynamoDB, S3 Vectors, and Neptune loaders run, and wires the role. |
| storage-contract.md:217 `by-target` versus the code's `entity-link-by-target` (rulings-04 item 6) | storage-engineer | Phase 14 | Contract wording drift; Terraform follows the code. |
| storage-contract.md:124 "project KMS key" (rulings-04 item 6) | storage-engineer | Phase 14 | This contradicts P12-R4a (no customer-managed keys). Correct it to the AWS-managed or AWS-owned encryption actually used (SSE-S3 and the service defaults). |
| `dynamodb.index-prefix` has no config key or env binding (WO 01) | domain-engineer, storage-engineer | Phase 14 | The Terraform GSI prefix defaults to empty. |
| `run-experiment.sh` and `archive-evidence.sh` (rulings-04 item 3; WO 12) | infra-engineer | when they are authored | Both are human-only (executor `none`, settings.json deny). Both must refuse when CLAUDECODE is set. `run-experiment.sh` runs EMR, SQS, and LLM load, so it is AWS and paid throughout. `archive-evidence.sh` does CloudWatch export and S3 upload. Split APPROVED by the human (human-rulings-04, appended ruling): a local-only collector (agent-runnable; it needs a new script-authority row by factory-engineer) plus a human-only upload script (CLAUDECODE refusal, settings.json deny). Target: the phase that implements it. |
| Experiment derivation scripts (WO 12, open decision 4) | factory-engineer, human | Phase 15/16 | experiment-engineer law 7 requires tables and plots derived by script, but no file under `experiments/**` may be executed. This needs a ruling on a local derivation entry point in the script-authority table. |
| Absolute-path settings.json deny entries (WO 12, open decision 2) | human | optional | Not added, because they would hardcode a machine path. The guard already refuses the absolute form (probes). |
| EMR service-linked role (rulings-02 item 2) | human (via the human-run deploy.sh) | Phase 14 | Created once, idempotently, by deploy.sh. |
| Live verification of every CLI call and jq filter in the scripts | human, deploy-engineer (verify) | Phase 14 | No script has run against AWS. |
| B16-1: agent-side release-tree check weaker than the script (renames, merges, 200-commit cap, SHA form) | factory-engineer | before the Phase 14 deploy, or human decision | Fails safe, because deploy.sh and rollback.sh are authoritative. |
| B16-2: CLAUDECODE rule misses `$'…'` quoting, tcsh `unsetenv`, and fish `set -e`; not documented in limitation 18 | factory-engineer | Phase 14, or human decision | Defense in depth only. |
| B16-3: `/deploy` lacks the first-deploy bootstrap variant | factory-engineer | before the Phase 14 first deploy | A command prepared from the template fails closed in deploy.sh. |
| B16-4: `infra-engineer.md` law 6 "refuse dirty trees" wording | factory-engineer | Phase 14 | Wording only (WO 14 open decision 3). |
| WO 14 open decisions: `git merge-base` for deploy-engineer (not added); breadth of the CLAUDECODE rule (ratify or narrow) | human | gate | See `work-order-14-report.md`. |
| PutAutoTerminationPolicy tag-condition timing (WO 11 risk) | human, infra-engineer | Phase 14 smoke run | If EMR checks the tag before tagging, RunJobFlow fails before any cluster exists. The fix is to drop the tag condition. |
| Metric-math alarm billing (reviewer risk) | infra-engineer | Phase 14 | A few cents at most. |
| Neptune and NAT prices, free-trial eligibility (Q2, rulings-02 item 4) | human | before sign-off | The human verifies them. |
