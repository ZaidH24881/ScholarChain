# Phase 17 status

- 2026-11-26T02:40Z (Wednesday 20:40 CST): prompt.md saved, byte-identical to phase-17-prompt.md (9,119 bytes). standing-instructions.md copied (the Phase 16 prefix is verified byte-identical) and the Phase 17 rulings appended. Required reading done. plan.md, common-rules.md, work orders 01 to 04, human-rulings.md (Q1 deadline, Q2 teardown timing, Q3 carry-forwards), cost-ledger.md, and refusals.md (row 1) written. Work orders 01 to 04 launched in parallel (documentation-engineer x2, infra-engineer, deploy-engineer). No sbt or docker for agents.
- 2026-11-26T02:44Z: WO 04 (deploy-engineer) returned BLOCKED-ON human. Live commands L0 to L10 are prepared, and three refusals are recorded (refusals.md rows 2 to 4). The report is saved as work-order-04-report.md. WO 01 was sent the query-example shapes so the README matches the sheet. live-session-sheet.md is assembled after WO 03 returns L8 and C4.
- 2026-11-26, after 02:50Z: WO 03 (infra-engineer) returned COMPLETE. scripts/release-manifest.sh is written; bash -n and shellcheck pass; it has never been run. terraform fmt and validate pass, and the 3 offline tftests pass; nothing has changed in infra, scripts or modules since 8ba39db. Refusals are recorded in rows 5 to 7, with carry-forwards CF-1 to CF-3. live-session-sheet.md is assembled (L0 to L10, L8b inventory, C4 teardown and post-teardown inventory). WO 01 and WO 02 are still running.
- 2026-11-26: WO 02 returned COMPLETE: six documents and a link check (1 missing link, to deliverables.md, which WO 01 writes). Refusals are recorded in rows 8 and 9; the guard crash was hit again. Finding: the actual sizes (5,421 works) are below the instructor's guidance of about 10,000 / 50,000. The deliverables index must show this as PARTIAL. WO 01 is still running.
- 2026-11-26: WO 01 returned BLOCKED-ON, with an addendum. It wrote README.md, deliverables.md, api.md, runbook.md, demo-script.md and versions.md. Refusals are recorded in rows 10 to 14; the link check was refused and not rerun (Q4). local-replay-sheet.md (A1 to A7) is written. Q4 and Q5 have been added to the rulings. WO 05 (code-reviewer, round 1) is launched on the documentation set, the script and the sheets.
- 2026-11-26: WO 05 returned REQUEST_CHANGES: 3 major, 7 minor (review-report.md). The orchestrator repaired P17-1-3, P17-1-7 and the sheet side of P17-1-8 in live-session-sheet.md. WO 06 (infra-engineer, P17-1-1) and WO 07 (documentation-engineer, the other findings) are launched in parallel. The re-review follows after the repairs, the live session, and the manifest run.
- 2026-11-26: WO 06 is repaired. Its runtime check was refused (row 15) and is now human step A8. WO 07 is COMPLETE (row 16). A4 now uses the example config. The sheet notes when to record the local demo items. **All drafts are done. Agents are idle and waiting for the human.** Next, the human runs: A1 to A8 (local-replay-sheet.md); L0 to L10 (live-session-sheet.md); the evidence commit and the log-group decision; C4 teardown and the inventory; the documentation commit, C1 clean-clone `sbt clean check`, and C2 release-manifest (dry run, then the real run). Then WO 08 (test-engineer reads the C1 log), the documentation update with the live figures, and the re-review (P17-R7, once).
- 2026-11-26: human decisions on Q1, Q2, the ER set, log groups, Q4, Q5 and the demo length are recorded in human-rulings.md. log-group-decision.md is written. C4 in the sheet now uses `--keep-log-groups`. No length limit is in the specs; project-spec.md:392 requires three probes. WO 08 (documentation-engineer: demo cut to 12-15 min, Q5 wording, rows for the rulings) is launched. The safety-tag commands have been given to the human; agents do not tag or push.
- 2026-11-26: WO 09 (the Q6 wording) and WO 10 (the extension date, error E-1) are done. Agents are idle.
- 2026-11-28T14:11Z: human cost ruling (human-rulings.md, "Cost ruling"). Billing shows 18.09 of 24.00 USD, recorded in cost-ledger.md. Tonight: the live session L1 to L9 (with demo Part 2), then the C4 teardown; L10 is skipped. Tomorrow, after teardown: local replays A1 to A8, the link check, demo Part 1, the documentation updates and the final review. Refusal 19 (a false positive on a shell append) is recorded; the records were edited with Edit. The orchestrator stands by for the live outputs and the teardown inventory.
- 2026-11-29: the human reports the live session and teardown done. Evidence commit 78ed82c. Orchestrator checks against the files:
  - smoke-04: `RESULT smoke=full`, exit=0, PARTIALLY_SUPPORTED;
  - plan 04: 0/0/0;
  - teardown run 1: FAIL at delete-images (T-1);
  - teardown run 2: 206 destroyed, then verify FAIL with 47 Tagging-API entries (T-2);
  - no secret-value patterns in either log.

  Repair log, cost ledger (estimate about 20.6 USD at teardown) and refusals (CF-11, CF-12) updated. gate-draft.md is written with the remaining plan B1 to B11 (deadline 2026-11-30 20:00 CST). WO 11 (documentation-engineer: live, teardown and cost results) is launched.
