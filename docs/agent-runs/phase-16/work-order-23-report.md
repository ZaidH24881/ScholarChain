# Work order 23 report (code-reviewer, condensed by the orchestrator)

VERDICT: REQUEST_CHANGES (no critical, no major; no wrong table value found). Must-fix, all minor, text of docs/evaluation-draft.md:
1. :119 and :734: cite (`P16/review-report.md`, "Draft review, round 1").
2. :630: replace with "`LOG/factory.txt` names two rows that stand for several refusals (p03-VI-08b for 5, p04-VI-01 for 3); `experiments/p16-factory/derived/README.md` names ten examples, among them p03-VI-01, a true row. Each was counted as 1."
3. :670: "session git status" is no record of commit order; use the recorded inference or drop the order: "The tag is 291b43a; the Phase 16 commits ... were not checked in a clone."
Nice: 4. :369 add "its denominator excludes RANK values (see Measured)". 5. :565 cite `LOG/factory-vi-selftest.txt` for PASS. 6. none.

Checked without finding: 18b repairs, violations and spot-check CSVs against the text, G1 to G5, rulings 4 and 12 to 14, 27 refusal rows, structure of the seven groups, ER by path and calibration, graph identity and suites, perf cost and status, checks.csv hand counts, deploy digests. The reviewer says a line check suffices after the edits as worded.
Not checked: first-pass, severity and coverage rows one by one, perf-levels intervals, most sha256 pins, clean-clone logs, every cited path.
