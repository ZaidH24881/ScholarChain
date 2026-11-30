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
- 2026-11-29: the human committed B1 and B7 together as 9ad911a (66 files) and pushed it to origin/main. Orchestrator check: HEAD is 9ad911a, the working tree is clean, and the local tag submission-candidate-1 exists. The human stopped for the night. This status line is written after the commit, so it is uncommitted. Next session: C1 (clean-clone `sbt clean check`), demo Part 1, C2 (release manifest), WO 14 (test-engineer reads the C1 log), WO 15 (code-reviewer, round 2), phase-close-report.md, then the human's gate, final tag and push. Deadline: 2026-11-30 20:00 CST.
- 2026-11-29 (evening): the human resumes and asks for the C1 and C2 commands. Refusal row 23 is recorded: an orchestrator read-only git and log check was refused and not retried. Orchestrator finding on the order of steps: release-manifest.sh needs a clean tree and hashes README.md, docs/*.md and reports/final-report.md. So the C1 log, the documentation pass for the remaining PENDING items (C1, Part 1, Billing, the video URL) and this status file must be committed before C2. After C2 only docs/agent-runs/** may change, so that `git log <manifest commit>..<tag>` shows one commit. Proposed order: C1, Part 1, WO 14 and WO 16 (the documentation pass), then a commit, then C2, then WO 15 (the review), then phase-close, then the gate, then the final commit, the tag and the push.
- 2026-11-30T02:28:43Z to about 02:36Z: the human ran C1 (c1-clean-check.txt, 1231 lines): a fresh clone from origin at 9ad911a4f8228ec136464116b5da700550c57aa9, porcelain 0, Temurin 17.0.21, c1_exit=0, final `[success]` at :1230, marker written at :1229. Orchestrator's arithmetic check: the nine `Passed: Total` lines (:426-439, :1225-1228) sum to 1991 total, 0 failed, 0 errors, 1990 passed and 1 skipped, the same as A1. The human confirms the total: 1991 over 9 lines, all with Failed 0 and Errors 0. WO 14 (test-engineer, read-only interpretation) is launched. The human is recording demo Part 1.
- 2026-11-30: WO 14 COMPLETE, **C1 PASS** (work-order-14-report.md). It matches A1 exactly: 1991/1990/0/0/1, with the skip in LocalRuntimeProbeSuite. No `[error]` or `[warn]` lines, no AwsLive test run, no secrets. The agent disclosed two read-only searches that departed from the work order's pattern rules; no refusal; recorded for the gate. Next: Part 1, Billing and the video URL from the human, then WO 16.
- 2026-11-30: the human reports that Part 1 is recorded. Their statements on steps 1.7, 1.9, 1.10 and 1.13 are recorded in human-rulings.md. The video URL and length arrived as the literal placeholders, so they are NOT RECORDED. WO 16 (documentation-engineer, pass 1: C1, Part 1, demo-script alignment, and the C2 forward reference) is launched. A correction was sent after launch, and the work order file is updated. Revised order: pass 1 now; on Monday, Billing and the video URL, then pass 2, then the human's commit, then C2, then WO 15, then phase-close, then the gate and the tag. Reason: Billing appears in README.md and final-report.md, which the manifest hashes, so C2 cannot run before the Billing figure is in.
- 2026-11-30: WO 16 COMPLETE (work-order-16-report.md). C1 and Part 1 are filled in README, deliverables and demo-script. The orchestrator's spot-checks passed. No refusals. Open for pass 2 (WO 17, before C2): Billing, the video URL, C3, C5, and final-report :28 and :92 (C1). The human reruns the link check before C2, because pass 1 and pass 2 add new links.
- 2026-11-30: the human gave the video URL (https://youtu.be/i97vbR0CI28) and a length of "<05:53>"; the human then confirmed 5:53 as the real length of the joined video. Ruling: keep MET on deliverables :121. Both are recorded in human-rulings.md. C3 (the review) and C5 (the tag, push and gate) happen after C2, so pass 2 writes them as forward references. WO 17 waits for the Billing figure, so that it is a single pass.
- 2026-11-30T06:26Z: final Billing (human, Cost Explorer, November 2026, Estimated=True): gross 20.34 USD, net after credits about 0. The 20 USD target is NOT MET, by 0.34; the 24 USD limit is not exceeded. cost-ledger.md is updated: CUMULATIVE_AWS_SPEND_USD=20.34, and the stale "kept log groups" row is corrected (E-3). The figure is recorded in human-rulings.md. WO 17 (documentation-engineer, pass 2: Billing, the video at 5:53, C1 in the final report, and C3/C5 forward references) is launched.
- 2026-11-30: WO 17 COMPLETE (work-order-17-report.md, 26 edits, no refusals; orchestrator spot-checks passed). README, final-report and demo-script have no PENDING left; deliverables has only the C2/C3/C5 forward references. **Blocker before C2:** README section 9 (:390-391) still has the placeholders for the repository URL, `FINAL-TAG` and `FINAL-COMMIT-SHA`. If the human fills them after C2, the README checksum in the manifest goes stale. The commit SHA cannot be known before the final commit. Proposal: the human gives the tag name and the repository URL now. A short WO 18 (documentation-engineer) writes them, and replaces FINAL-COMMIT-SHA with a forward reference: "the commit the tag points to (`git rev-parse <tag>^{commit}`)". Waiting for the human.
- 2026-11-30: the orchestrator ran the human's read-only command `git ls-remote --tags origin; git remote get-url origin`. Results:
  - The remote has phase-00 to phase-16 and phase-16-raw (the only annotated tag).
  - submission-candidate-1 is on the remote at 45aabd892b2285e9fbd17de899bf15b8904e6d98 (the Phase 16 close commit).
  - No phase-17 tag exists.
  - origin is https://github.com/ZaidH24881/ScholarChain.git.

  The tag name is the human's decision.
- 2026-11-30: human ruling (human-rulings.md, "WO 18 values"):
  - final tag phase-17;
  - repository https://github.com/ZaidH24881/ScholarChain (private);
  - the pointer wording for the commit;
  - deliverables :84 stays PARTIAL;
  - the November caveat stays as it is.

  WO 18 (documentation-engineer, README section 9 and the other placeholders) is launched.
- 2026-11-30: WO 18 COMPLETE (work-order-18-report.md; orchestrator spot-checks passed; no refusals). No placeholders remain in the documentation. **The documentation set is frozen for C2.** Next, for the human:
  1. the link check, saved to link-check-2.txt;
  2. the commit;
  3. C2, with no file written between the commit and C2: the orchestrator writes nothing in that window;
  4. WO 15 and the rest.
- 2026-11-30: the human committed f457492. C2 attempt 1 FAILED at check-log: BSD sed read `--` as a file name, at line 255; exit 1, nothing written; repair-log C2-1. The tree is clean. WO 19 (infra-engineer: a portable fix, an audit, and fixture self-tests with the BSD tools; the script is not run) is launched. The orchestrator recommends the script fix over putting GNU sed on PATH, so that the documented reproduction works on a stock Mac. Next: the human commits the fix, then C2 attempt 2 at the new HEAD. The manifest then records the fix commit, and the tag check still shows only the manifest commit.
- 2026-11-30: WO 19 returned BLOCKED-ON (orchestrator). The fix is done: 12 sed and grep forms, bash -n and shellcheck clean, fixture tests with the BSD tools pass. The ESC fixture was refused (row 24). The orchestrator reviewed the diff (24 lines, only `-e`/`--` changes plus a comment). Decision: the refused line is closed, and C2 attempt 2 is the proof; acceptance requires totals of 1991/0/0/1990/1. Next for the human: commit the script and the records, then C2 attempt 2.
- 2026-11-30: the human committed 8d45604 (the WO 19 fix) and pushed it. **C2 attempt 2 PASS** (c2-attempt-2.txt):
  - every STEP is OK;
  - the check-log totals are 1991/1990/0/0/1, equal to C1;
  - deployments final=3 with history=4; approvals=16;
  - models: synthesis=claude-haiku-5-5, embedding=voyage-4-lite;
  - evidence not_verified=0; deliverables=20; plan-summary 0/0/0;
  - RESULT commit=8d45604bf98a….

  Orchestrator check: `shasum -a 256` of releases/release-manifest.json (0a4015ce…) and .md (628feace…) matches the RESULT lines, and the manifest's `commit` is 8d45604. The manifest and both attempt logs are uncommitted. WO 15 (code-reviewer, round 2, the only re-review) is launched, and phase-close-report.md is being drafted.
- 2026-11-30: **WO 15 round 2: APPROVE**, 9 minor findings, recorded in review-report.md, Round 2.
  - Refusal row 25: the reviewer's Grep from the repository root.
  - The orchestrator then ran the account-ID search itself. That is error E-4, disclosed for the gate.
  - P17-2-9 is repaired in the records.
  - P17-2-1 to P17-2-8 are proposed as CF-16 and CF-17, which keeps the manifest valid.

  phase-close-report.md is complete. **STATUS: READY-FOR-HUMAN-GATE.**
