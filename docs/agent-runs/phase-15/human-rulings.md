# Phase 15 human rulings

The rulings P15-R0 to P15-R8 are in prompt.md (verbatim). Later rulings are appended here verbatim with their UTC date.

## Rulings P15-R9 to P15-R14 (Zaid Haidry, verbatim, received 2026-11-24 about 02:40Z)

Prep commit X = 1bcef4f798140df4b015bc344a7740c4dc831030. Plan 01: sha256 c47ecbfe7f5bc084775b4bfcafd8162c11d1b085525441f93a6d3a12c92f1db7, add=25 change=3 destroy=1, stateful 0, only replace = module.runtime.aws_ecs_task_definition.query, IAM none. Approval record releases/approvals/dev-c47ecbfe7f5b.md is committed as the latest commit on main (see git log -1). Package 4a/4b/4c passed; local checks 5a-5d passed (graph healthcheck_exit=0, peak 2.39 GB, startup 185 s; all-role startup 408 s, peak 2.26 GB). Neptune started 2026-11-24T02:16:51Z, now available. Billing: Cost Explorer shows -0.00 for November (credits or lag); ledger set to the conservative 2.48.

P15-R9. Accepted with disclosure: Neptune SG egress 443 to the S3 prefix list, the query task role and SG shared by the readers, trivy AWS-0104. Record each in human-rulings.md and the README/report deviations, with the hardening that would fix it.
P15-R10. EMR A: idle auto-termination 10 min, step timeout plus maximum cluster lifetime 60 min, SC_COST_CAP_USD=2.00 per run. Show the recomputed worst case for A in cost-ledger.md before section 8; stop if it exceeds the remaining allowance.
P15-R11 (.gz / C9). D's per-request log may be committed gzipped if 25 MB or less, listed in SHA256SUMS, raw copy kept in ~/scholarchain-runs/phase-15/. If larger, exclude it from git and record its path, size and sha256.
P15-R12 (C10/C11). The experiment engineer drafts experiments/results/summary-draft.md; I review and copy it to summary.md (give me the cp command). Approval records for D, E and F as in the sheet; A relies on its pipeline approval records, and its manifest references them by path and sha256.
P15-R13 (C1). Keep job-ttl-seconds=3600; use workaround (a): a fresh smoke immediately before D and before F (11 of 20 LLM calls). Record it as a known limitation.
P15-R14. The rule-12 violations (read-only, self-reported) are noted; no action this phase. I will record them in human-gate.md.

### P15-R10 restated (human, 2026-11-24, verbatim, after the orchestrator reported the stop)
"Experiment A allowance is ruled in P15-R10 (previous message): $2.00 cap per run, 10 min idle termination, 60 min max lifetime; record it in human-rulings.md."

Orchestrator note: recorded as given. P15-R10 also says "stop if it exceeds the remaining allowance", and the recomputed worst case (2.92 for two runs) exceeds the 0.97 left under the $6 of P15-R7. The restatement sets per-run bounds but does not say that the stop is waived or that the $6 is raised. Section 8 therefore stays unreleased until the human confirms that one point; sections 6 and 7 are unaffected.

### Section 8 confirmation (human, 2026-11-24, verbatim)
"Confirmed for section 8, Experiment A: P15-R10 stands — SC_COST_CAP_USD=2.00 per run (Hadoop and Spark each), idle auto-termination 10 min, max lifetime 60 min; skip the emr-7 fallback if the remaining Phase 15 allowance is below the fallback's bound. Record in human-rulings.md."

Orchestrator reading: given after the orchestrator reported 2.92 (two runs) against 0.97 remaining, this releases section 8 for the Hadoop and Spark runs at no more than 2.00 each (4.00 in total), so the stop in P15-R10 no longer holds A. The $6 figure itself was not changed; the summary and ledger report any overrun as it is. The fallback (bound 1.46) is SKIPPED unless the ledger at that moment shows at least that much remaining; a skipped fallback is recorded with its reason. This also means that a failed Hadoop run on emr-spark-8.0.0 may end Experiment A without a Spark run. "Max lifetime 60 min" is applied as runtime 3000 s + idle 600 s, step timeout 2340 s.

