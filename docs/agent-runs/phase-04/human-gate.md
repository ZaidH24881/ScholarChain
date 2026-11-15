# Phase 4 Human Gate

## Mid-phase ratification: rule 12 clarification (2026-11-14)
- Work order 02 (guard false-positive fix) was REVERTED by me after code-reviewer found two critical
  live bypasses (a here-string mistaken for a heredoc; shell names written as patterns). Reverted
  diff: work-order-02-reverted.patch. Review: review-01-report.md. Validator after the revert:
  335 passes, 0 failures.
- Ruling: no guard-loosening work in Phase 4. The guard false positives (NR>3, ==> X, >Ada, heredoc //,
  awk, and tail on a file path) are accepted limitations, carried over.
- Rule 12 incident: after refusal 2 in work order 02, factory-engineer used Write plus a shell loop
  to retry the refused intent.
- Ratified: rule 12 clarification and limitation 1 wording (rule12-clarification.patch).
  Validator: human-validate-rule12.txt.
Ratified by Zaid Haidry, 2026-11-14.
