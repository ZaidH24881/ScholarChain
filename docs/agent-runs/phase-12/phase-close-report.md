# Phase 12 close report: AWS infrastructure in Terraform

Date: 2026-11-20. Status: **READY-FOR-HUMAN-GATE**. Nothing was applied, committed, tagged, or pushed. Phase 12 AWS spend: **$0.00** (`cost-ledger.md`).

## 1. Final plan (plan-02, run by the human)
- **Files:** `plan-output-02.txt` (6,481 lines, unfiltered) and `plan-summary-02.txt`.
- **Result:** status OK, exit 0, `errored=false`.
- **Counts:** **add=173 change=0 destroy=0**. Stateful deletes or replacements: **0**.
- **Plan file:** `infra/terraform/plans/dev-02-2c88ced4ec89.tfplan`, sha256 `824e9ec7bcab22d26290718ad6501a0148bba477a6dad7813f75001195a7e307`.
- **Target:** account 653749717498, region us-east-2, environment `dev` (the course cleanup-mode environment).
- **Versions:** Terraform 1.17.2, hashicorp/aws 6.70.0.
- **Source:** Git SHA 2c88ced4… with a dirty tree and `source_git_clean=false`. That is expected for an uncommitted review plan; deploy.sh would refuse this plan. Phase 14 makes a fresh plan from the committed tree.
- **Deployment trust:** `arn:aws:iam::653749717498:role/managed/AccountFullAccessRole`.
- **Freshness:** no file under `infra/terraform` changed after plan-02 (last edit 19:13:13 CST; plan ran 20:12:23 CST).
- **History:** plan-01 had add=172. It was superseded by the WO 09 and WO 11 changes: the loader role and its policy were added (+2) and the extra Neptune alarm was removed (−1).

Resources by module (plan-01 baseline, then the plan-02 deltas):

| Module | Count | Contents |
|---|---|---|
| data_lake | 53 | 7 buckets with ownership, public-access block, SSE-S3, versioning (5), lifecycle, logging, and TLS-only policy |
| network | 39 | VPC, 6 subnets in 2 AZs, IGW, 1 NAT gateway with EIP, route tables, S3 and DynamoDB gateway endpoints, flow log, security groups chained by role |
| dynamodb | 16 | 16 on-demand tables (10 GSIs), PITR off in dev |
| s3_vectors | 7 | vector bucket, 5 indexes (1024-dim, cosine), bucket policy |
| neptune | 8 | db.t4g.medium single instance, engine 1.4.8.1, IAM auth, encrypted, not public, 1-day backups, bulk-load role |
| emr | 7 | service role (`AmazonEMRServicePolicy_v2`), instance role and profile, security configuration; no cluster |
| identity | 11 (plan-02) | 3 secret containers (no values); roles ecs-execution, query-task, loader-task (new), and deployment (named-ARN trust) |
| workflow | 4 | transient-EMR state machine (Catch/Retry, terminate on every catchable failure, input validation), its role, and its log group |
| runtime | 20 | ECR (immutable tags, scan on push), ECS cluster, ARM64 Fargate query task (0.25 vCPU, 1 GB), service (desired 1, max 2), Cloud Map, HTTP API with VPC link |
| observability | 8 (plan-02) | 6 alarms (+2 AWS-managed target-tracking = 8), 1 dashboard, 2 metric filters |

## 2. Estimated high-cost resources (estimates; the human verifies prices before sign-off)
| Resource | $/hour | $/day |
|---|---|---|
| Neptune db.t4g.medium | ~0.087 (high 0.098) | 2.09 |
| NAT gateway + EIP | 0.050 | 1.20 |
| Fargate query task (ARM64) | 0.0117 | 0.28 |
| Secrets Manager (3) | 0.0017 | 0.04 |
| Route 53 zone (Cloud Map) | $0.50 flat per month | |
| **Always-on total** | **~0.1505** | **~3.61** |

