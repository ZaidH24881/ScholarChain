# Work order 15: factory-engineer (repair round 2, text only)

Owner: factory-engineer. Phase 13. Orchestrator, 2026-11-21. Common rules: `docs/agent-runs/phase-13/common-rules.md`.

Authority: `docs/agent-runs/phase-13/human-rulings.md`, "Rulings on the WO 10 open items", items 1 and 3; review round 2 findings P13-2-3 and P13-2-4 (`review-report.md`). Change message and comment text only. No decision logic, probe semantics, ownership entry, tool list, or settings change.

1. **P13-2-3.** `.claude/hooks/lib-policy.sh:348`, the refusal message text: name both writers of `evidence/**`. `scripts/collect-evidence.sh` writes `evidence/<utc>-<sha12>/`, and the human-run `scripts/archive-evidence.sh` writes `evidence/<name>-cloudwatch/`. No tool call writes either. Do the same for the comment at `.claude/hooks/validate-agent-files.sh:271`. If any probe matches that message text, update it to the new text and nothing else.
2. **P13-2-4.** Change "after every apply" or "after each apply", where it describes the outputs file `target/deploy/<env>-terraform-outputs.json`, to "after every successful apply" in:
   - `.claude/agents/deploy-engineer.md:28`
   - `.claude/agents/incident-responder.md:18`
   - `.claude/commands/deploy.md:55`
   - `.claude/commands/incident.md:17`
   - `.claude/commands/rollback.md:36`
   - `docs/agents.md:351` (changelog item 8)
   
   Search for any other outputs-file sentence with the same wording. Do not change sentences about the state backup; those run after every apply.
3. Add a changelog item for this round.

Then run `bash .claude/hooks/validate-agent-files.sh`, which re-runs the hook probes and hook tests. It must exit 0. Report the counts and the unified diff of this round. Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: human` for ratification.
