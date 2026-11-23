# Incident 2026-11-23: query service crash loop (deploy-03 to deploy-08)

- **Incident ID:** 2026-11-23-deploy-07-query-crash-loop
- **Environment:** dev (account 653749717498, us-east-2)
- **Service:** ECS service `scholarchain-dev-query`, cluster `scholarchain-dev`
- **Severity:** dev-only outage of the query service; no data-integrity impact
- **Status:** resolved by fix-forward (deploy-08)
- **Author:** incident-responder (work order 55), from the recorded sources only. No AWS command, script, state file, or plan file was read or run to write this report.

Convention: text in quotation marks or code blocks is quoted from the source named next to it. "Not recorded" means that no source in the evidence index holds the value.

## 1. Summary

From deploy-03 until deploy-08 the dev query service never had a running task. Every task exited with code 1 about 3 s after start because the required setting `models.embedding-model-version` reached the container as `CHANGE_ME`. The Terraform variable `embedding_model_version` defaulted to `CHANGE_ME` and `dev.tfvars` did not set it. The cause came to light when deploy-07's verify step failed. Diagnosis also found a latent second fault: the `/tmp` audit root was not writable on Fargate. Both were fixed forward in one reviewed commit (`633efd9d4b1ebd0bec7223a785a6082e40d07392`) and an approved plan (plan 08). Deploy-08 then ran one healthy task on task definition `:3`, and a new offline gate (`query-task-env`) now blocks the same configuration gap.

## 2. Impact

- **Service availability.** The query service had 0 running tasks from deploy-03 until deploy-08. The human's finding (`docs/agent-runs/phase-14/human-rulings.md`, Ruling F3): "running 0. So the service has never started since deploy-03."
- **User traffic.** No user traffic was served by the query service in the window. This is a dev environment. A count of failed client requests in the window is not recorded.
- **Time window (UTC, 2026-11-23):**
  - Start: the deploy-03 apply, which created the ECS service. The cost ledger dates the deploy-03 apply to "02:51" (state backup timestamp, `docs/agent-runs/phase-14/cost-ledger.md`). The exact time the ECS service was created and its first task exited is not recorded; the deploy-03 log has no per-line timestamps.
  - End: deploy-08 completed at `"end_utc": "2026-11-23T05:13:41Z"` with `"running_count": 1` (`releases/deployments/dev-20261123T051341Z-633efd9d4b1e.json`). Readiness (`readyz=200`) was first recorded by the human-run Stage D smoke 1, which the cost ledger dates "about 05:30"; its exact time is not recorded.
  - Duration: about 2 h 23 min from 02:51 to 05:13:41, based on these two records (an upper bound, since the ECS service creation time inside deploy-03 is not recorded).
- **Data impact:** none. No data was written, deleted, or rewritten by the failing tasks (section 4 of the timeline and the data-integrity assessment below).
- **Cost impact:** none beyond the hourly burn of the running environment. The cost ledger's projection is "about $0.175/hour always-on". A cost figure for this incident's window alone is not recorded. No extra resource was created and no rollback was run.

## 3. Detection

The incident surfaced when the human-run deploy-07 failed its verify step (`docs/agent-runs/phase-14/deploy-07.txt`). The apply itself succeeded:

```
Apply complete! Resources: 2 added, 1 changed, 1 destroyed.
```

The verify step then found the service back on the old task definition with no running task:

```
[deploy] service scholarchain-dev-query taskDefinition=arn:aws:ecs:us-east-2:653749717498:task-definition/scholarchain-dev-query:1 runningCount=0 deployments=1
STEP verify FAIL task definition arn:aws:ecs:us-east-2:653749717498:task-definition/scholarchain-dev-query:1 runs image 653749717498.dkr.ecr.us-east-2.amazonaws.com/scholarchain-dev-services:0aef78df98a47db4023bcf6f85a7f19ab6f19e4b, expected tag d2018e63ecc6dcbfd64734ec2e8ea3ecb6de832f
exit=1
```

The human then read CloudWatch and ECS and reported (`human-rulings.md`, Ruling F3, verbatim):

> Root cause from CloudWatch /scholarchain/dev/ecs/query: every task (task definitions :1 and :2) exits 1 about 3 s after start with
>   "services refused to start: models.embedding-model-version: Missing required configuration 'models.embedding-model-version' (blank or CHANGE_ME): set environment variable SCHOLARCHAIN_EMBEDDING_MODEL_VERSION ..."
> ECS rolled back to :1, which crash-loops too (stopCode EssentialContainerExited, exit 1); running 0. So the service has never started since deploy-03.