- **72-hour deployed window:** **$11.53** estimate, $12.51 high (bound $12). With Neptune stopped for 24 h it is $9.44, high $10.16 (`cost-estimate.md` section 2).
- **One bounded pipeline run:** up to about **$2.14** (EMR 3 × m7g.xlarge, 1.5 h), under the $8 per-run cap.
- **Risks:**
  - Neptune unlimited CPU credits: accepted, rulings-02 item 4. The CPU alarm is above 80% for 30 minutes.
  - The EMR-created interface endpoint: about $0.01 per AZ-hour if it is left behind. cleanup.sh removes it and smoke-test.sh reports it.

## 3. Stateful replacements
None. Plan-02 has 0 deletes and 0 replacements; everything is a fresh create.

Later changes to S3 Vectors index properties or DynamoDB keys would force a replacement. deploy.sh refuses stateful deletes and replacements unless `--allow-stateful-destroy` is given, and rollback.sh allows only ECS changes.

## 4. IAM changes (all new; details in `iam-review.md`)
- **query-task (runtime):**
  - read-only on the data: Neptune IAM-auth reads, DynamoDB Get/Query/BatchGet on named tables;
  - conditional writes only on the jobs, idempotency, and query-record tables, plus QuerySessions and EvidenceBundles (ruling Q3);
  - S3 Vectors query/get on the named indexes;
  - S3 GetObject on named prefixes, plus write-once PutObject and GetObject on `reports/*` (Q3, B08-4);
  - Bedrock off by default.
