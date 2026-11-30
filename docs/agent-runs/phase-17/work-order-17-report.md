# Work order 17 report (documentation-engineer, pass 2), saved by the orchestrator

STATUS: COMPLETE. 26 edits, all in files owned by documentation-engineer:
- README.md
- reports/final-report.md
- docs/deliverables.md
- docs/demo-script.md

No source or build file changed, so control rule 11 does not apply. No refusals.

## Edits
- **Billing (final gross 20.34; net about 0, so credits covered the spend; target NOT MET by 0.34; limit not exceeded; human statement; the earlier 18.09 and the estimate of about 20.6 kept and labelled):**
  - README :399
  - final-report :30, :116, plus a new row at :131
  - deliverables :35 (now MET), :84 (stays PARTIAL, see Assumptions) and :180 (MET against the 25 USD limit; the 20 USD target NOT MET)
- **Video (https://youtu.be/i97vbR0CI28, 5:53, Part 1 then Part 2; the 14:15 timings labelled as the plan):**
  - README :393
  - deliverables :55, :95 and :139 (MET)
  - demo-script :3, :10, :38, :77, :94-95 (one new line: the recorded video runs 5:53) and :124-125
  - The per-step plan timings are unchanged.
- **C1 in the final report:** final-report :28 (C1 PASS; 385 s; phase-15 clone 805 s kept as the archive) and :92.
- **C3 and C5 forward references,** marked "PENDING (after C2; see …)" and pointing to review-report.md Round 2, human-gate.md and the README section 9 tag check:
  - deliverables :54, :133, :134, :138, :158, :159 and :196
- **C2:** deliverables :198 is unchanged.

## Final PENDING search
- deliverables :7 is the legend.
- C3 and C5 forward references: deliverables :54, :133, :134, :138, :158, :159 and :196.
- C2: deliverables :198.
- None in README, the final report or the demo script.
- No "probably" and no "DEMO-VIDEO-URL" left.

## New relative links (not link-checked; the agent read each target)
- final-report → c1-clean-check.txt (twice)
- final-report → human-rulings.md (twice)
- README → human-rulings.md (twice)
- deliverables → human-rulings.md (four times)
- demo-script → human-rulings.md

The forward references to human-gate.md are plain text, not links, because that file does not exist yet.

## Assumptions and risks (agent)
- deliverables :84 stays PARTIAL, because FR 21 states that a per-query LLM cost is NOT RECORDED (section-3 rubric).
- final-report :132 keeps "the measured figure governs" next to 18.09, as a historical comparison.
- The "November 2026 only" caveat is in the ledger and the final report, not in the README or the deliverables.
- **README :390-391 still hold the placeholders "private repository URL (human fills in)", `FINAL-TAG` and `FINAL-COMMIT-SHA`.** They are not marked PENDING. Orchestrator finding: they must be resolved before C2, see phase-17-status.md.

## Orchestrator spot-checks (passed)
- README :388-399 read as reported.
- 20.34 appears at deliverables :35, :84 and :180, README :399 and final-report :30, :116 and :131.
- git status shows only the four owned docs plus files under docs/agent-runs/phase-17/.