### 7b and the evidence scaling pair (human, 2026-11-24 about 03:34Z, verbatim)
"7b done: upload verified, uploaded=6297, 03:05:16Z-03:32:05Z, exit=0. Committed WO 26 + upload record + docs/agent-runs/phase-15/smoke-explain-deploy.json (explain record, 4854 bytes) + evidence-scaling-activities-01.json. Evidence autoscaling: scale-out 1->2 at 2026-11-24T02:58:32Z, scale-in 2->1 at 03:19:07Z (startup-driven; record as an observed scale-out/scale-in pair, separate from Experiment D). 7c load is running now."

### Rulings P15-R15 to P15-R17 (human, 2026-11-24 about 03:45Z, verbatim)
"Evidence responses saved to docs/agent-runs/phase-15/smoke-evidence-deploy/ (7 files)."

P15-R15 (priorities, replaces the P15-R1 order from here). Core grading criteria come first: "graph + vector RAG at runtime" and "embeddings queried in S3 Vectors" are unmet. New order: 7 (load, running) > A (section 8) > D > Track 2-min > F > E. If time runs short, cut E first, then F; protect A, D and Track 2.

P15-R16 (parallel Track 2). Start Track 2-min NOW in a separate git worktree on a branch (e.g. git worktree add ../ScholarChain-track2 -b track2 from HEAD 8af7b3a), so the main tree stays clean for A and D. Agents edit only the worktree; I commit there; it merges to main after D's raw results are committed, then the second deploy cycle. One-sbt/one-docker still applies across both trees: no agent sbt or docker while I run 7e (live suite) or 8h (local ER sbt); tell me before any agent build. First, report the smallest change that makes the runtime answer use vector retrieval from S3 Vectors (and whether simply enabling semantic query vectors is a partial step), with an estimate.

P15-R17. Track 2 cutoff moves from Tue 10:00 to Tue 13:00 CST. If its live tests or the second smoke do not pass by then, keep image-standin and document the deviation with the 7e live-suite evidence.

"Noted: the 1-of-5 verification result is reported as is; no tuning before experiments."

Orchestrator notes on P15-R16: no worktree was created by the orchestrator or an agent. (a) The path rules in docs/agents.md allow agent writes outside the repository only under the system temporary directory, so agents of this session cannot edit ../ScholarChain-track2. A worktree under the temporary directory would be writable but unowned, so ownership checks would not apply there; not used. (b) The worktree would hold no Terraform state (local, main tree only) and no target/ data, so plan.sh, package.sh and deploy.sh must run from the main tree.

### Track 2 order confirmed (human, 2026-11-24, verbatim)
"Agreed: no worktree. Plan stands: 7 → A → D (raw results committed) → Track 2 edits (two dev.tfvars lines + P15-2-7 test fix) → one consolidated cycle (check, package, plan, deploy, smoke) → F → E. Track 2 cutoff Tue 13:00 CST (P15-R17). Prepare the Track 2 work orders now as text only (no file edits outside docs/agent-runs), so they start the moment D's raw results are committed. Infra-engineer confirms the predicted plan counts (add=3 change=3 destroy=3) before the plan."

### Ruling P15-R18 and the decisions that followed (human, 2026-11-24, verbatim)
"7c FAILED (exit=1), reported as is, not rerun. Neptune 129068/129068 COMPLETE (257 s), DynamoDB 184161/184161 COMPLETE (2346 s). S3 Vectors expected=6039 loaded=0 rejected=322 FAILED: researcher-profile-v1 Failed(101 rejects > max-rejects 100), collaboration-community-v1 Partial(100), collaboration-path-v1 Partial(8), paper-abstract-v1 Failed(101); no pointers moved. Task exit 1. Attempt record releases/load-runs/dev-run-038f46c4fec96549c8eff2ff2e90d2d7.attempt-20261124T033502Z.json; task log copied to docs/agent-runs/phase-15/load-01-task.log, full output to load-01-output.txt; all committed. list-tasks shows <[] or paste>."

