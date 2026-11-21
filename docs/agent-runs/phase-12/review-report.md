# Phase 12 review report: WO 08 (code-reviewer, read-only), round 1

VERDICT: REQUEST_CHANGES. There are 3 majors and 8 minors, all verified except B08-11, which the orchestrator confirmed.

## Correction to the work order premise (verified by the orchestrator)
Plan-01 already contains the WO 06 alarm `neptune_cpu_sustained[0]` (plan-output-01.txt:5279-5307). Its 172 creates include it.
- The last Terraform edit was `modules/observability/main.tf` at 2026-11-20 17:56:04 CST. Plan-01 ran at 17:57:45 CST (23:57:45Z).
- So "plan-02 add=173" in the WO 06 report is wrong. Retuning the existing alarm instead would give 171, not 172.

## The human's items
- **(a) PASS.**
  - `modules/emr/main.tf:87-90` attaches `AmazonEMRServicePolicy_v2`. plan-output-01.txt:3033-3037 shows `arn:aws:iam::aws:policy/service-role/AmazonEMRServicePolicy_v2`.
  - No deprecated `AmazonElasticMapReduce*` policy appears.
  - The managed-policy tag is on the VPC, the app subnets, the EMR security groups, and the RunJobFlow tags.
- **(b) FAIL (B08-1).** The deployment role trusts `arn:aws:iam::653749717498:root` with no condition (identity/main.tf:474-482, plan :3529-3533).
- **(c) Gap (B08-2).**
  - DynamoDB writes, `PutVectors`, and `StartLoaderJob` are granted only to `worker-task`. That role is gated on `worker_queue_name`, which defaults to null, so plan-01 has no worker role (`role_arns.worker_task = null`, plan :6391).
  - The Neptune S3 staging reads use `neptune-bulk-load` (rds.amazonaws.com, GetObject and ListBucket on `graph/*` only). That role is created.
  - Separation holds: query-task has no loader powers, and the deployment role has no data access.
