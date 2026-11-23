# Phase 14 human gate: apply and deploy through human approval

Date: 2026-11-23
Decision: ACCEPTED

## Gate checklist
- Services healthy and ready: MET. Deploy 10 (exit 0), task definition :5, 1 running task; /healthz 200; /readyz 200 (auth, runtime, run, circuits ok); services.started ready=true, keySource secrets-manager.
- Deployed image digests match the commit: MET. Image sha256:7f6053df...3732 for commit f159038ac0d1 (plan 10, sha256 d345c926...6fed56); pushed digest = running digest = packaged image; data index 6af8c59d... = load approval record.
- Smoke query returns an evidence-backed response on loaded sample data: MET. Smoke 3: RESULT smoke=full, exit 0. Query (Mengying Zhao, gold q04) ANSWERED, verification VERIFIED, 7 evidence IDs, all 7 resolve via /v1/evidence (H5: 0 fails). Answer: Zhaoyan Shen 3, Zhenge Jia 2, Chun Jason Xue 2, Jingtong Hu 2, Zhiping Jia 2 joint publications (2015-2026). Idempotency replay (Idempotent-Replayed=true, same job and query), error path 401, readyz, alarms PASS, AWS checks, emr_network_leftovers=0.
- No critical alarm active: MET (6 alarms OK, 0 in ALARM).
- Deployment report archived: MET. releases/deployments/dev-20261123T090555Z-f159038ac0d1.md and .json; evidence/20261123T092545Z-5302d996b9b0 (318 files; SHA256SUMS sha256 b3dbd2dd...ff35).

## Before-starting confirmations (course)
Plan checksums verified per plan; account 653749717498 and region us-east-2 confirmed in every script; cost bounds confirmed (verified prices: Neptune db.t4g.medium $0.093/h Standard, NAT $0.045/h + $0.045/GB); no unexplained destroy or replacement (every replace explained; void plans 02, 04, 05, 06 moved out); the deployment command and Terraform apply path approved per plan via committed approval records (bootstrap 01, full 03, then 07, 08, 09, 10).

## Execution model
Per P14-R0 (constitutional): I executed every AWS-mutating script outside Claude Code; deploy-engineer prepared exact commands, read the recorded output and verified; agents held no AWS credentials.

## Incidents and repairs (repair-log.md I-1 to I-12)
- the bash 3.2 approval-parser crash;
- the 15-minute credential lifetime (C1: credential_process profile mode);
- deploy-03 dashboard JSON (F1);
- plan-04 Cloud Map perpetual diff (F2);
- plan-05 transient S3 refresh read (bucket present, no DeleteBucket in CloudTrail, state intact);
- plan-06 (my interrupted run);
- the deploy-07 crash loop from a missing SCHOLARCHAIN_EMBEDDING_MODEL_VERSION (F3, plus the required-env gate);
- Fargate /tmp ownership (F4, proven with the local volume check and on Fargate);
- smoke 1 OUTPUT_LIMIT_REACHED (F5: synthesis cap 4096);
- smoke 2 MALFORMED_MODEL_OUTPUT (the v3 fence, diagnosed by raw capture; F7: synthesis prompt v4, plus one-fence tolerance);
- the bad approval commit (empty plan_sha256, replaced before push);
- I-12: an agent's recursive grep surfaced Terraform state lines (no secrets); guard fix ruled for Phase 15 WO 1.
The incident report docs/incidents/2026-11-23-deploy-07-query-crash-loop.md is accepted as the course demo's failure-and-recovery example.

## Ratifications
- Constitutional diffs from factory-engineer WO 13 (CLAUDE.md, docs/agents.md, settings.json, the hooks, deploy-engineer.md, infra-engineer.md, commands/deploy.md, commands/run-pipeline.md): ratified. They only narrow access: *.tfplan denied to agents; generated release records; load-stores.sh human-only in all invocation forms; committed approval records for data loads and pipeline runs; validator checks. A fresh session follows.
- All rulings in human-rulings.md (D1-D12, E1, G1, S1, C1, F1-F7, the pre-rulings, the plan approvals, the planner fence residual risk, LiveTaskCount to Phase 15, the state-read ruling).
- The deployment report and the incident report: accepted.

## Disclosed limitations
- Serving backend is image-standin: the approved run is baked into the image and verified at startup. The AWS read path (Neptune, DynamoDB, S3 Vectors) is Phase 15 Track 2, deadline 2026-11-23 12:00 Central.
- A single query service (max 1, in-memory request state); the 3-service split and elasticity come in Phase 15.
- Audit records in /tmp are lost on task stop.
- v2 synthesis is not a viable fallback (schema errors).
- Gold q04's expected top coauthor to be checked in Phase 16 (the answer ranks Zhaoyan Shen 3 above Zhenge Jia 2).

## Cost
CUMULATIVE_AWS_SPEND_USD conservatively 1.25 pending the Billing console figure. External APIs this phase about $0.012-0.016 (raw captures $0.0039853 + $0.0027531, smoke queries). Neptune stopped about 09:12Z; NAT and one Fargate task running.

## Carry-forwards
carry-forward.md items 1-34. Phase 15 first:
- the state-read guard (WO 1);
- Track 2;
- the loaders and load-stores.sh;
- the 3-service split;
- elasticity with task-count capture and alarm;
- the HTTP-only agent smoke mode;
- the collect-evidence secret screen (item 34).

## Sign-off
Signed: Zaid Haidry, human operator, 2026-11-23