- 2026-11-29: WO 11 COMPLETE (work-order-11-report.md). It touched only Markdown files the agent owns, no source or build file, so control rule 11 does not apply. Refusal row 20 is recorded, with the disclosure of an inline link check. B4 is done. Waiting for the human: B1, B2, B3, then B6 and B7.
- 2026-11-29: human statements are recorded in human-rulings.md, cost-ledger.md and gate-draft.md:
  - no paid demo take (2 of 6 queries);
  - step 2.8 recorded (dashboard D window, reader latency no data);
  - step 2.3 claim counts;
  - A1 running; A6 done;
  - rows 13 and 20 judged at the gate.

  These go into the documentation in the next documentation pass, after B3.
- 2026-11-29: the human reports A1 to A5 (files under docs/agent-runs/phase-17/):
  - A1 PASS: check_exit=0; 1991 tests, 1990 passed, 0 failed, 1 skipped; fmt_exit=0 with no source change.
  - A2 PASS: 545/0, 0 shell-level failures, three probes blocked.
  - A3 PASS: all six exits 0, aws v6.70.0.
  - A4: steps 00 to 06 OK, then `STEP budget FAIL` "run estimate 8 USD exceeds the remaining project budget 5.91 USD (cap 24 - spend 18.09)", a4_exit=4. This is the budget guard reading the ledger line CUMULATIVE_AWS_SPEND_USD=18.09. It conflicts with the ruled Q6 wording "plus the Phase 17 dry run", so it is raised as Q7.
  - A5 NOT IDENTICAL: 7 result files changed; the EMR inputs report "directory not found"; 8 p16 directories have no run record.

  The orchestrator's search of derive.py was refused (row 21). WO 12 (experiment-engineer, read-only diagnosis) is launched. The planned documentation pass is renumbered WO 13; test-engineer becomes WO 14 and code-reviewer WO 15.
- 2026-11-29: WO 12 COMPLETE (work-order-12-report.md; read-only, no refusals). A5 has two causes: the EMR inputs are outside Git and were not passed, and the p16 tool directories are read as runner runs. Orchestrator error E-2 (the A5 expectation) and CF-13 and CF-14 are recorded. A5 is PARTIAL. The human is advised to restore experiments/results from HEAD; the A5b partial check is optional.
- 2026-11-29: human results:
  - Q7 = (b);
  - A5 restored;
  - A5b: no emr*.csv changed, only the p16 rows;
  - A7 PRIVATE;
  - A8 `true` (P17-1-1 is runtime-verified).

  Next on the human side: the link check, B2 and B1. WO 13 (documentation-engineer) is launched once the link check and B2 are in, as a single pass.
- 2026-11-29: B2 done. The inventory is empty for every service; the human accepts the verify FAIL. Finding: the 4 log groups were deleted by terraform destroy, so `--keep-log-groups` had no effect. The orchestrator confirmed this from teardown-2.txt (T-3, error E-3, CF-15). log-group-decision.md, repair-log.md and gate-draft.md are corrected. The runbook and the other docs are corrected in WO 13, after the link check.
- 2026-11-29: the human's link check passed: link-check.txt, 20 files, `RESULT checked=741 missing=0` (Q4 closed). WO 13 (documentation-engineer) is launched with the replays, link check, B2, log-group correction, Q7 sentence, human statements, runbook citation and CF-14. B1 follows after WO 13.
- 2026-11-29: WO 13 COMPLETE (work-order-13-report.md). Only Markdown files the agent owns were changed. Orchestrator spot-checks passed. Refusal row 22 is recorded for the gate. Next for the human: optionally rerun the link check (new links were added after 10:12Z), then B1, B6 (Part 1) and B7.
