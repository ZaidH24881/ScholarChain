# Work order 15: code-reviewer, round 2 (the only re-review, P17-R7)

Owner: code-reviewer. This review is read-only: Read, Grep and Glob only. Return the verdict and findings to the orchestrator, who records them in review-report.md, Round 2. A REQUEST_CHANGES verdict goes to the human gate as an open item. There is no round 3, and no repair runs before the gate.

**Context.** The documentation set is frozen. The release manifest was generated at commit 8d45604bf98a54a244a7448f186d3aa63d4d4a18. It records checksums of README.md, docs/*.md and reports/final-report.md, so any change to those files would make the manifest stale. Your findings feed the human gate; they are not to be repaired before it.

## Scope
1. **The release manifest.** releases/release-manifest.json and releases/release-manifest.md, both uncommitted.
   - C2 log: docs/agent-runs/phase-17/c2-attempt-2.txt (PASS).
   - Recorded checksums: json 0a4015cea10d32929d1ab7a7889b735ef875a6fc7e14330c963686ca015c5d22; md 628feacec6f8f273eea4cfd82e60e553d347fca88132ad15ac0f4a56e5a3e220. The orchestrator recomputed both and they match.
   - Check that:
     - each value is traceable to the committed source the script names;
     - the check-log totals match c1-clean-check.txt;
     - the deployment 03 values match releases/deployments/dev-20261124T095237Z-8ba39db96a7c.json;
     - the model IDs match infra/terraform/variables.tf and modules/rag/src/main/resources/scholarchain-rag.conf. Read these two files by name only. Do not Grep or Glob over infra/terraform.
     - no secret, credential or private value appears. An account ID that is already in the committed release records is not new, but say whether the manifest repeats it.
   - Known quirk, to judge: Markdown prompt version fields may begin with `** ` (work-order-19-report.md, residual risk 2).
2. **scripts/release-manifest.sh.** The whole script, including the WO 19 change: every sed and grep pattern now uses `-e`, and `--` comes only before the file operand. Look for correctness, portability, secret handling, and the honesty of its header (human-only; the CLAUDECODE refusal). Background: C2 attempt 1 failed (c2-attempt-1.txt; repair-log.md row C2-1).
3. **Round-1 findings.** Re-verify each P17-1-* finding in review-report.md, Round 1, and its repair in repair-log.md, against the current files.
4. **The documentation changed since round 1.** README.md, docs/deliverables.md, reports/final-report.md, docs/runbook.md, docs/demo-script.md and docs/reproduce.md. The changes come from WO 08 to WO 18; their reports are work-order-08 … 18-report.md where saved, and the work orders where not.
   - Check every new number against its cited file and line.
   - Check the honesty of MET, PARTIAL and NOT MET. In particular: cost (20 USD target NOT MET by 0.34; the final Billing figure is a human statement), Q6/Q7 (archived evidence, not re-executed), the log-group loss (T-3, E-3), the teardown verify FAIL accepted by the human (T-2), and A5 PARTIAL.
   - Check the C1 and Part 1 claims, and the video (5:53 against the planned 14:15).
   - Check that the forward references (C2, C3, C5) are honest at the release-candidate commit.
   - Named open nit: README section 4, row 8 says "A3 PASS" inside a scripts/check.sh row, but A3 ran Terraform directly (replay-terraform.txt).
5. **Ownership and process.**
   - Confirm that no agent wrote outside its territory: git status and the WO reports show only owned files.
   - Check refusals.md rows 19 to 24 and the borderline rows 13, 20 and 22 for anything the gate must know beyond what is recorded.
   - Do not judge the borderline rows; the human does that.

## Out of scope
Production code (none changed in Phase 17), Terraform, and the constitution.

## Output
- **Verdict:** APPROVE or REQUEST_CHANGES.
- **Findings**, each with:
  - an ID (P17-2-n);
  - severity (major or minor);
  - file:line;
  - the defect, with its evidence;
  - the owning agent;
  - whether it can wait until after the release. A change to a hashed document would make the manifest stale; say so where it applies.
- A table of the round-1 findings with their current status.
- Verified claims: list the important claims you checked and found correct.
- Unverified items.
