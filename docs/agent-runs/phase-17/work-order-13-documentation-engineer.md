# Work order 13 (documentation-engineer): local replays, link check, B2, log-group correction and human statements

Rules: docs/agent-runs/phase-17/common-rules.md. Every number comes from a recorded file and is linked. Not-run and deviation items are stated plainly. No sbt or docker. **No link checks:** the human's link check is the record. No script runs. Report under 150 lines. Estimate 40 min. Do not edit docs/agent-runs/**, docs/agents.md or any file you do not own. Refusals end that line of work (control rule 12). Keep rg patterns plain: `rg -F -n <word> <path>`, with no parentheses, pipes, backticks, backslashes or `$` in the pattern.

Sources, all under docs/agent-runs/phase-17/; read them with Read:
- gate-draft.md, sections 2 and 3b (an orchestrator summary; cite the primary files, not the draft);
- replay-a1-fmt.txt, replay-a1-check.txt, replay-a2-validate.txt, replay-a2-probes.txt, replay-terraform.txt, replay-a4-pipeline-dryrun.txt, replay-a5-derive.txt, replay-a5b-derive.txt (replay-a5-diff.txt only as needed), cleanup-dryrun.txt, replay-a7-visibility.txt, replay-a8-jq.txt;
- link-check.txt;
- post-teardown-inventory.txt;
- log-group-decision.md, "Outcome";
- repair-log.md rows T-2, T-3, the T-2 confirmation and A5;
- work-order-12-report.md;
- human-rulings.md: Q7 and the sentence after it; "Human statements on the live session"; the B2 report.

Edits to README.md, docs/deliverables.md, reports/final-report.md, docs/runbook.md, docs/demo-script.md and any other file you own that states these items:

1. **Bounded-rerun gate sentence (Q7 = b).** Replace every statement of it with exactly the sentence after "Q7 (human, 2026-11-29): (b)." in human-rulings.md, which ends "plus the Phase 17 dry run (steps 00 to 06 OK, then refused by the budget guard, exit 4)." Find each place with `rg -F -n "NOT RE-EXECUTED"`.

2. **Local replays (A1 to A8).** Fill the PENDING items that these files answer:
   - A1 PASS: fmt_exit=0, no source change; check_exit=0, 1991 tests, 1990 passed, 0 failed, 1 skipped. Take the counts from the file.
   - A2 PASS, A3 PASS.
   - A4: steps 00 to 06 OK, then refused by the budget guard, exit 4 (quote the line).
   - A5: PARTIAL (NOT IDENTICAL), with the two causes (WO 12 report). A5b: no emr*.csv changed. The committed results were restored. Also state that the Experiment A inputs are not in Git, so a fresh clone cannot regenerate the Experiment A tables (summary.md:450).
   - A6 exit=0; A7 PRIVATE; A8 `true`.
   - The demo step 1.1 (A7), 1.4 (A2) and 1.11 (A4) references now point at the real files.

3. **Link check.** Fill the link-check items: link-check.txt, 20 files, 741 relative links checked, 0 missing; http, mailto, anchors and fenced code skipped. Quote the RESULT line.

4. **B2 and teardown verify.** Replace "by-ID confirmation PENDING (B2)" wherever it appears. Use the post-teardown inventory and the T-2 confirmation row: everything empty at 2026-11-29T10:04:30Z; the verify FAIL accepted by the human as stale Tagging-API entries; the two endpoints covered by the full listing, not checked by ID.

5. **Log groups (correction).** Everywhere the docs say the log groups were or are kept until retention (README teardown rows, deliverables, final report section 26, runbook 7.1 and 7.2, demo script "After the recording"), replace that with the facts from log-group-decision.md "Outcome" and repair-log T-3: the four Terraform-managed log groups were deleted by terraform destroy (teardown-2.txt:11211-11412); `--keep-log-groups` had no effect (:11458); the log data are lost and no export was made.
   - In runbook 7.2, add this as a third known issue (CF-15, owner infra-engineer). Its operational meaning: to keep log groups, an export has to be made before teardown.
   - Do not suggest commands the scripts do not have.

6. **Human statements on the live session** (cite as "human statement, 2026-11-29"):
   - No paid demo take: 2 of 6 paid queries in total.
   - Demo step 2.8 was recorded: the live CloudWatch dashboard for 2026-11-24 05:30Z to 06:45Z, the experiment D window (archived metrics, not new load); graph service 1, 2, 3, 2, 1 tasks; CPU crossed the 50% target; the reader-latency panel had no data.
   - Step 2.3: 8 claims, c1 and c7 VERIFIED, 6 UNSUPPORTED.
   - Fill deliverables :53, :116 and :126 and the matching items.

7. **Runbook line citation.** runbook.md:120-121 cites line 11540 for `exit=1`. Make it "lines 11540-11541".

8. **CF-14.** In docs/reproduce.md:2775, replace the `--emr-hadoop <dir> --emr-spark <dir>` placeholders with the command from experiments/results/summary.md:450. Add one sentence: with the p16 directories present, the result is not IDENTICAL (runs.csv, missing.csv and tables.md differ by the p16 rows), and the inputs exist only on the project owner's machine.

Leave PENDING only what depends on C1, C2, C3, C5, demo Part 1, the video URL or the final Billing figure.

Report: each edit with file and line; the remaining PENDING list with file and line; and the output of these four commands after the edits:
- `rg -F -n "PENDING" README.md docs/deliverables.md reports/final-report.md`
- `rg -F -n "retention" README.md docs reports`
- `rg -F -n "B2" README.md docs reports`
- `rg -F -n "NOT RE-EXECUTED" README.md docs reports`
