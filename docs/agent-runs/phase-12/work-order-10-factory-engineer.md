# Phase 12, work order 10: review findings B08-9 and B08-10 (constitutional; the human ratifies them at the gate)

Owner: `factory-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `docs/agent-runs/phase-12/review-report.md` (B08-9, B08-10), `human-rulings-03.md` (orchestrator defaults), `human-rulings-02.md` item 1.
Territory: `docs/agents.md`, `.claude/hooks/*` (factory-engineer files only). infra-engineer is editing `scripts/**` and `infra/terraform/**` in parallel (WO 09); do not touch those files.

## Read first
- `docs/agent-runs/phase-12/common-rules.md` (binding: never put the word "aws" or a `scripts/` path into a shell search; use only literal paths, no shell variables in write commands; prefer Read)
- `docs/agent-runs/phase-12/review-report.md`
- `docs/agent-runs/phase-12/work-order-07-report.md`, section 8

## Required
1. **B08-9.** In the script-authority table, set env-required to `yes` for `scripts/package.sh` and `scripts/cleanup.sh`, which both require `--env`.
   - Check that the hook's env check does not break the probes. `cleanup.sh` has executors `none`, so its env column only documents.
   - Update any probe or validator check that depends on these values.
2. **B08-10.** Correct only the text of the refusal messages in `guard-dangerous.sh`:
   - `ROUTE_TF` and `ROUTE_AWS` (around lines 117-118) must no longer say "run by deploy-engineer". The approved path is human-run scripts, with agents preparing the commands and verifying the output (rulings-02 item 1).
   - The `none` refusal (around line 854) must have a generic message: human-only, outside Claude Code, the agent prepares the exact command and verifies its output. Keep the cleanup-specific sentence only for `scripts/cleanup.sh`.
   - No decision logic may change. Every probe and hook test must still pass.
3. Add a changelog entry naming review findings B08-9 and B08-10 and work order 10. It takes effect only after ratification and a fresh session.
4. Run `bash .claude/hooks/validate-agent-files.sh` and report its exact final summary lines.

Not in scope (still open for the human): the `run-experiment.sh` and `archive-evidence.sh` rows; `settings.json` deny entries; narrowing the deploy-engineer AWS wording.

## Report
Use your role's report contract. Include the complete unified diff of every file this work order changed.
