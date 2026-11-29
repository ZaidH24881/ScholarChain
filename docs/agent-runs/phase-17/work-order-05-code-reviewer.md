# Work order 05 (code-reviewer): final review, round 1 (P17-R7)

Rules: docs/agent-runs/phase-17/common-rules.md. Read-only. Estimate 1.5 h. This is the one final review. Round 1 covers the documentation set and the release-manifest script now. The re-review (P17-R7, once) also covers the generated releases/release-manifest.json and .md, the live-session outputs, and any repair.

## Scope
- README.md, docs/deliverables.md, docs/api.md, docs/runbook.md, docs/demo-script.md, docs/versions.md (work order 01).
- docs/architecture.md, docs/data-lineage.md, docs/threat-model.md, docs/service-limits.md, docs/evaluation.md, reports/final-report.md (work order 02).
- scripts/release-manifest.sh (work order 03): correctness, strict mode, the CLAUDECODE refusal, no AWS or network calls, determinism, the exit codes, whether every P17-R6 field is covered, and whether it reads only committed files.
- The human sheets docs/agent-runs/phase-17/live-session-sheet.md and local-replay-sheet.md: whether the commands match the scripts' usage, whether they stay within budget (6 queries), whether any command could mutate AWS other than the intended Neptune start and stop and the teardown, and whether any step could expose the API key.
- Reports of work orders 01 to 04 and refusals.md, for context only.

## Check
1. **Claims against sources (P17-R3).** For every number, status, SHA, run ID, and count, confirm that the cited file exists and holds that value. Cover at least: every headline number in README, deliverables.md, evaluation.md, and final-report.md, and every MET status in deliverables.md. Any claim without a source, or with a mismatched source, is a finding.
2. **Honest statuses.** deliverables.md statuses against the evidence: no MET that should be PARTIAL or PENDING. The not-run and deviation items in common-rules.md must be stated plainly everywhere they apply.
3. **Requirement coverage.** Every item of docs/spec/grading-requirements.md and submission-requirements.md appears in deliverables.md. The README has the agent catalog (18 rows; check each row's owned paths and tools against docs/agents.md and the role file's `tools:` line) and the "Reproducing the agentic workflow" subsection with the 11 steps and a bounded exercise. The final report has all 24 required sections.
4. **Consistency.** The same fact gives the same value across documents (costs, counts, run IDs, routes, header names, commands). README commands equal docs/reproduce.md and the script usage. The api.md routes match modules/services.
5. **Safety.** No secrets, account-specific credentials, or API keys. The account ID appears only where the records already have it. The only identity given is the one in P17-R1. Nothing that would mislead a grader about what ran on AWS versus locally.
6. **Ownership.** No changes outside each work order's files; docs/agents.md and the constitutional files are unchanged (compare with HEAD 45aabd8).
7. **Relative links.** As part of the claim checks, report any cited repository path that does not exist.

## Return
APPROVE or REQUEST_CHANGES. List verified findings only, each with a severity (blocker, major, minor), the file and line, the evidence, and the owning agent. Then list what you could not verify.
