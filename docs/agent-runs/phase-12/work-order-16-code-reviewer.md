# Phase 12, work order 16: round 3 re-review (fresh context) of the round 2 repairs

Owner: `code-reviewer` (read-only)
Issued by: orchestrator, 2026-11-20. Authority: `prompt.md` (Gate, P12-R10), `human-rulings.md` (consolidated), `review-report.md` (rounds 1 and 2).

## Evidence
- Plan-02 remains the final plan. No file under `infra/terraform` changed after it: the last edit was 19:13:13 CST and plan-02 ran at 20:12:23 CST. Rounds 2 and 3 touched only `scripts/` comments and README (WO 15) and constitutional files (WO 14).
- The round 2 review already verified plan-02 and the human's items (a) to (d) (`review-report.md`, Round 2).
- Orchestrator re-verification after WO 14 and WO 15:
  - `validate-agent-files.sh`: rc 0, 334 hook tests, 528 shell-level passes, 0 failures.
  - `bash -n` and `shellcheck -x` on all scripts: clean.
  - `terraform fmt -check`: OK.
- `plan.sh` accepts `--expect-account` (plan.sh:63, :97).

## Scope
- `work-order-14-report.md` and `work-order-14-diff.txt` (the complete WO 14 diff), and `work-order-15-report.md`.
- The current files: `.claude/agents/deploy-engineer.md`, `.claude/commands/{deploy,rollback,run-pipeline}.md`, `docs/agents.md` (release tree rule, rows, hooks table, limitation 18, changelog), `.claude/hooks/guard-dangerous.sh` (the new CLAUDECODE rule), `.claude/hooks/validate-agent-files.sh` and `.claude/hooks/tests/hooktest.sh` (the new probes and cases), `scripts/deploy.sh` header, `scripts/README.md`.
- For consistency: `scripts/lib/common.sh` (`sc_require_plan_commit`), `scripts/rollback.sh` (flags), `scripts/run-bounded-pipeline.sh` header, `infra/terraform/README.md` runbook.

## Required
1. **B13-1:** is the release tree rule stated identically to what `sc_require_plan_commit` enforces, everywhere deploy or rollback preparation is described? Is the `git log HEAD..<sha>` ancestry check correct (empty output if and only if `<sha>` is HEAD or an ancestor of HEAD)? Are the named commands allowed for deploy-engineer?
2. **B13-3:** is the deploy.sh header and README text now accurate?
3. **B13-4:** do the `/rollback` gate and human step match `rollback.sh`'s required flags and `plan.sh`'s flags?
4. **B13-2:**
   - Does the new guard rule refuse the listed tampering forms?
   - Does it break any legitimate command the agents or the orchestrator need? Check `scripts/check.sh` under the orchestrator, ordinary `env VAR=x cmd`, `export PATH`-free commands, `git log --format=...`, and `rg` searches of the hook files.
   - Is it placed so that it cannot weaken any earlier refusal?
   - Is limitation 18 accurate?
5. Report any new defect, any remaining inconsistency across `CLAUDE.md`, `docs/agents.md`, the role files, and the commands, and any privilege widening.

## Report
Return APPROVE or REQUEST_CHANGES with the status of B13-1 to B13-4, then any findings (`B16-n`): severity, file:line, owner, suggested fix, and whether each is verified or unverified.