"Ruling P15-R18: (1) Diagnose the S3 Vectors rejects now, read-only (storage-engineer): exact reject reasons per index (from the log, the attempt record, and the S3 Vectors limits on metadata size, key length, dimension, data type), root cause, the smallest fix, and whether a rerun of --load-only resumes only s3-vectors with Neptune and DynamoDB skipped as COMPLETE. No raising max-rejects to hide a defect. (2) Meanwhile I start Experiment A (section 8) from the clean tree, since EMR does not depend on S3 Vectors. Any code fix is applied only after the Hadoop run has started or between EMR runs, and needs its own commit, package and deploy only if the image changes (the loader runs from the image — tell me if it does). (3) S3 Vectors is now on the critical path for Track 2 and the "embeddings queried in S3 Vectors" criterion. Priority stays: A > D > S3 Vectors fix + Track 2 > F > E. Give me the 8a block (your revised version) and the 8b–8e steps with literal values next."

"Decisions: 1. Live probe: approved ONLY on the fixed code, before the deploy (GraphVectorAwsLiveSuite's two tests, writing and deleting exactly the three aws-live-* vectors). Skip the probe on unfixed code; the fix's new per-index reject-reason logging confirms the cause on the rerun. If the fixed-code probe fails, stop and report before any package. 2. One cycle: yes. The storage fix + Track 2 tfvars + P15-2-7 go in one commit, with the serving switch OFF; then package, plan, deploy, load rerun (--load-only), 7d, 7e. The switch to aws is the small third cycle after vectors are COMPLETE. Narrowing 8b to core, hadoop, spark and entity-resolution is approved. Starting section 8 now; I'll tell you when 8e is running."

"8e is running (cluster created). Confirmed: in the second cycle both dev.tfvars lines stay unchanged (image-standin, disabled); both flip together in the third cycle. Start the storage fix, WO 28, WO 29 (non-D parts) and WO 27 (reading). Ask before any sbt. If the edits aren't reviewed, checked and committed before the Hadoop run ends, hold them until after the Spark run."

Orchestrator note: the list-tasks value was left as a placeholder in the message, so whether a loader task was still running is not recorded.

### Rulings P15-R19 to P15-R21 (human, 2026-11-24)
Source: R19 and R20 as carried in the orchestrator's session summary (quoted there, recorded after Experiment D's raw commit dcccef4); R21 copied from the session record.

P15-R19 (after 8e failed): "**P15-R19.** Add the EMR security-group egress fix to the second cycle (infra-engineer, WO 35): the minimum egress EMR requires for the primary, core and service-access SGs in our private subnet (VPC-internal plus 443 to the S3 prefix list/endpoints; justify anything wider), with a tftest that fails without it. Predict the new plan counts (storage fix image + SG rules). Record why it was missed (EMR never ran on AWS before) in repair-log.md. Update the ledger with this run's actual cost (2 x m7g.xlarge ~0.5 h + EMR). After the second deploy: load rerun (vectors), 7d, 7e, then Hadoop retry as label exp-a-hadoop-002 with a new approval record; 001 stays in the results as a failed attempt. Tell me the earliest time the second cycle's package step can start." And: "D runs NOW, before the EMR fix. Agents write nothing in the repo while D runs; prepare WO 35 (EMR SG egress) as text only and start it after D's raw results are committed. The second cycle then bundles the S3 Vectors fix + EMR SG egress. No emr-7 fallback: the cause is the network, not the release."

P15-R20: "Probe passed: GraphVectorAwsLiveSuite 2 total, 0 failed, 0 ignored, exit=0. **P15-R20**: Phase 15 AWS allowance raised from $6 to $8 (project total still far under $20); exp-a-hadoop-002 and the Spark run are approved within it at $2.00 cap each. Use your $0.25 estimate for 001, marked as an estimate. Starting D now."

