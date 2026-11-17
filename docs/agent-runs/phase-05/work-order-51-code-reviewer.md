# Phase 5, work order 51: narrow review of work order 50 (deny-only and text accuracy)

- **Owner:** `code-reviewer` (read-only)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-24, item 6
- **Return:** `APPROVE` or `REQUEST_CHANGES`

## Scope

The scope is limited to:

1. Confirming that work order 50 is deny-only.
2. Confirming that its text is accurate.

Do not re-review er-v3 or work order 48; work order 49 covered them. If you notice anything else, list it separately as "out of scope (informational)".

## Inputs

- `docs/agent-runs/phase-05/rulings-24.md`
- `docs/agent-runs/phase-05/work-order-50-factory-engineer.md`
- `docs/agent-runs/phase-05/work-order-50-report.md`
- `docs/agent-runs/phase-05/work-order-48-diff.patch`: the work order 48 baseline.
- `docs/agent-runs/phase-05/work-order-50-cumulative-diff.patch`: the diff against HEAD, covering work orders 48 and 50. Hunks that are not in the work order 48 patch belong to work order 50.
- `docs/agent-runs/phase-05/work-order-50-validator.txt`: 449 passes, 0 failures; hooktest 296 passed, 0 failed.
- The current files:
  - `.claude/hooks/guard-dangerous.sh`
  - `.claude/hooks/validate-agent-files.sh`
  - `.claude/hooks/tests/hooktest.sh`
  - `CLAUDE.md`
  - `docs/agents.md`
  - the 11 changed role files in `.claude/agents/`

## Check

1. **Deny-only.** No rule, code path, probe, or test became more permissive.
   - Every work order 50 change in the hooks must only add refusals.
   - In particular, confirm that a failure of the new awk scan, or unexpected output from it, results in a deny and never an allow. The scan includes the GROUP handling for an `(` group that contains `|` or `(`.
   - No existing block probe or block test line may be removed, changed, or relaxed. Give a before and after audit.
   - Confirm that no role-file change altered a `tools:` line, a fence, ownership, or authority.
2. **The new denials cover the rulings-24 item 1 targets.** Check each of the following against both bash 3.2 and zsh 5.9:
   - `=cmd`, including after wrappers and inside `-c` strings
   - zsh glob qualifiers, including `*(e:…:)`, `*(+…)`, `foo(.)`, and `**/*(.)`
   - wildcard characters in command words
   - rg and grep-replacement options that run programs

   Report any variant that is still open.
3. **The allow probes are realistic.** Ordinary commands the project relies on must still pass, for example `sbt -batch check`, `git status`, `git diff -- file`, `rg -F -n "X(" path`, `ls *.scala`, `( ls )`, and `bash .claude/hooks/validate-agent-files.sh`. Flag any new false positive that would block a documented workflow.
4. **The text is accurate.**
   - Control rule 6 and `CLAUDE.md` describe `markTestRun` correctly. Check against `build.sbt`.
   - Limitation 10's ugrep text matches the evidence the agent gives.
   - Limitations 1 and 17 match the code and rulings-24 item 4.
   - The role-file wording matches rulings-24 item 2.
   - The `BLOCKED-ON` reporting change is consistent with control rules 6 and 11 and with the stop hook's behaviour.

## Report

- The verdict.
- Findings, each with file:line, severity, evidence, and owner.
- The deny-only audit table.
- Items for the human's decision.
