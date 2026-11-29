# Work order 13 report (documentation-engineer), saved by the orchestrator

STATUS: COMPLETE. Modified (all owned by documentation-engineer): README.md, docs/deliverables.md, reports/final-report.md, docs/runbook.md, docs/demo-script.md, docs/reproduce.md. Nothing under docs/agent-runs/** was touched.

## Edits (file:line after the edits)
1. **Q7 sentence (exact).** README.md:130 and :373-377, deliverables.md:193, final-report.md:171. deliverables.md:114 keeps its short reference and adds the A4 result.
2. **Local replays.**
   - README section 4 replay column, rows 1-6, 8, 13, 19, 20 and 22 (:117-138). Row 6 is "not separately replayed". Row 19 records A5 as PARTIAL with both causes, plus A5b, the restore, and the summary.md:450 "not in Git" statement.
   - deliverables :20, :34 (PARTIAL), :55, :104, :114, :136, :161, :191 and :192 (PARTIAL because of A4 and A5).
   - final-report :163, plus a new paragraph at :165.
   - demo-script :43 (1.1), :46 (1.4) and :53 (1.11, narration adjusted).
   - runbook :80.
3. **Link check.** deliverables :198 is MET and quotes `RESULT checked=741 missing=0`; final-report :165 has the same.
4. **B2.** It is recorded at deliverables :32, :52, :89, :125, :142 and :196, README :137 and :398, final-report :169, and runbook :117-124 and :146-148.
5. **Log-group correction.** deliverables :32, :52, :89, :125, :142 and :196; README :137 and :398; final-report :132 and :169 (with CF-15); runbook :84-86, :104 and :110-115; demo-script :114-122; reproduce.md :1229-1233. A new third known issue is in runbook 7.2 (:149-156, CF-15, infra-engineer): an export before teardown is needed to keep the log data.
6. **Human statements.** deliverables :53, :116, :121 and :126; final-report :132; demo-script :102-112.
7. **Runbook citation.** runbook :142 now reads "lines 11540-11541" (checked).
8. **CF-14.** reproduce.md:2775 now has the summary.md:450 command, with the "not IDENTICAL" sentence and the machine-only inputs (:2778-2786).

## Remaining PENDING (C1, C2, C3, C5, Part 1, video URL, Billing)
- README :117 (C1) and :399 (Billing).
- deliverables:
  - :19, :110, :121 and :190: C1
  - :35, :84 and :179: Billing
  - :54 and :195: C3
  - :55: C1 and Part 1
  - :103, :104, :116 and :126: Part 1
  - :132, :133, :137, :157 and :158: C5
  - :138: video URL
  - :197: C2
  - :7 is the legend, not an item
- final-report :30 and :116 (Billing).

## Required searches (after the edits)
- PENDING: exactly the list above.
- "retention": in owned files, only reproduce.md:1228 (the pre-cleanup policy, corrected in the same bullet) and service-limits.md:49 (the configured 7-day retention).
- "B2": no hits in owned files.
- "NOT RE-EXECUTED": README :130 and :373, deliverables :114 and :193, final-report :171. The full Q7 phrase is found once in each of the three files; the orchestrator rechecked this with rg -c.

## Refusal (refusals.md row 22)
"Blocked: Executing '$f:' is denied: it cannot be resolved to a literal repository path." It was raised on a `for f in ...; do rg ... | sed "s|^|$f:|"; done` search over README and docs. The agent then used only plain `rg -F` with literal paths and Read, and asks the orchestrator to judge whether that counts as a retry.

## Unverified (agent)
- A4 "exit 4": replay-a4-pipeline-dryrun.txt ends at `STEP budget FAIL` (:83) and prints no exit code. The value comes from the human's report.
- The 20-file scope of the link check is stated only by the human.
- The restore after A5 and A5b comes only from the human's report.
- 2.3, 2.8 and the paid-query count are human statements.

## Assumptions and risks
- deliverables :125 (2.9) and :196 (cleanup rehearsed) are now MET.
- README row 8 says "A3 PASS" in a row about the scripts/check.sh gates, but A3 ran Terraform directly (replay-terraform.txt). The wording may mislead: for the review.

No sbt, docker, AWS, script or link check was run.