P15-R21: "Smoke retry (second 9a) also ABSTAINED: STEP query FAIL, status 200, answer status ABSTAINED. No more smoke retries tonight (LLM calls used so far: 6g, 9a, 9a-retry = 3 of 20). P15-R21. D runs now WITHOUT evidence/explain IDs: change the d-query-load manifest mix to graph-only endpoints (graph node + neighbors + any other non-LLM graph/health routes; keep the full /v1/query calls only if cheap and bounded) so CPU scaling is driven on the graph service; evidence scaling is evidenced by the startup pair already recorded (02:58:32Z out, 03:19:07Z in). State this deviation and the reason (ABSTAINED answers yielded no evidence IDs; IDs expire after 3600 s) in the manifest notes and the results."

### D done and overnight instruction (human, 2026-11-24 about 06:50Z, pasted text)
"D done: run d-query-load-20261124t053839z-efed1b81a3dd, status=partial, exit=0. sent=186525 ok=186520 (504:1, 409:4), llm=6, phases 7/7, polls 269 (0 failed), metrics_without_data=3. Graph scaling activities (Application Auto Scaling): 1->2 at 2026-11-24T05:59:47Z, 2->3 at 06:03:47Z, 3->2 at 06:23:24Z, 2->1 at 06:25:24Z. Raw results committed (requests.jsonl.gz 2181996 bytes, SHA256SUMS; plain copy 42603256 bytes kept in ~/scholarchain-runs/phase-15/d-raw/requests.jsonl, sha256 019198ab...7015). Start WO 35 (EMR SG egress), record P15-R19..R21, the abstain investigation and the ledger, then review + full check, so the second cycle is ready to package when I'm back at ~7:00 CST. Work overnight on anything that doesn't need me (including drafting experiments/results/summary-draft.md from D's raw data); leave me one READY summary with the exact commands for the morning, in order."

Orchestrator reading: "review + full check" grants the full check slot while the human is away. summary-draft.md: the earlier Write was refused by the harness (refusals row 34), so the text is returned and saved under docs/agent-runs, and the human copies it.

### Morning-sheet decisions, step 1b (human, 2026-11-24, pasted text, verbatim)
"Decisions (step 1b), Zaid Haidry:
1. EMR S3 egress: keep all TCP to the S3 prefix list for primary and core, matching the AWS-documented minimum; disclose it in the deviations.
2. Accepted: the 10-minute idle termination may not work without a public EMR endpoint; no internet egress added. Remaining limits: auto-terminate after the last step, 2340 s step timeout, 3000 s script cutoff (I keep the Mac awake during EMR runs). Disclose it.
3. emr-7 fallback stays OFF for 002.
4. Yes: 002 may start if its own bound fits the $8.00 allowance; Spark is decided separately with actual numbers.
For human-gate.md: noted the D-manifest reason correction, the scale-out timing caveat, and refusal rows 43-47; I'll judge them at the gate. Stopping for the night; resuming ~7:00 CST with the morning sheet."

Orchestrator note on 1: AWS documents the all-TCP minimum for the core group only; the primary group matches it by choice (work-order-35b-report.md). The disclosure says so.

### Spark decision (human, 2026-11-24 about 08:47Z, verbatim)
"exp-a-hadoop-002 PROVEN, exit=0: run_id=run-0a8c9d7d27edc29d44b2ac28e6a78691, cluster j-00669301O8IPXHD4P6OM, step s-01547751A8CBFMFF39WV COMPLETED; J01-J07 counters in the log; manifest_commit_matches=false (expected, C4); carry-over-2 OBSERVED. Run record committed. Before 7d: <S line>; Spark decision: GO (exp-a-spark-001, cap 2.00). Please write the ledger rows now and tell me when; I'll do 7a/7b meanwhile (sbt for 7b — no agent sbt)."

Orchestrator note: the S line was a placeholder; the orchestrator's computed value is in the ledger. The actual cost of 002 is an estimate (Billing lags), so "with actual numbers" (decision 4) is met only with that estimate.