- **(d) PASS.**
  - None of these appear: `secret_string`, `secret_binary`, `aws_secretsmanager_secret_version`, `password`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`, `AKIA`, `ASIA`, `BEGIN PRIVATE`, `sk-ant`, or `sensitive`.
  - The secrets are containers only, and their ARNs are known only after apply.
  - The account ID appears 76 times. It is not secret, but it will be committed with the evidence.

## Gate checklist
Every item passes except the findings below. That covers stateful safeguards (add=172/0/0, cleanup mode visible, persistent protection), `*` exceptions E1 to E4, the ruled runtime writes only, Bedrock off, no public exposure, chained security groups, capacity bounds, alarms at 9 (10 with the worker), the region variable validated to us-east-2, cost arithmetic re-checked, P12-R5 names matching the code and config, Step Functions catches, script safeguards, and constitutional consistency.

Known contract-wording drift (owner storage-engineer):
- `storage-contract.md:217` says `by-target`; the code uses `entity-link-by-target`.
- `storage-contract.md:124` says "project KMS key"; the infra uses AWS-owned keys under P12-R4a.

## Findings
| Id | Sev | Summary | Owner |
|---|---|---|---|
| B08-1 | major | The deployment role trusts the account root, with no condition. No script assumes it, yet iam-review.md:95 says the deploy scripts use it. Fix: a validated `deployment_trusted_role_arns` variable holding the AccountFullAccessRole ARN, refusing `:root` and `*`. Or root plus an `aws:PrincipalArn` condition. Either way, correct the docs, and either wire the role into deploy.sh or state that it is reserved and unused. | infra-engineer |
| B08-2 | major | No role in plan-01 can load DynamoDB or S3 Vectors, or start a Neptune load. The loader role is gated on the queue decision. Fix: decouple it (`enable_loader_role` or a loader runner type), or record a human deviation ruling. | infra-engineer + human |
| B08-3 | major | plan.sh writes untracked evidence into the tree by default. deploy.sh refuses untracked files and requires `image_tag == HEAD`. After committing the evidence, HEAD has changed, so the documented flow cannot deploy. The out-dir default is hardcoded to phase-12. | infra-engineer (build-engineer if `.gitignore` changes) |
| B08-4 | minor | `WriteOnceObjects.put` reads back with GetObject on a 412 (S3Objects.scala:238-251). query-task has PutObject but no GetObject on `reports/*`. | infra-engineer; human confirmation (Q3 named PutObject; P12-R6 allows get on named prefixes) |
| B08-5 | minor | The optional `POST /v1/query` in smoke-test.sh spends LLM and embedding money, but agents may run it and it has no CLAUDECODE gate (rulings-02 item 1). | infra-engineer |
| B08-6 | minor | CheckInput does not validate the step-item shape. A States.Runtime path error is not caught by `States.ALL`, so the cluster stays up until idle termination (at most 900 s). This case is not documented. | infra-engineer |
| B08-7 | minor | The cleanup verify step omits DynamoDB, ECR, the Cloud Map namespace (a billed hosted zone), CloudWatch alarms, dashboards and logs, the HTTP API, and the state machine. The Cloud Map service lacks `force_destroy` in cleanup mode. | infra-engineer |
| B08-8 | minor | README:3-5 says `deploy-engineer` applies Terraform; it is now the human. The WO 06 report's plan counts are wrong. | infra-engineer (README); orchestrator (record) |
| B08-9 | minor | The script-authority table says env-required `no` for package.sh and cleanup.sh, but both scripts require `--env`. | factory-engineer (table) |
| B08-10 | minor | Refusal texts in guard-dangerous.sh (117-118, 854) still say "run by deploy-engineer" and give the cleanup message for every `none` script. | factory-engineer |
| B08-11 | minor | Every script has mode `-rw-r--r--` (orchestrator-confirmed). Direct invocation fails. | infra-engineer (`chmod +x`, but not lib/common.sh) |

## Unverified risks (not findings)
- The Step Functions role may also need `elasticmapreduce:PutAutoTerminationPolicy` and `PutManagedScalingPolicy`.
- Metric-math alarms may be billed per metric (about 15 metrics against the 10 free), which would cost a few cents.
- Every CLI call is untested live.

---

# Round 2: WO 13 (code-reviewer, fresh context) against plan-02

VERDICT: REQUEST_CHANGES. 1 major, 3 minors. The Terraform, the IAM, and plan-02 all pass.

## B08 status
- Fixed: B08-1, B08-2, B08-4, B08-5, B08-6, B08-7, B08-8, B08-9, B08-10.
- B08-3: fixed in the scripts (common.sh:395-443, worktree build). Not fixed in the control-plane text; that is B13-1.
- B08-11: fixed per the agent and the orchestrator. The reviewer cannot read file modes, so it is unverified by the reviewer.

## Human items against plan-02
- (a) PASS: `AmazonEMRServicePolicy_v2` (plan-02:3035-3039).
- (b) PASS: the trust names exactly `arn:aws:iam::653749717498:role/managed/AccountFullAccessRole` (:3542), with no root and no `*`.
- (c) PASS: the loader powers are only on loader-task (:3247-3384); the Neptune S3 reads use neptune-bulk-load; query-task and the deployment role have no loader powers.
- (d) PASS: no secret patterns; the secrets are containers only.

## New changes
- WO 11 `SetAutoTerminationPolicy`: correct.
- WO 12 table rows, settings denies (a strict superset of the removed ask entries), and the narrowed wording: correct.
- Neptune alarm retune: correct. 8 alarms in dev, 10 with the worker.

## Gate
- Plan-02: add=173 = 172 + 2 − 1, change=0, destroy=0, 0 stateful deletes.
- IAM is scoped; nothing is public; capacity is bounded; there are no secrets.
- The only drift is the two known storage-contract carry-forwards.

## Findings
| Id | Sev | Summary | Owner |
|---|---|---|---|
| B13-1 | major | `deploy-engineer.md:24,35` and `commands/deploy.md:23,30` still require a fully clean tree and HEAD equal to the approved SHA. The B08-3 runbook (commit the evidence, then an untracked phase-14 work order) breaks both, so the constitutional deploy and rollback preparation path is blocked. Fix: align the text with the B08-3 rule (descendant commits and dirty files only under `docs/agent-runs/`), and check `docs/agents.md` and `run-pipeline.md:19`. | factory-engineer |
| B13-2 | minor | A wrapper plus `env -u CLAUDECODE` defeats the settings deny, the guard's script-authority check (limitation 17), and the scripts' CLAUDECODE check. Defense in depth only. Fix: guard rule and probes, or accept as a limitation. | factory-engineer |
| B13-3 | minor | `deploy.sh:45-47` and `scripts/README.md:91-97` claim the bootstrap image is reused, but the evidence commit changes the SHA, so the image is rebuilt. Harmless, but the text is wrong. | infra-engineer |
| B13-4 | minor | `commands/rollback.md` does not gate on the human-run rollback plan and its approved checksum, which `rollback.sh` requires. | factory-engineer |

---

# Round 3: WO 16 (code-reviewer, fresh context)

VERDICT: **APPROVE**. No critical or major finding remains. B13-1 to B13-4 are FIXED. There are 4 minors, all verified. None is blocking, because in each case the scripts or the guard still refuse the unsafe outcome.

| Id | Sev | Summary | Owner |
|---|---|---|---|
| B16-1 | minor | The agent-side release-tree check is weaker than `sc_require_plan_commit`. `git log --name-only` and `git diff --name-only` use rename detection, while the script uses `--no-renames`. `git log` shows no paths for merges, while the script uses `diff-tree -m`. The text does not mention the 200-commit cap or the requirement for a full 40-hex SHA that exists as a commit. It fails safe, because the script is authoritative. Fix: add `--no-renames -m`, `git cat-file -t`, an exit-0 requirement, and the cap. | factory-engineer |
| B16-2 | minor | The CLAUDECODE rule misses the ANSI-C and locale quoted forms (`unset $'CLAUDECODE'`), tcsh `unsetenv`, and fish `set -e`. They are not documented in limitation 18. This is defense in depth only; executor `none` remains the primary control. Fix: extend the rule and probes, or document the gaps. | factory-engineer |
| B16-3 | minor | `/deploy` has no bootstrap variant (`plan.sh --target ecr-bootstrap`, then `deploy.sh --bootstrap-ecr`). A first-deploy command prepared from the template fails closed. | factory-engineer |
| B16-4 | minor | `infra-engineer.md:24` law 6 still says "refuse dirty trees before deployment". Wording only (WO 14 open decision 3). | factory-engineer |

The reviewer found no privilege widening. `git merge-base` stays refused.
