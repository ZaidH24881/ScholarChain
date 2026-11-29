# Work order 07 (documentation-engineer): repairs from review round 1

Rules: docs/agent-runs/phase-17/common-rules.md. Estimate 45 min. Findings: docs/agent-runs/phase-17/review-report.md, round 1. Edit only the files named here. No link-check loop (refusals.md row 14 stays as it is).

1. **P17-1-2 (major), docs/deliverables.md.** Replace every `PENDING WO 02 review` and "were not read" with the real mapping: each final-report section row gets its file and section (reports/final-report.md §n), plus the evidence and the status. Use "design decisions…" → final-report.md and architecture.md section 5. "Link to the final report" → README section 9 and reports/final-report.md. Read final-report.md to do this. Statuses must follow what the section actually contains: if a section exists but cites NOT RECORDED items, mark it PARTIAL with the reason.
2. **P17-1-4.** The ER gold-set row is wrong. Use experiments/results/evaluation.md:23: 282 queue rows, 193 labelled, 175 decided, against the approved minimum of 170 (instructor-approvals.md:10). Set the status from that, and keep the test split n = 85 if it is sourced. Make it agree with final-report.md:22 and docs/evaluation.md:16.
3. **P17-1-5.** In the README catalog, give the factory-engineer row's report fields from .claude/agents/factory-engineer.md:89-99. Correct README:231 so that it says the factory-engineer contract does not start with STATUS/OWNER. Re-judge the catalog status in deliverables.md:152.
4. **P17-1-6.** Use one cost basis everywhere: "about 14.7 USD AWS estimated to 2026-11-26T02:40Z (docs/agent-runs/phase-17/cost-ledger.md), final figure after teardown", in deliverables.md:171 and anywhere else it appears.
5. **P17-1-8.** Align docs/demo-script.md with live-session-sheet.md L9, as repaired: the default on camera is a free replay of L4 with the same Idempotency-Key, and a new-key take is optional and paid (at most 3 of 6 queries in total). Read the sheet.
6. **P17-1-9.** Remove the account ID from docs/threat-model.md:3 and docs/service-limits.md:5. Write "the project account (see the deployment records)".
7. **P17-1-10.** Make the README dry-run row equal docs/reproduce.md step 9, or state both forms, saying which file each reads and that both are valid. Keep local-replay-sheet A4's command in mind: it uses the example file. Tell me which you chose, so that I can align A4.
8. **Reviewer risk note.** In README section 9, add that releases/release-manifest.json records the release-candidate commit, so the final tag (which adds the manifest) is one commit later. Give how to check it: `git log --oneline <commit>..<tag>` shows only the manifest commit.

Report: every edit with its file and line, and anything you could not source.