### Track 2, F and the second overnight instruction (human, 2026-11-24, verbatim)
"Track 2 PASSED. Deploy 03 exit=0 (digest 57c44467…). Query startup: ready=true runtimeSource=aws-hybrid serving "backend=aws-hybrid graph=neptune vectors=s3-vectors analytics=image" semanticQueryVectors=stored-document startupMs=232512 run-038f…. Smoke 03: RESULT smoke=full, query ANSWERED, PARTIALLY_SUPPORTED, 8 evidence IDs; explain counters graphFacts=7 semanticItems=1 claims=8 kept=1 removed=7 llmCalls=2. All 8 evidence + explain = 200. Committed 9f7a7a4. Starting F now (smoke answer at ~09:58Z)."

Pasted text: "F done: run f-failure-recovery-20261124t100254z-29f2de7b2c5e, status=partial, exit=0. sent=21440 ok=16663 (500:871, 503:3903, 504:2, 409:1), llm=2, phases 3/3, polls 62 (0 failed), actions_unconfirmed=0. Stop-task: verified group service:scholarchain-dev-graph before stopping; task c6ed1103… stopped (reason experiment-stop-graph-task), action confirmed 10:06:13Z; ECS started replacement 26b3aefa… at 10:06:18Z. Raw results committed. I'm stopping for sleep now; back around 9:00 CST. E is NOT run yet — I'll run it first thing (or we cut it). While I'm away, work only on what doesn't need me: analyse F (500 vs 503, recovery time) and D from the raw data, draft experiments/results/summary-draft.md (A, D, F, Track 2, deviations B and C, E pending), the results tables, and the phase-close report draft. No sbt, no docker, no commits, nothing AWS. Leave me one short READY list for the morning: E, derive, summary copy, evidence, close. Neptune and services stay up for the demo."

### E, B, Billing and close (human, 2026-11-24 14:08 CST, verbatim)
"Back (14:08 CST). Decisions: E RUN now (local, sbt — no agent sbt until I report). B stays NOT RUN, justified deviation (bounded corpus too small for managed scaling within budget). Billing: still credits/≈0, keep 2.48 + your estimates. Priority now is closing Phase 15 within ~1 hour: after E, I run derive, summary, evidence, close. Prepare the human-gate.md template text for me so I can sign it fast. Phase 16 and 17 must start this afternoon."

### P15-R22 and WO 01 (human, 2026-11-24 about 20:34Z, pasted text, verbatim)
"Derive: <exit code, MISSING count and lines>.

P15-R22 (allowance): Phase 15 allowance raised to $9.00 to cover the always-on runtime through phase close. From the Phase 15 close onward, always-on cost (Neptune, services, NAT, leftover endpoint) is ledgered under Phase 16/17 (demo + evaluation), not Phase 15. Project target ≤ $20 total and the $24 limit stand; after the demo is recorded I stop Neptune.

WO 01 diff (guard fix + secret screen, .claude/hooks): reviewed at summary level; its hook tests pass in check-05/06. I ratify it at the gate in human-gate.md."

Orchestrator notes: (1) the derive line was a placeholder; the orchestrator read the result from the human's log 20261124T203410Z-derive.txt. (2) The committed WO 01 diff (1bcef4f) covers five files under .claude/hooks and docs/agents.md (limitation 19, changelog), 482 insertions. The secret screen is not in it: that is WO 02, scripts/collect-evidence.sh, which is not constitutional. (3) Ratification is stated as intended at the gate; it takes effect in human-gate.md, followed by a fresh session.

### Derive result and R22 restated (human, 2026-11-24 about 20:40Z, pasted text, verbatim)
"Derive: self-test passed, exit=0, "derived 3 run(s) into experiments/results; 6 missing entries"; D raw sha 019198ab…7015 matches. MISSING (all explainable): (1) D 21-Latency-p95 per-route /v1/graph — no per-route data (API GW detailed route metrics not enabled; stage-level p50/p95/p99 present); (2,3) D DynamoDB Read/WriteThrottleEvents — no data points = zero throttles (CloudWatch emits nothing without events); state it that way, not as 'unmeasured'; (4,5) D and F scaling-activities: earlier activities outside the window filtered, not missing; (6) hadoop-001 no evidence object — failed run, as recorded. Log: latest ~/scholarchain-runs/phase-15/*-derive.txt.

