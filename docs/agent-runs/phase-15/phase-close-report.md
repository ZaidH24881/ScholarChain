# Phase 15 close report: DRAFT (orchestrator)

Status: DRAFT, 2026-11-24. The human decides acceptance in `human-gate.md`. Nothing here is accepted until then. Sources are the work-order reports, the records and the review report; experiment figures are in `work-order-46-report.md` (draft summary) until `experiments/results/summary.md` exists.

## What the phase delivered
| Item | State | Evidence |
|---|---|---|
| Elasticity (D) | Graph service scaled 1 to 2 to 3 and back to 1 under load; run partial (5 of 186,525 requests not 200) | experiments/d-query-load/raw |
| Failure and recovery (F) | Graph task stopped under load; 183.5 s client-visible outage; service minimum is 1 task, so not a failover; run partial by the runner's rule | experiments/f-failure-recovery/raw |
| EMR baseline (A) | exp-a-hadoop-001 FAILED (missing security-group egress); -002 and spark-001 PROVEN | releases/pipeline-runs |
| Stores and hybrid path (Track 2) | Load 01 failed for S3 Vectors, rerun COMPLETE, verified twice; deploy 03 configures the query service for Neptune and S3 Vectors (dev.tfvars; the startup line is in the human's message only); one semantic item, consistent with a self-match, in a live answer; no verified claim cites it; graph and evidence readers stay image-standin | releases/load-runs, deployments, smoke-explain-03.json |
| B, C | Not run: justified deviations (B decided 2026-11-24) | human-rulings.md |
| E | Run, exit 0, local on image-standin, 30 of 30 OK, 6 empty; no vector ranking quality and no fusion gain shown | experiments/e-retrieval-modes/raw; 8c71bb3 |
| Deployments 01 to 03 | Verified; reports by deploy-engineer | releases/deployments |

## Gate items
- Scale-out and scale-in shown: yes (graph, D). Evidence-service pair recorded separately (startup-driven, human note).
- Synchronized timestamps: UTC throughout; host-to-AWS offset not recorded.
- Raw data preserved: met with a caveat. D (gzip, checksums) and F (hashes in run-record.json) are committed; the console logs in ~/scholarchain-runs, target/ and ~/scholarchain-exp-a are outside Git; the evidence copy (collect-evidence) is PENDING; the two A CloudWatch metrics were not collected.
- Costs and limits stated: estimates; Billing about 0 (credits), 2.48 kept; allowance 9.00 (P15-R22).
- Failures reported: yes (summary failures list, repair-log).

## Open before acceptance
1. Experiment D, 100 clients: the human's acceptance of not running it.
2. Derive run done (exit 0 by the human's message, 6 missing entries explained); summary.md to be copied by the human.
3. Neptune stop after the demo; endpoint vpce-0546ed2ed603baaf0 left for cleanup.sh.
4. collect-evidence run; evidence committed.
5. Human ratification of the constitutional diff (WO 01) and of the rulings; gate judgement on refusal rows, including the rule-12 violations 16, 28 (borderline), 29, 30, 41, and the refusals and disclosures 43 to 51, and the interim-rule slip on infra/terraform.
6. Review findings carried: P15-9-2, 9-3, 9-5, 9-6, 9-7; P15-1-8, 2-3, 2-5, 2-6; answer quality (0 of 5 smokes fully verified) for Phase 16.

## Process notes for the human
- Checks: check-05 (cycle 2) and check-06 (cycle 3) passed on their trees, 1,991 tests, 1,990 passed, 0 failed, 1 skipped. check-01 failed and is kept. After check-06 no source changed except documentation text and records (confirm with `git diff --stat 8ba39db..HEAD -- modules tests project prompts scripts experiments infra`).
- The orchestrator's own errors: E-5 (unchecked manifest reason), E-6 (wrong ER stop rule), E-7 and the ledger prose line that broke a script check, the first morning sheet's cost rule (P15-7-1) and step 8a (P15-9-1), and ten refusal rows attributed to the orchestrator (1, 2, 24, 25, 31, 43, 44, 46, 48, 50; row 24 was the guard crash; in some, for example 43, 44 and 50, related content was obtained another way and is disclosed there).
- Deadline: Phase 15 target close Tue 12:00 CST; submission Wed 2026-11-25 23:00 CST.