No alarm fired for the crash loop before deploy-07; an alarm state history for the window is not recorded. The detection source was the deploy script's verify step, followed by human log inspection.

## 4. Timeline (UTC, 2026-11-23)

| Time | Event | Source |
|---|---|---|
| 02:25:56Z | Plan 03 approved (`approved_utc=2026-11-23T02:25:56Z`) | `deploy-03.txt` line 53 |
| 02:51 | Deploy-03 apply starts (state backup timestamp); the ECS service `scholarchain-dev-query` is created on task definition `:1` (image tag `0aef78df...`); the dashboard fails (Ruling F1) | `cost-ledger.md`; `deploy-03.txt` lines 534-538; `human-rulings.md` Ruling F1 |
| not recorded | First query task exits 1 (start of the crash loop) | not recorded |
| 03:35:11Z | Plan 07 approved | `deploy-07.txt` line 55 |
| 03:47:43Z | Deploy-07 state backup (`dev-20261123T034743Z-d2018e63ecc6-deploy.tfstate`); apply replaces the task definition (`:2`) and modifies the service | `deploy-07.txt` lines 135-144, 267 |
| not recorded (after 03:47:43Z) | Deploy-07 verify FAIL: service on `:1`, `runningCount=0`; `exit=1` | `deploy-07.txt` lines 276-279 |
| not recorded | Human reads CloudWatch and ECS; Ruling F3 issued (fix forward; no rollback, no manual change) | `human-rulings.md` Ruling F3 |
| not recorded | Work order 31 (service-engineer, read-only diagnosis): required-key list and root cause | `work-order-31-report.md` |
| not recorded | Work orders 32 and 33: dev.tfvars fix and `query-task-env` gate; review APPROVE | `work-order-32-report.md` |
| not recorded | Ruling F4: the `/tmp` fix goes into the Dockerfile | `human-rulings.md` Ruling F4 |
| not recorded | Work orders 34 and 35: Dockerfile `VOLUME ["/tmp"]` fix; review APPROVE | `work-order-34-report.md` |
| not recorded | Human commits `633efd9d4b1ebd0bec7223a785a6082e40d07392` | `phase-14-status.md` line 18 |
| 04:56:35Z | Human-run F4 local container check passes (`readyz 200`, `startupMs=200615`) | `human-local-container-check-f4.txt` line 1 |
| 04:57:37Z | Plan 08 approved (`approved_utc=2026-11-23T04:57:37Z`) | `deploy-08.txt` line 55; deployment record |
| 05:11:26Z | Deploy-08 starts (`start_utc`) | `releases/deployments/dev-20261123T051341Z-633efd9d4b1e.json` |
| 05:11:47Z | Deploy-08 state backup (`dev-20261123T051147Z-633efd9d4b1e-deploy.tfstate`) | `deploy-08.txt` line 272 |
| 05:13:41Z | Deploy-08 ends: task definition `:3`, `runningCount=1`, `/healthz` 200, `exit=0` | `deploy-08.txt` lines 281-296; deployment record |
| about 05:30 | Stage D smoke 1: `RESULT readyz=200`, `RESULT alarms=PASS` (the query step itself abstained for an unrelated reason, Ruling F5) | `stage-d-smoke-1.txt` lines 27, 103; `cost-ledger.md` |

## 5. Diagnosis

### 5.1 ECS stopped reason and CloudWatch line (observed)

- ECS: "stopCode EssentialContainerExited, exit 1"; "running 0"; ECS "rolled back to :1" (human, Ruling F3).
- CloudWatch `/scholarchain/dev/ecs/query`: "services refused to start: models.embedding-model-version: Missing required configuration 'models.embedding-model-version' (blank or CHANGE_ME): set environment variable SCHOLARCHAIN_EMBEDDING_MODEL_VERSION ..." (human, Ruling F3).
- Deploy-07 verify: `taskDefinition=...scholarchain-dev-query:1 runningCount=0` (`deploy-07.txt` line 276). The task definition `:1` image is the deploy-03 tag `0aef78df98a47db4023bcf6f85a7f19ab6f19e4b`, which is consistent with the rollback the human reported.

### 5.2 Code trace (from work order 31, service-engineer, read-only)

As recorded in `docs/agent-runs/phase-14/work-order-31-report.md` (line numbers are those recorded at the time of work order 31):