- **loader-task (new, B08-2):** ECS-task trust, attached to no service. It holds the DynamoDB, S3 Vectors, and Neptune StartLoaderJob loader actions on named resources only, with no secrets, ECS, ECR, or IAM actions.
- **deployment:** trusts exactly the named AccountFullAccessRole ARN (B08-1). It is reserved and unused by the current scripts.
- **ecs-execution:** pulls images and reads the secret ARNs.
- **neptune-bulk-load:** rds.amazonaws.com; graph/* read only.
- **EMR service role:** `AmazonEMRServicePolicy_v2`. **EMR instance role:** S3 only.
- **states role:** RunJobFlow with a request-tag condition; `PutAutoTerminationPolicy` on `cluster/*` in this account and region with `elasticmapreduce:ResourceTag/Project` (rulings-04 item 1); no `CreateServiceLinkedRole` (rulings-02 item 2).
- **`*` exceptions E1 to E4:** each one is documented with its AWS reason.

## 5. Gate checklist
| Gate item | Result | Evidence |
|---|---|---|
| No unexplained destroy or replacement of stateful resources | MET | plan-summary-02: 0 deletes and replacements |
| IAM scoped to actual resources and actions | MET | review rounds 2 and 3; iam-review.md |
| Buckets and databases not public | MET | public-access blocks, TLS-only policies, Neptune `publicly_accessible=false`, no CIDR ingress |
| Default capacity bounded | MET | ECS 1/2; EMR on-demand, at most 4, idle ≤ 900 s; API throttling; 7-day logs; 8 alarms |
| Secrets not in source or plan output | MET | review (d) PASS for plan-01 and plan-02; secret containers only |
| Human reviews and signs the plan before any apply | PENDING | human |
| Code reviewer approves the infrastructure diff | MET | WO 16 **APPROVE** (round 3), after WO 08 and WO 13 REQUEST_CHANGES |

## 6. Checks (P12-R8)
- `terraform fmt -check -recursive`: OK. `terraform init -backend=false` and `validate`: Success. Both were re-verified by the orchestrator after every round.
- `bash -n` and `shellcheck -x` (0.11.0): clean on all 9 shell files. The 8 scripts are executable.
- `trivy config` with dev.tfvars: 14 findings (CRITICAL 2, HIGH 4, MEDIUM 1, LOW 7). All were triaged and accepted with written reasons in `security-scan.md`: AWS-owned keys under P12-R4a, HTTPS egress for the LLM APIs, EMR encryption limits on emr-spark-8, Container Insights cost, and PITR off in dev under P12-R5.
- Full non-cloud check (`scripts/check.sh` under Claude Code, check-01): 1809 tests, 1808 passed, 0 failed, 1 skipped; 400 s. No Scala, build, or test source changed in Phase 12.
- `validate-agent-files.sh`: rc 0, 334 hook tests, 528 shell-level passes, 0 failures.

## 7. Work orders
- **infra-engineer:** WO 01 (Terraform), 03, 05, 06, 09, 11, 15 (repairs), 04 (scripts).
- **factory-engineer:** WO 02, 07, 10, 12, 14 (constitutional).
- **code-reviewer:** WO 08 (REQUEST_CHANGES: 3 majors, 8 minors), 13 (REQUEST_CHANGES: 1 major, 3 minors), 16 (APPROVE: 4 minors).

Every finding is in `repair-log.md`. Every human decision is in `human-rulings.md`, verbatim. Orchestrator refusals (6, none retried in another form) are in `orchestrator-refusals.md`.

## 8. Required human actions and decisions
1. **Sign the plan.** Review plan-02 (`plan-output-02.txt`, `plan-summary-02.txt`), verify the account, region, and checksum, and sign it in `human-gate.md`.
2. **Verify prices:** Neptune db.t4g.medium and NAT in us-east-2, and Neptune free-trial eligibility (`cost-estimate.md`; rulings Q2 and rulings-02 item 4).
3. **Accept the trivy triage** (`security-scan.md`, 14 accepted findings).
4. **Ratify the constitutional change set**, then start a fresh session:
   - WO 02: P12-R9 AWS-access wording, B35a-8.
   - WO 07: script-authority table, with the human executing the AWS-mutating scripts.
   - WO 10: env-required column, refusal text.
   - WO 12: run-experiment and archive-evidence human-only, settings.json denies, deploy-engineer read-only.
   - WO 14: release-tree rule, rollback-plan gate, CLAUDECODE tampering rule, limitation 18.
   - Diffs: `work-order-02-report.md`, `-07-report.md`, `-10-report.md`, `-12-report.md`, `work-order-14-diff.txt`.
5. **Decide the WO 14 open decisions:**
   - whether to add `git merge-base` for deploy-engineer (the orchestrator recommends no);
   - whether to ratify or narrow the breadth of the CLAUDECODE rule.
6. **Decide whether B16-1 to B16-4 are fixed now or in Phase 14.** They are minor and fail safe (`carry-forward.md`). B16-1 and B16-3 matter before the first Phase 14 deploy.
7. **Worker and SQS (ruling Q1(c)):** the application has no SQS consumer. Async jobs run in the query-service process (QueryService.scala:18-23), and the loaders have no runner yet. In Phase 14, storage and service decide whether a queue is needed:
   - if it is, they define the queue/DLQ keys and a worker entry point, and infra sets `worker_queue_name`;
   - if not, the SQS/DLQ item is a justified deviation: "not used by the implemented architecture".
   
   The Step Functions failure paths are handled inside the state machine: Catch/Retry, terminate on failure, Fail states with an error and a cause, and ERROR logging.
8. **Human actions not available to agents, or in this account:**
   - Cost-allocation tag activation: a human action, possibly not available because advanced features are off.
   - `aws_budgets_budget` is off by default; the account already has the $24 spend limit with 50/75/90% alerts.
   - The secret values (Anthropic, Voyage, API auth token) go in out of band in Phase 14.
   - The EMR service-linked role is created once by the human-run deploy.sh (rulings-02 item 2).
   - The remote-state bootstrap apply is in Phase 14 (README).
9. **Commit Phase 12 and write `human-gate.md`.** Agents do not commit.

## 9. Carry-forwards
See `carry-forward.md`. Main items:
- worker and SQS decision; loader runner;
- storage-contract.md:217 `by-target` and :124 "project KMS key", which must be corrected to the AWS-managed encryption actually used (rulings-04 item 6);
- the `dynamodb.index-prefix` key;
- run-experiment and the archive-evidence split (approved: an agent-runnable local collector plus a human-only upload);
- B16-1 to B16-4;
- the PutAutoTerminationPolicy tag-timing risk;
- live verification of every script CLI call;
- the Phase 11 items still targeted at later phases.

Phase 11 items targeted at Phase 12 and not done here: B05-11 (sbt test concurrency, build-engineer), the R4 follow-ups (dependency re-check, service limits), and WO29-R1 (dataset scripts before any fetch). These are carried to Phase 14 unless the human rules otherwise.