P15-R22 (allowance): Phase 15 allowance raised to $9.00 to cover always-on runtime through phase close; afterwards always-on cost is ledgered under Phase 16/17. Project target ≤ $20 and the $24 limit stand; Neptune stops after the demo recording.
WO 01 diff: I ratify it at the gate (hook tests pass in check-05/06).

Fill the PENDING cells, review the E section with them, and tell me when the summary draft is ready to copy. Then give me the human-gate.md template so I can sign quickly."

### P15-R9 disclosures and hardening (orchestrator; to be copied to the README and the report)
| Accepted item | Why it exists | Hardening that would fix it |
|---|---|---|
| Neptune SG egress TCP 443 to the S3 prefix list | The bulk loader reads load files from S3; the group had no egress. The need is inferred, not documented | Confirm the need from a load attempt and VPC flow logs, then remove the rule after the load or restrict S3 access with a bucket-scoped gateway-endpoint policy |
| graph and evidence share the query task role and security group | Deadline; the readers keep the query role's write actions | One role per service: graph read-only (Neptune, S3 Vectors, semantic context); evidence GetItem on query-records only; query keeps the writes. One SG per service; no Neptune egress for evidence |
| trivy AWS-0104 (unrestricted egress) on the shared SG | HTTPS to AWS APIs and the model APIs through NAT | Readers need no model APIs: restrict their egress to interface and gateway endpoints or prefix lists |
| Evidence and explain records expire after 3600 s (P15-R13) | job-ttl-seconds kept | A separate, longer evidence TTL |
| EMR primary and core egress, all TCP to the S3 prefix list (step 1b, decision 1) | AWS documents it as the minimum for the core group; the primary matches it by choice. The prefix list covers every S3 bucket in the Region | Narrow to 443 after a cluster run shows it is enough; a bucket-scoped gateway-endpoint policy |
| EMR 10-minute idle termination may not work (step 1b, decision 2; P15-R10) | AWS: the metrics collector must reach a public API endpoint; the nodes have no internet egress. Remaining limits: auto-terminate after the last step, 2340 s step timeout, 3000 s script cutoff (needs the human's machine awake) | A private path to that API, or scoped egress, and a server-side runtime limit |

## Orchestrator interpretation notes (corrections welcome at any stop)
- N1. F-b: the Neptune half of the P1-a live evidence is an in-VPC `verify-stores` task, because the Mac cannot reach Neptune. DynamoDB and S3 Vectors use `sbt storageAwsLive` from the Mac.
- N2. F-f: the ER step of Experiment A runs locally between the two EMR runs with the recorded adjudications; no LLM call.
- N3. F-g: vector retrieval uses stored document vectors as the query vector (Voyage $0).
- N4. Container Insights stays off; the four free sources in plan.md are the task-count evidence (P0-b allows this with the justification stated).
- N5. `aws` backend is hybrid per P15-R1 P1-a ("everything else may stay on the baked data").
- N7. Experiment A uses the current er-v4 policy; run-038f... (the loaded and served run) used er-v3, which current code cannot reproduce. P15-R1 P0-d asks for comparison "where the inputs match": the Hadoop stage is compared on record counts and counters, the Spark stage is reported as a different-policy run, with the difference explained. Serving and the loaded stores stay on run-038f....
- N8. Finding C1 (WO 13): evidence and explain records expire after 3600 s. Orchestrator choice within the rulings: no TTL change; a fresh smoke query right before D and before F supplies live IDs (about 11 of the 20 allowed queries in total).
- N6. Evidence, explain and query records go to DynamoDB (existing table) so that the evidence service can be stateless (P0-b).
