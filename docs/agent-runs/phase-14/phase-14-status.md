# Phase 14 status (orchestrator)

STATUS: READY-FOR-HUMAN-GATE. 2026-11-23. See phase-close-report.md. Evidence: evidence/20261123T092545Z-5302d996b9b0 (318 files, SHA256SUMS sha256 b3dbd2dd...ff35).

## Stage D and E
Deploy 10 passed: task definition :5. Smoke 3: RESULT smoke=full, ANSWERED and VERIFIED, 7/7 evidence IDs resolve. Stage E documents are written (deployment report, incident report, repair log, rulings, cost ledger, carry-forward, close report).

## Earlier: READY-FOR-HUMAN-APPLY (deploy of plan 10)

## After deploy 08
- Smoke 1 abstained OUTPUT_LIMIT_REACHED (ruling F5). Fixed by raising the synthesis cap to 4096 (work orders 39-40); deploy 09.
- Smoke 2 abstained MALFORMED_MODEL_OUTPUT (ruling F6). The local raw capture (work orders 42-45) found that the v3 reply was wrapped in a markdown fence while its content was valid.
- Ruling F7: the parser accepts exactly one fence, and the prompt is answer-synthesis-v4 with no fences (work orders 46-50; check-06 1,912 tests). The local confirmation passed: both calls ACCEPTED, no fence, PARTIALLY_SUPPORTED.
- Plan 10 at Z f159038ac0d18570b83b1dd23da1d3289c827b0a: PSHA10 d345c926...6fed56, add=1 change=1 destroy=1, stateful 0. The approval record was repaired by the human (fix A, HEAD 40d85d9a).
- Release tree OK (work orders 52 and 53); dry run 10 exit 0; deploy-engineer AGREE.
- Next: deploy C (work-order-52-report.md), H1-H3, Neptune available, smoke 3 (H4), H5.

## Earlier: plan 08 (superseded)

## After deploy-07
- Deploy-07 applied, but every task exited 1: models.embedding-model-version was CHANGE_ME (ruling F3). The /tmp audit root was also likely unwritable on Fargate (ruling F4).
- F3 was fixed in work orders 31-33, with the query-task-env gate. F4 was fixed in work orders 34-35 (Dockerfile VOLUME /tmp), confirmed against the AWS bind-mount doc.
- The human committed Z 633efd9d4b1ebd0bec7223a785a6082e40d07392. The F4 local check passed: volume /tmp, audit dir owned by 10001, readyz 200, startup 200615 ms.
- Plan 08: PSHA8 cdf8704e5615fc60a0322df790904ffa451408531fe7ec2a3cb4c00591e12988, add=1 change=1 destroy=1, stateful 0.
- Work orders 36-37: release tree OK (twice); dry run 08 exit 0, no WARN; deploy-engineer AGREE.
- Next: the human runs deploy C (work-order-36-report.md), then the verification work order (smoke test with /readyz; deployment report).

## Earlier: plan 07 (superseded)

## Stage C after deploy-03
- Deploy-03 failed at the dashboard (ruling F1): 167 of 168 resources created. Fixed in work orders 25 and 26.
- Plan 04 was rejected for a Cloud Map replace (ruling F2). Fixed in work orders 27 and 28.
- Plans 04, 05 and 06 are void.
- Plan 07 at Z d2018e63ecc6dcbfd64734ec2e8ea3ecb6de832f: PSHA7 3ae45c822e89d29bd14d22623a8eb1c5a7b6363a09e9fda3ac909b660f59f880, add=2 change=1 destroy=1, stateful 0.
- Work orders 29 and 30: release tree OK (twice); dry run 07 exit 0 with no WARN; deploy-engineer AGREE.
- Next: the human runs deploy C (work-order-29-report.md), then the verification work order (smoke test, deployment report).
- Open for the human: the control-gap decision on the state-read slip (work-order-27-report.md).

## Earlier: plan 03 (superseded)

## Stage C so far
- The bootstrap deploy, the secret puts and their evidence were done by the human and committed.
- Ruling C1 (credential_process profile mode) was implemented in work order 20 and reviewed in work order 22 (APPROVE). docs/reproduce.md was updated in work order 21. Committed by the human as Y.
- Y = 0aef78df98a47db4023bcf6f85a7f19ab6f19e4b. Package d0cf95a4...e397 is releasable.
- Plan 03: PSHA3 348afc237ffd4508e9ac02ac23639111d4c985308a4c0affebeae65f3a68abbd, add=168 change=0 destroy=0, stateful 0, profile mode. Approval record dev-348afc237ffd.md. Plan 02 is void.
- verify-release-tree.sh exit 0, twice (work orders 23 and 24). Dry run 03 exit 0, no WARN. deploy-engineer: AGREE.
- Next: the human runs command C (work-order-23-report.md). Then a verification work order covers the smoke test and the deployment report.

## Stage A summary
- Readiness plan, then rulings D1-D12, E1 (Option C: data baked into the image), G1 (grace omitted), pre-rulings 1-2 and S1 (human-rulings.md).
- Prep work orders 05-14 complete. Checks check-01 to check-03 passed (1,874 tests). Review rounds 1-3 ended APPROVE, with P14-3-3 carried to Phase 15.
- Wave 2 (the D3 loader subcommand and scripts/load-stores.sh) moved to Phase 15 as its first item, together with Track 2.

## Stage B summary
- The D2 v3.1 regeneration and the cache-only stand-in rebuild were run by the human (logs in ~/scholarchain-runs/phase-14/).
- Step 4c blocker: `_sc_record_value` collided with its callers' out-parameter `v` ("v: unbound variable" under bash 3.2).
  - Work order 16 fixed it, with a regression gate in check.sh 7b (11/11 cases under /bin/bash 3.2.57).
  - Work order 17 review: APPROVE. Minors P14-B-1 (carried to Phase 15), P14-B-2 (handled by the commit) and P14-B-3 (accepted).
  - The human committed the fix.
- Bootstrap plan: X 9db297c21f67016ca607793905fc491c5515d699, NN 01, PSHA 15ebb395dee9de6f70906719d032ef29d9766e5943c9698574a673fefe0ae45a, add=5 change=0 destroy=0. The approval record is dev-15ebb395dee9.md.
- Local container check passed: startupMs 175782, peak 2081497088 bytes, readyz 200.
- Step 8: verify-release-tree.sh exit 0 (work order 18).
- Step 9 dry runs (bootstrap deploy and rollback): both exit 0 with no WARN. Verified by deploy-engineer (work order 19), and verify-release-tree.sh exit 0 again at HEAD 571e09ec.
- Refusals: rows 19-26, none retried.

## Next
Stage C, human: the bootstrap command in work-order-19-report.md, then the S1 secret puts and the full plan (stage-b-commands.md).

Residual risk: the `printf -v` out-parameter helpers in common.sh outside the record path are not fully audited; `sc_record_source_sha` and `sc_git_sha` were spot-checked clean.

AWS spend: $0.00 so far.
