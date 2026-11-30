# Work order 16: documentation-engineer, C1 and demo Part 1 results (pass 1 of 2)

Owner: documentation-engineer. You may edit only files you own: README.md, docs/** except docs/agents.md, docs/agent-runs/**, docs/incidents/** and docs/spec/**, and reports/**.

## Rules
- Use Read and Edit only.
- For search, use plain `rg -F -n "literal" path` on literal paths. No pattern may contain backticks, `$`, `(`, `)`, `<`, `>`, `|` or `\`. No loops, no pipes, no inline python.
- No link checks, no sbt, no docker, no scripts, no AWS, no git.
- After any refusal, stop that line of work and report it verbatim. Do not retry it in another form.
- Invent nothing. Every number must come from the cited file.

## Facts

### C1 (human-run; read-only interpretation in work-order-14-report.md, verdict C1 PASS)
Source: docs/agent-runs/phase-17/c1-clean-check.txt.
- A fresh clone from origin at 9ad911a4f8228ec136464116b5da700550c57aa9, porcelain count 0 (lines 1-3), Temurin 17.0.21 (lines 4-6).
- `sbt clean check`: every alias step succeeded (:19-:77).
- The nine `Passed: Total` lines (:426, :427, :428, :432, :439, :1225-:1228) sum to 1991 total, 1990 passed, 0 failed, 0 errors and 1 skipped (LocalRuntimeProbeSuite, :115-117). This is identical to A1.
- Marker written at :1229, final `[success]` at :1230 (385 s), `c1_exit=0` at :1231.
- Started 2026-11-30T02:28:43Z.

### Demo Part 1 (human statements, docs/agent-runs/phase-17/human-rulings.md, section "Human statements on C1 and demo Part 1")
Part 1 is recorded. Align docs/demo-script.md with what was actually shown:
- **1.7** showed docs/agent-runs/phase-17/c1-clean-check.txt (head -3, plus the `Passed: Total`, `[success]` and `c1_exit` lines). Narration: "A fresh clone of commit 9ad911a passes sbt clean check: 1,991 tests, none failed; this is tonight's C1 log." Remove the archived-log fallback from this row, or mark it as the fallback that was not used.
- **1.9 and 1.10** showed jq summaries:
  - hadoop-002: job_history j01-j07, all SUCCEEDED;
  - hadoop-001: cluster_state TERMINATED_WITH_ERRORS, status failed;
  - spark-001: build and durations_ms.

  Check each field name against releases/pipeline-runs/dev-exp-a-hadoop-002.json, dev-exp-a-hadoop-001.json and dev-exp-a-spark-001.json. Read those files; do not run jq. If a field is not present under that name, report it and do not write it.
- **1.13** narration: "...the live dashboard follows in Part 2, recorded before the environment was torn down on 2026-11-29". Keep the existing start of the sentence, and replace the "no longer exists" clause with this text.
- The final video is Part 1 followed by Part 2. Its URL and length are NOT RECORDED yet: leave the video-URL item PENDING.

## Edits
1. **C1 items.** Fill every C1 PENDING item that work-order-13-report.md lists:
   - README :117;
   - deliverables :19, :110, :121 and :190, and the C1 half of :55;
   - any other C1 mention you find with `rg -F -n "C1"` on the owned files.

   Cite c1-clean-check.txt with line numbers.
2. **Part 1 items.** Fill the Part 1 PENDING items: deliverables :55 (the Part 1 half), :103, :104, :116 and :126; then the demo-script rows above.
3. **Leave PENDING** the Billing items (README :399; deliverables :35, :84 and :179; final-report :30 and :116), the video URL (deliverables :138), C3 (:54, :195) and C5 (:132, :133, :137, :157, :158). Pass 2 fills them on Monday.
4. **C2** (deliverables :197; the release manifest).
   - Do NOT write a checksum, a commit or a result. The manifest is generated after this pass, and it hashes README.md, docs/*.md and reports/final-report.md.
   - Rewrite the item as: "releases/release-manifest.json and .md, written by the human-run scripts/release-manifest.sh at the release-candidate commit; the final tag is one commit later (README section 9)". Mark it PENDING (C2).
   - CORRECTION (orchestrator, after launch): pass 2 (Billing, video URL, C3/C5) runs on Monday BEFORE C2. After C2, no file that the manifest hashes may change. In pass 2, any item that can only be known after the manifest, the tag or the submission is written as a forward reference, never as a result. This does not change your edits in this pass.
5. If you find a line where the line numbers above have shifted, use the current line, and say so in your report.

## Report
- STATUS.
- Every edit as file:line, with old and new text in short form.
- The remaining PENDING list, from a final `rg -F -n "PENDING"` on README.md, docs/deliverables.md, reports/final-report.md and docs/demo-script.md.
- Unverified items.
- COMMANDS RUN.
- REFUSALS.
