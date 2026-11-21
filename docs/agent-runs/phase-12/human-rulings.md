# Phase 12 human rulings and decisions (consolidated record)

Recorded by the orchestrator. This file records every human decision made in Phase 12, in order. For decisions taken through question dialogs, it gives the question as asked, every option offered, and the human's answer, all verbatim. Pasted rulings and messages are reproduced verbatim. The original Phase 12 rulings P12-R1 to P12-R10 are in `prompt.md` (verbatim) and `standing-instructions.md`. `human-rulings-02.md`, `-03.md` and `-04.md` are earlier partial records of the same decisions; this file is the complete record.

---

## 1. Dialog 1, after the WO 01 escalation (2026-11-20)

### 1.1 Worker queue
**Question asked:** "Worker service: no contract or config defines an SQS queue/DLQ name, and services has no worker role (roles are query|jobs|evidence|graph|explain|all; EmbeddingWork says 'no SQS'). Terraform currently gates the whole worker (queue, DLQ, task, service, alarm) off by default. How should Phase 12 handle it?"

**Options offered:**
- "Gate off, Phase 14 (Recommended)": "Keep worker gated off (no names invented). Carry forward: storage/service define queue names and a worker entry point in Phase 14; infra then sets worker_queue_name. Satisfies P12-R5 exactness."
- "Define names now": "Route storage-engineer + service-engineer now to add queue/DLQ config keys and a worker role/entry point (application change, sbt check, review), then infra enables the worker before the plan."

**Human's answer (verbatim):** "Option 1, with additions. Keep the worker gated off; invent no names. Also:(a) Record in infra-design.md and carry-forward.md: the application has no SQS consumer. Async jobs run in the query service's "jobs" role, and pipeline loaders run as Step Functions-launched ECS tasks (if that is how the design works; state it accurately). In Phase 14, storage and service decide whether a queue is actually needed. If it is, they define the queue/DLQ config keys and a worker entry point, and infra sets worker_queue_name. If not, the work order's SQS/DLQ item is documented as a justified deviation ("not used by the implemented architecture"). Do not build an unused queue.(b) If the Step Functions pipeline has failure paths, make sure they are handled inside the state machine (Catch/Retry plus failure notification or logging). A DLQ is not required for that.(c) List this in phase-close-report.md under required human actions and decisions."

### 1.2 Cost bound (Neptune price; stop-when-idle)
**Question asked:** "72-hour cost: agent estimate $11.53, high case $12.51 vs the $12 bound; the swing is the unverified us-east-2 Neptune db.t4g.medium price (web search found no official Ohio figure; a 750-hour Neptune free trial for new accounts and T-class CPU-credit charges of $0.15/vCPU-h also apply). How to proceed?"

**Options offered:**
- "I verify the price (Recommended)": "Proceed to plan; you check the Neptune and NAT prices on the AWS pricing page/console before sign-off. Infra adds a documented Neptune stop-when-idle step and pins CPU credits to standard where supported."
- "Cap the window at 66 h": "Make the deployed window 66 hours (keeps the high case under $12) and document it in the runbook."
- "Query service at 0 when idle": "Default the query service desired count to 0 outside demo windows; small saving (~$0.28/day)."

**Human's answer (verbatim):** "I verify the price (Recommended)"

### 1.3 Runtime writes
**Question asked:** "P12-R6 grants runtime conditional writes only on jobs/idempotency/query-record tables, but the code (RuntimeTables.scala, storage-contract.md:134-136) also writes QuerySessions and EvidenceBundles items and PutObject for oversized items to the reports bucket. What should the runtime role get?"

**Options offered:**
- "Grant those writes (Recommended)": "Add conditional PutItem/UpdateItem on QuerySessions and EvidenceBundles tables and PutObject on one named reports prefix only. No deletes, no other tables."
- "Keep R6 strict": "Do not grant; the runtime will fail those writes until a later ruling. Recorded as a known gap for Phase 14."

**Human's answer (verbatim):** "Grant those writes (Recommended)"

### 1.4 Environment name
**Question asked:** "The approved-environment list in docs/agents.md contains only 'dev', but P12-R3 names the environment 'course'. Scripts with env-required must be invoked with an approved --env. How to reconcile?"

**Options offered:**
- "Add 'course' to list (Recommended)": "factory-engineer adds 'course' to the approved-environment block (constitutional; you ratify at the gate with the P12-R9 diff). Scripts accept --env course."
- "Use 'dev' as the name": "Rename the Terraform environment to dev (dev.tfvars) and keep the constitution unchanged; course cleanup-mode semantics stay the same."