- Root cause location: "infra/terraform/variables.tf:543-546. `embedding_model_version` defaults to CHANGE_ME, and dev.tfvars does not override it. Terraform main.tf:211-248 already sets every other required key."
- Refusal point: "17 keys exit 1 when missing, blank or CHANGE_ME, before the listener binds (ConfigLoader RequiredKeys 257-271, RuntimeRequiredKeys 157-162)". The file is `modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala`.
- The 17 keys: environment, region, account ID; the raw, curated, graph and rag buckets; the Neptune endpoint; the DynamoDB table prefix; the vector bucket; the embedding model ID; the synthesis and verification model IDs; the reports and logs buckets; the embedding provider and the embedding model version.
- "The format rules run only once every key is present, so the runtime format rules have never run in Fargate."
- Other startup checks found in the same trace: exit 1 on the Secrets Manager read of `api_auth_token`, the wire-logging guard, and the HTTP bind on 8080; readyz 503 on the data index check, prompts, the run snapshot, `ANTHROPIC_API_KEY`, and "the local runtime open, including the writable audit root /tmp/scholarchain/audit".

### 5.3 Second, latent issue found during diagnosis: /tmp ownership on Fargate (F4)

- Work order 31, risk 2: "/tmp writability for UID 10001 under readonlyRootFilesystem with a bind volume. The local check used a 1777 tmpfs, so it never tested this."
- Work order 32: "The task has readonlyRootFilesystem = true and an empty task volume at /tmp, and runs as UID 10001." The likely effect: "the runtime most likely cannot create /tmp/scholarchain/audit, and the task would be healthz 200 but readyz 503."
- AWS documentation, quoted by the orchestrator in `work-order-34-report.md` (https://docs.aws.amazon.com/AmazonECS/latest/developerguide/bind-mounts.html, "Considerations when using bind mounts", read on 2026-11-23):
  - "If the absolute path that's specified in the VOLUME directive is the same as the containerPath that's specified in the task definition, the data in the VOLUME directive path is copied to the data volume."
  - "By default, the volume permissions are set to 0755 and the owner as root. You can customize these permissions in the Dockerfile."
- This fault never surfaced in Fargate, because F3 stopped every task first. It is a hypothesis supported by the documentation and closed by the F4 fix; no Fargate log of a readyz 503 from it is recorded.

## 6. Root cause

- **Root cause.** `var.embedding_model_version` defaulted to `CHANGE_ME`, and `dev.tfvars` did not set it (work orders 31 and 32). The rendered query task definition therefore passed `SCHOLARCHAIN_EMBEDDING_MODEL_VERSION=CHANGE_ME`, and the configuration loader refused to start. The plan 08 diff confirms it: `SCHOLARCHAIN_EMBEDDING_MODEL_VERSION: "CHANGE_ME" -> "ems1-8904872500bf63ee"` (`work-order-36-report.md`).
- **Contributing cause.** The pre-deploy local container check supplied the variables by hand, so it could not catch a task-definition gap. Ruling F3: "Our local container check passed only because docker run supplied these by hand". Work order 32: "The local container check passed only because it supplied dummy values (`example-embedding-v1`)." No offline check compared the rendered task-definition environment with the code's required keys.
- **Latent.** The Fargate `/tmp` task volume is root-owned 0755 by default, and the Dockerfile had "no VOLUME and creates nothing under /tmp" (work order 32), so UID 10001 could most likely not create the audit root.

## 7. Fix

Both fixes went forward through reviewed commits and an approved plan (plan 08). No rollback and no manual change was made, per P14-R8 ("propose either rollback.sh ... or a fix-forward that needs a new reviewed commit plus plan. Never improvise resources.") and Ruling F3 ("fix-forward; no rollback, no manual change").

- **F3, configuration (work orders 31-33).** `dev.tfvars` sets `embedding_model_version = "ems1-8904872500bf63ee"`. Source of the value (work order 32): "All 6039/6039 baked vectors and the rebuild logs carry that version, with provider voyage and model voyage-4-lite." Work order 31 agrees: "provider voyage, model voyage-4-lite, version ems1-8904872500bf63ee, dimension 1024." The human's ruling named the same value from the rebuild report. The 17 required keys were cross-checked; "All the others were already wired from Terraform resources and variables. Secrets stay as ARNs." Review (work order 33): APPROVE.
- **F4, Dockerfile (work orders 34-35).** `docker/services/Dockerfile:57-60`, before `USER 10001:10001`:

  ```
  RUN mkdir -p /tmp/scholarchain/audit && chmod 1777 /tmp && chown -R 10001:10001 /tmp/scholarchain
  VOLUME ["/tmp"]
  ```

  Review (work order 35): APPROVE; "containerPath is exactly "/tmp" in both task definitions (main.tf:188, 208)"; "readonlyRootFilesystem stays true, and 1777 is the standard /tmp mode."
- **Release.** Both fixes were committed together as `633efd9d4b1ebd0bec7223a785a6082e40d07392`. Plan 08: plan sha256 `cdf8704e5615fc60a0322df790904ffa451408531fe7ec2a3cb4c00591e12988`, `add=1 change=1 destroy=1`, stateful 0, only `aws_ecs_task_definition.query` (delete,create) and `aws_ecs_service.query` (update) (`work-order-36-report.md`; `deploy-08.txt` line 45). Approval record `releases/approvals/dev-cdf8704e5615.md`, approved `2026-11-23T04:57:37Z`.

## 8. Verification

- **F4 local check under Fargate /tmp semantics** (`docs/agent-runs/phase-14/human-local-container-check-f4.txt`, human-run 2026-11-23T04:56:35Z, image `scholarchain-dev-services:633efd9d...` arm64, `--read-only --user 10001:10001 --mount type=volume,dst=/tmp`, 0.5 vCPU / 3 GiB):
  - "mounts: volume /tmp true (no tmpfs)"
  - "/tmp drwxrwxrwt root root; /tmp/scholarchain and /tmp/scholarchain/audit owned by scholarchain (10001)"
  - "touch /opt/x: Read-only file system rc=1"
  - "services.started ready=true startupMs=200615"
  - "readyz 200 all four checks ok; memory.peak 2359660544 bytes (limit 3221225472)"
- **Deploy-08** (`docs/agent-runs/phase-14/deploy-08.txt`; `releases/deployments/dev-20261123T051341Z-633efd9d4b1e.json`; `work-order-38-report.md`):
  - `exit=0`; "Apply complete! Resources: 1 added, 1 changed, 1 destroyed."
  - `taskDefinition=arn:aws:ecs:us-east-2:653749717498:task-definition/scholarchain-dev-query:3 runningCount=1`
  - running digest equals pushed and packaged digest `sha256:99ea83569dfc15ffcbf3cfbd72043e300f1260cc585bd9fc032196a8692b5bc2` (match rule a)
  - `/healthz` status 200, `{"status":"ok"}`
  - Human record "D08 verified (task definition :3, startup 118493 ms on Fargate, keySource secrets-manager, ready=true, /tmp fix proven)" (`human-rulings.md`, Ruling F5 section). The underlying `services.started` log line is not recorded in the repository.
  - `RESULT readyz=200 after 1 attempt(s)` with `{"status":"ready","checks":{"auth":"ok","runtime":"ok","run":"ok","circuits":"ok"}}` and `RESULT alarms=PASS no critical alarm active (6 alarms; 0 INSUFFICIENT_DATA; target-tracking alarms excluded)` (`stage-d-smoke-1.txt` lines 26-27 and 103, human-run against the deploy-08 revision, task definition `:3`).
- **Agent smoke test: not run.** The agent's `scripts/smoke-test.sh` run was refused (work order 38, refusal row 47), and the script needs AWS credentials that agents do not have. This report did not run it either (work order 55 forbids it).

## 9. Prevention

- **New gate `query-task-env`** (`infra/terraform/tests/query-task-env.tftest.hcl`, `scripts/check.sh` step 10c; work order 32). It plans the runtime module against a mock provider with `environments/dev.tfvars`, extracts `RequiredKeys`, `RuntimeRequiredKeys` and `EnvBindings` from `ConfigLoader.scala` at check time, and asserts that every key is present in the rendered query container environment with no blank or `CHANGE_ME` value, with the runtime format rules applied using the patterns read from the code.
  - Before the fix: work order 32 reports "It failed before the fix, only on SCHOLARCHAIN_EMBEDDING_MODEL_VERSION", and "the negative mutation fails". The raw output of that failing run is not recorded in the repository; this is the infra-engineer's reported result.
  - Now: the orchestrator's `check.sh --skip-sbt` showed `query-task-env` ("Success! 1 passed, 0 failed.") (work order 32), and the later full checks record it passing, for example `check-06-output.txt` lines 1431-1452: `run "query_container_has_every_required_startup_key"... pass`, "Success! 1 passed, 0 failed.", `STEP query-task-env OK`.
- **F4 local check procedure** (`docs/agent-runs/phase-14/local-container-check-f4.md`): `--read-only --user 10001:10001 --mount type=volume,dst=/tmp`, with real embedding values and no tmpfs, run after the package and before the plan (work order 34). Review note: it is a faithful proxy "provided it uses a fresh anonymous volume" (work order 35).
- **Remaining gaps:**
  - P14-G-1 (work order 33, carried to Phase 15, infra-engineer): "the `Vector\(([^)]*)\)` capture stops at a `)` inside a list, for example a comment. Keys after it would be dropped without notice."
  - P14-G-2 (same): "only string literals are extracted, so a required key written as a constant reference would be missed. Pin the expected count against a core test."
  - The agent smoke test cannot run without credentials: "agents have no AWS credentials, and profile mode is refused under CLAUDECODE. So an agent run exits 4 before /healthz or /readyz." Phase 15 item: "an agent-runnable HTTP-only smoke mode" (work order 38).
  - Observation (not a recorded finding): no alarm detected the 0-running-task state between deploy-03 and deploy-07; the six alarms named in the outputs do not include a running-task-count alarm. Whether one should be added is an `infra-engineer` decision.

## 10. Lessons (demo narrative)

1. A local container check that injects configuration by hand tests the image, not the deployment. The gap was between Terraform's rendered environment and the code's required keys, and only a check that reads both can close it.
2. A gate that derives its list from the code (rather than a hand-copied list) keeps working when the code adds a key; its known weak points (P14-G-1, P14-G-2) are tracked.
3. Fail-fast configuration worked as designed: the service refused to start with a precise message naming the key and the environment variable, which made the diagnosis a single log line.
4. Reading the platform documentation during diagnosis found a second fault (Fargate `/tmp` ownership) before it could cause a second failed deploy.
5. The fix went forward through the normal path (reviewed commit, approved plan, human-run deploy) with no rollback and no console change, and the deploy script's own verify step was what detected the outage.

## Data-integrity assessment

- No data store was written by the failing tasks: they exited 1 "before the listener binds" (work order 31), so no request was accepted.
- The baked data identity is unchanged across the incident: `run_id=run-038f46c4fec96549c8eff2ff2e90d2d7`, `data_index_sha256=6af8c59dcb2e0537f9724b2093d01fe0fc166a8e23c91b3bfdb80e30196bcec0` in both deploy-07 and deploy-08 (`deploy-07.txt` line 66, `deploy-08.txt` line 66), and the F4 local check reports the same `dataIndexSha256`.
- Plans 07 and 08 changed no stateful resource ("stateful 0", `phase-14-status.md`; plan counts in `deploy-07.txt` line 45 and `deploy-08.txt` line 45).
- Assessment: no data-integrity impact. No escalation for data, security, or destructive action is needed.

## Evidence index

- `docs/agent-runs/phase-14/human-rulings.md` (Rulings F1, F3, F4, F5 "D08 verified")
- `docs/agent-runs/phase-14/deploy-03.txt`
- `docs/agent-runs/phase-14/deploy-07.txt`
- `docs/agent-runs/phase-14/deploy-08.txt`
- `docs/agent-runs/phase-14/work-order-31-report.md`
- `docs/agent-runs/phase-14/work-order-32-report.md`
- `docs/agent-runs/phase-14/work-order-34-report.md`
- `docs/agent-runs/phase-14/work-order-36-report.md`
- `docs/agent-runs/phase-14/work-order-38-report.md`
- `docs/agent-runs/phase-14/human-local-container-check-f4.txt`
- `docs/agent-runs/phase-14/local-container-check-f4.md`
- `docs/agent-runs/phase-14/stage-d-smoke-1.txt`
- `docs/agent-runs/phase-14/check-06-output.txt`
- `docs/agent-runs/phase-14/cost-ledger.md`
- `docs/agent-runs/phase-14/phase-14-status.md`
- `docs/agent-runs/phase-14/prompt.md` (P14-R8)
- `releases/deployments/dev-20261123T051341Z-633efd9d4b1e.json` (deploy-08 record)
- Deploy-07 deployment record: none. `scripts/deploy.sh` writes the record after the verify step, and deploy-07 stopped at `STEP verify FAIL`; no `releases/deployments/*.json` for commit `d2018e63ecc6` exists.
