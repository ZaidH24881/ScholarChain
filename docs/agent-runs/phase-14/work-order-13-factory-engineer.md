# Work order 13: factory-engineer (Phase 14 constitutional items)

Phase 14, Stage A prep, wave 1. Orchestrator, 2026-11-21. Constitutional: takes effect only after human ratification and a fresh session.
Read first: `common-rules.md`, `prep-interfaces.md` (sections 7 and 9), `human-rulings.md` (D9, D10, E1 ruling, notes I3 to I5), `docs/agent-runs/phase-13/carry-forward.md`, and `docs/agent-runs/phase-13/human-gate.md` (carry-forwards).

## Task
1. Ownership (D9, D10): in the machine-readable map, ahead of `releases/** deploy-engineer` and after `releases/approvals/** human`: `releases/deployments/*.json generated`, `releases/pipeline-runs/*.json generated`, `releases/load-runs/*.json generated`. `releases/deployments/*.md` stays deploy-engineer (through `releases/**`). Update the non-agent owners table and the refusal text in `lib-policy.sh` for these generated paths (writers: `scripts/deploy.sh`, `scripts/rollback.sh`, `scripts/run-bounded-pipeline.sh`, and the future `scripts/load-stores.sh`).
2. A read deny on `*.tfplan` files for every agent and the orchestrator (guard-paths.sh for file tools and the shell guard's secret-read rules), with probes. `deploy-engineer` already never reads the plan file.
3. Script-authority row `scripts/load-stores.sh none yes` and the `.claude/settings.json` denies in every relative invocation form (bare, `./`, `bash`, `bash ./`, `sh`, `zsh`), validator checks and probes, so it is human-only before it is authored (wave 2 or Phase 15).
4. Pipeline approval (reviewer addition): `/run-pipeline` and `deploy-engineer` text require a committed `releases/approvals/dev-pipeline-<label>.md` bound by `--approval-ref` (work order 12 implements the script side).
5. The load approval record `releases/approvals/dev-load-<run-id>.md` (D10): `/deploy` and `deploy-engineer` gates check that it is committed before `package.sh` and `plan.sh` (I3) and that `deploy.sh` compares it with the package manifest; deploy-engineer reads only its three pinned values.
6. `collect-evidence.sh` now also reads `~/scholarchain-runs/<phase>/` (outside the repository, local only): wording in the script-authority notes.
7. P13-3-2 text (`docs/agents.md:190`, exit 1 on unexpected error) consistent with work order 12; B16-4 (`infra-engineer.md` law 6 wording).
8. The Phase 14 execution-model sentence (P14-R0) where `/deploy` describes who executes.
9. Changelog entry. Run `bash .claude/hooks/validate-agent-files.sh` and report the counts.

## Limits
Only your owned paths. Report the complete diff summary for the human ratification list.