**Human's answer (verbatim):** "Use 'dev' as the name"

---

## 2. Pasted rulings on the open decisions (rulings-02, 2026-11-20, verbatim)

Rulings on the open Phase 12 decisions:

1. P12-R7 clarified: the CLAUDECODE refusal applies ONLY to scripts that change AWS state or spend money: deploy.sh, rollback.sh, run-bounded-pipeline.sh, cleanup.sh, and package.sh only if it pushes to ECR. Local build and test scripts (check.sh, and package.sh if it only builds locally) must run under agents. Remove the refusal from them, and confirm the sbt full-check path still works for agents. In the script-authority table, the executor of AWS-mutating scripts is the human. Agents prepare the commands, read the outputs, and verify. Update docs/agents.md and the table accordingly (constitutional; I ratify at the gate).

2. EMR service-linked role: do NOT grant iam:CreateServiceLinkedRole to the Step Functions role. Instead, deploy.sh (human-run) or the Phase 14 runbook creates it once, idempotently: aws iam create-service-linked-role --aws-service-name elasticmapreduce.amazonaws.com, treating "already exists" as success. Document it in infra-design.md.

3. infra-engineer AWS access: keep the role file's narrower read-only setting. Narrower wins; CLAUDE.md's "may, when a work order authorizes" wording is consistent with it. No change.

4. Neptune unlimited CPU credits: accept. Add one CloudWatch alarm on Neptune CPUUtilization above 80% for 30 minutes (within the 10-alarm budget), and state the risk in cost-estimate.md. I am verifying the Neptune and NAT prices and the free-trial eligibility myself before sign-off.

5. EMR-created VPC endpoint: yes. The reviewer verifies that cleanup.sh finds and removes EMR-created VPC endpoints (and any EMR-managed security groups) before the network teardown, and that smoke-test.sh reports any left after a cluster terminates.

Script-only changes do not alter the plan. I am running plan-01 now. If any Terraform file changes because of these rulings, I will run plan-02 before the gate.

---

## 3. Pasted message with plan-01 and the review instructions (2026-11-20, verbatim)

plan-01 done: docs/agent-runs/phase-12/plan-output-01.txt and plan-summary-01.txt (add=172 change=0 destroy=0, 0 stateful deletes, plan sha256 d943bef4...). Send the full diff and plan-01 to the code-reviewer. Ask it to verify specifically:
(a) module.emr service_managed is AmazonEMRServicePolicy_v2, not a deprecated broad EMR policy;
(b) the deployment role's trust policy names a specific principal, not the account root or *;
(c) which role performs the DynamoDB, S3 Vectors and Neptune loads, and that it is scoped to named resources without runtime or deployment powers;
(d) no secret values appear in plan-output-01.txt.
Note: ruling 4 adds a CloudWatch alarm, so the Terraform changes. When the repairs are done, give me the plan-02 command. The gate uses the final plan.

---

## 4. Dialog 2, after the WO 08 review (2026-11-20)

### 4.1 B08-2, loader role
**Question asked:** "B08-2 (major): DynamoDB, S3 Vectors and Neptune StartLoaderJob permissions exist only on the worker-task role, which is gated on worker_queue_name (null), so no role in plan-01 can perform those loads (loaders have no runner yet). How should Phase 12 resolve it?"

**Options offered:**
- "Decouple, gated off (Recommended)": "Add enable_loader_role (default false) independent of the queue, with the loader policy unchanged and a trust principal chosen by a variable (ECS task or EMR instance). Phase 14 turns it on when the loader runner is chosen. No new resources in plan-02; separation stays provable in code."
- "Decouple, created now": "Create the loader role now (ECS-task trust), not attached to any service. Adds ~2 resources to the plan; the loader identity exists for review."
- "Deviation ruling": "Leave as is; record 'loader principal deferred to Phase 14' as a justified deviation in phase-close-report.md."

**Human's answer (verbatim):** "Decouple, created now"

### 4.2 B08-1, deployment trust
**Question asked:** "B08-1 (major): the deployment role trusts the account root and no script assumes it. Which fix?"

**Options offered:**
- "Named role ARN variable (Recommended)": "deployment_trusted_role_arns variable validated as arn:aws:iam::<12>:role/... (refuses :root and *); plan.sh passes your AccountFullAccessRole ARN on the command line. Docs say the role is reserved for Phase 14 automation and currently unused."
- "Remove the role": "Delete the unused deployment role; you deploy as AccountFullAccessRole. Re-add in a later phase if automation needs it."
- "Root + PrincipalArn": "Keep root principal plus an aws:PrincipalArn condition on the AccountFullAccessRole ARN (survives role recreation, but not literally 'a specific principal')."

