# Work order 17: documentation-engineer, final Billing, video, C1 in the final report, C3/C5 forward references (pass 2 of 2)

Owner: documentation-engineer. Edit only files you own: README.md, reports/**, and docs/** except docs/agents.md, docs/agent-runs/**, docs/incidents/** and docs/spec/**.

## Rules
- Use Read and Edit. For search, use only plain `rg -F -n "literal" path` on literal paths.
- No pattern may contain backticks, `$`, `(`, `)`, `<`, `>`, `|` or `\`.
- No loops, pipes, inline python, link checks, sbt, scripts, AWS or git.
- After any refusal, stop that line of work and report it verbatim. Do not retry it in another form.
- Invent nothing.

**This is the last change before the release manifest (C2).** The manifest hashes README.md, docs/*.md and reports/final-report.md, and no hashed file may change after it. So write nothing that can only be known later (the manifest checksums, the review verdict, the tag, the push, the gate). Write those as forward references.

## Facts

### Billing
Sources:
- docs/agent-runs/phase-17/cost-ledger.md, lines 3-13 and the "Final Billing" row;
- docs/agent-runs/phase-17/human-rulings.md, "Final Billing", which is a human statement; the Cost Explorer output is not in the repository.

The facts:
- The read was taken 2026-11-30 00:26 CST (06:26Z), about 24 h after teardown, with the Cost Explorer CLI, for November 2026, Estimated=True.
- Gross usage (UnblendedCost, excluding record types Credit and Refund) is **20.34 USD** (20.3405216903).
- Net after credits is -0.0000001932 USD, so credits covered the spend.
- The **20 USD target is NOT MET, by 0.34 USD**. The **24 USD limit is not exceeded.**
- The earlier figure was 18.09 (2026-11-28T14:11Z). The estimate at teardown was about 20.6.
- AWS still flags the figure Estimated, so the invoice may differ slightly.
- Phase 17 paid queries: 2 of 6.

Where the Billing items are PENDING:
- README :399;
- final-report :30 and :116;
- deliverables :35, :84 and :179.

Also replace any statement that presents "about 20.6" or "probably not met" as the final figure. Keep 20.6 only where the text says it is the estimate.

### Video
Sources:
- the human statement and confirmation in human-rulings.md, "Human statements on C1 and demo Part 1".

The facts:
- URL https://youtu.be/i97vbR0CI28.
- The real length of the final joined video (Part 1, then Part 2) is **5:53**.

Where to fill it:
- deliverables :138, and the note in :55;
- demo-script :121-125;
- the README, if the README has a video or submission item; check with `rg -F -n "video"`.

Wherever the planned timings (14:15 total, Part 1 about 10:00, Part 2 about 4:15, the 12-15 min target, and the per-step start times) are quoted, label them as the plan, and state the actual 5:53 next to them.
- Do not change the per-step plan timings in demo-script.md. Add one line saying the recorded video runs 5:53 in total.
- No length limit exists in the specs; human-rulings.md says so (line 80, "Demo length").

### C1 in the final report
final-report.md :28 and :92 still cite only the phase-15 clean clone (805 s). Add C1 there, in the same form as README :117:
- C1 PASS (docs/agent-runs/phase-17/c1-clean-check.txt);
- the fresh clone of 9ad911a4f8228ec136464116b5da700550c57aa9;
- 1991 total, 1990 passed, 0 failed, 1 skipped;
- 385 s, c1_exit=0;
- lines 2-3, 426-439, 1225-1231.

### C3 (round-2 review) and C5 (tag, push, gate) forward references
Items: deliverables :54, :195, :132, :133, :137, :157 and :158. Read each one.
- Rewrite each one so it names where the result will be:
  - the round-2 review: docs/agent-runs/phase-17/review-report.md, Round 2;
  - the human gate: docs/agent-runs/phase-17/human-gate.md;
  - the tag check: README section 9, `git log --oneline` from the manifest commit to the tag.
- Mark each one "PENDING (after C2; see …)". That is the honest state at the release-candidate commit.
- Do not write a verdict, a tag name or a date.

## Report
- STATUS.
- Every edit, as file:line, old text and new text (short).
- The final `rg -F -n "PENDING"` on README.md, docs/deliverables.md, reports/final-report.md and docs/demo-script.md. Expected: only C2, C3 and C5 forward references and the legend.
- A list of every new relative link you added, with its target, which you have read.
- Unverified items.
- COMMANDS RUN and REFUSALS.
