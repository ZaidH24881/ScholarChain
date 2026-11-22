# Work order 10: factory-engineer (repair round 1, text only)

Owner: factory-engineer. Phase 13. Orchestrator, 2026-11-21. Common rules: `docs/agent-runs/phase-13/common-rules.md`.

Read `docs/agent-runs/phase-13/review-report.md` (round 1). Fix these, as text corrections only: no decision logic, ownership entry, tool list, settings, or probe semantics may change.

1. **P13-1-B08-8.** `.claude/commands/deploy.md` bootstrap step 6: the human commits the bootstrap evidence *and* the deployment record `releases/deployments/<env>-<utc>-<sha12>.json` that `deploy.sh` wrote (`scripts/deploy.sh:49, 434`) before running the full plan. Otherwise the plan is not clean. Check the normal deploy flow and `/rollback` for the same omission: every deploy and rollback record must be committed before the next plan.
2. **P13-1-B08-9.** In `docs/agents.md` (around line 190) and wherever else the codes appear (`deploy-engineer.md`, `/deploy`, `/rollback`), give the `verify-release-tree.sh` exit codes as the script header defines them: read `scripts/verify-release-tree.sh` and `sc_verify_release_tree` in `scripts/lib/common.sh`. Include 1 and 3. Say that `deploy-engineer` treats any non-zero code as "do not prepare the command" and reports it.
3. **P13-1-B08-10.** In `docs/agents.md` (around line 60) the `generated` row says `evidence/**` is written only by `scripts/collect-evidence.sh`. Correct it: `scripts/collect-evidence.sh` writes `evidence/<utc>-<sha12>/`, and the human-run `scripts/archive-evidence.sh` writes the sibling `evidence/<name>-cloudwatch/`. No tool call writes either.
4. Add these to the Phase 13 changelog entry.

Then run `bash .claude/hooks/validate-agent-files.sh`; it must exit 0. Report the counts and the unified diff of this round's changes.

Note: the reviewer also advised a `*.tfplan` read deny and `generated` entries for `releases/deployments/**` and `releases/pipeline-runs/**`. These are constitutional changes beyond the Phase 13 scope. **Do not make them.** The human decides at the gate.