**Human's answer (verbatim):** "Named role ARN variable (Recommended)"

### 4.3 B08-4, GetObject on reports
**Question asked:** "B08-4 (minor): the runtime's write-once S3 put reads the object back on a 412 conflict, but query-task has PutObject without GetObject on reports/*. Grant GetObject there?"

**Options offered:**
- "Grant GetObject (Recommended)": "Add s3:GetObject on the same <b>-reports/reports/* resource only (within P12-R6 'get on named prefixes')."
- "No grant": "Keep PutObject only; replayed oversized writes will get AccessDenied until a later ruling."

**Human's answer (verbatim):** "Grant GetObject (Recommended)"

### 4.4 Neptune alarm form
**Question asked:** "Neptune CPU alarm form (plan-01 already contains the extra 30-min alarm; 172 includes it):"

**Options offered:**
- "Retune existing to 30 min (Recommended)": "One always-present Neptune CPU alarm >80% for 30 min (6x300 s); remove the count-gated second alarm. Plan-02: one fewer create."
- "Keep both": "Keep the 15-min alarm plus the count-gated 30-min alarm as in plan-01."

**Human's answer (verbatim):** "Retune existing to 30 min (Recommended)"

### 4.5 Orchestrator defaults for the remaining review minors (not human decisions)
These defaults followed the reviewer's suggested fixes. They are recorded in `human-rulings-03.md`.
- **B08-3:** the plan records its source SHA, and deploy accepts only `docs/agent-runs/**` differences from it.
- **B08-5:** the paid smoke query is refused under CLAUDECODE. The human later confirmed this (section 5, item 2).
- **B08-6, B08-7, B08-11:** as the reviewer suggested.
- **B08-9:** env-required set to `yes`.
- **B08-10:** text-only change to the refusal messages.

---

## 5. Pasted rulings on the WO 09 and WO 10 open items (rulings-04, 2026-11-20, verbatim)

Rulings:

1. Add elasticmapreduce:PutAutoTerminationPolicy to the Step Functions role now, scoped as tightly as EMR supports: this account and region's clusters, with the project tag condition if EMR honours it on that action; document which condition applies. Then re-run fmt/validate and the checks, and give me the plan-02 command. I am holding plan-02 until then.

2. B08-5: confirmed. A paid smoke query invoked by an agent must FAIL loudly, not skip.

3. run-experiment.sh and archive-evidence.sh follow the clarified R7 principle: human-only (CLAUDECODE refusal) if the script calls a paid API or writes to or changes AWS; agent-runnable if it only reads and writes local files. State which applies to each, with the reason.

4. Yes, add settings.json deny entries for deploy.sh, rollback.sh, run-bounded-pipeline.sh and cleanup.sh as a second safeguard, with hook tests updated to prove they are blocked. Constitutional; I ratify at the gate.

5. Yes, narrow the deploy-engineer AWS wording in docs/agents.md and CLAUDE.md to read-only (describe/list/get/logs, when a work order authorizes it). AWS-mutating scripts are executed by the human. Constitutional; I ratify at the gate.

6. storage-contract.md wording mismatches (by-target, "project KMS key"): carry forward to Phase 14, owner storage. Note that "project KMS key" contradicts P12-R4a (no customer-managed keys) and must be corrected to the AWS-managed encryption actually used.

---

## 6. Message with plan-02 and the archive-evidence ruling (2026-11-20, verbatim)

plan-02 done: docs/agent-runs/phase-12/plan-output-02.txt and plan-summary-02.txt. Proceed with WO 13. Ruling on archive-evidence.sh: split approved. A local-only collector (agent-runnable) plus a human-only upload script (CLAUDECODE refusal, settings deny). Carry forward to the phase that implements it.

---

## 7. Instruction on this record (2026-11-20, verbatim)

Make sure every decision I made in this phase, including the ones answered through question dialogs (worker gating, dev environment name, the Neptune price/stop-when-idle option, the QuerySessions/EvidenceBundles/reports-prefix writes, the B08-2 loader role, the B08-1 trust ARN, GetObject on reports, the Neptune alarm form, and the rulings I pasted), is recorded verbatim, with what was asked and what I chose, in docs/agent-runs/phase-12/human-rulings.md. Don't interrupt WO 13 to do it; do it alongside.
