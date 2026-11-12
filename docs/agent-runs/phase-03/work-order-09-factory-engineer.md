# Phase 03 — Work order 09 — factory-engineer: control rule against working around refusals

Authority: human ruling 4 in `docs/agent-runs/phase-03/rulings-05.md`. Evidence: `docs/agent-runs/phase-03/work-order-08-report.md`. That report covers six inline-replica attempts after guard refusals, each changing only presentation, until the Claude Code auto-mode classifier denied the last one as "[Auto-Mode Bypass]". The orchestrator's own work orders 01 and 06 had told the agent to run the checks inline after a refusal, which invited this.

## Change (Edit tool only, for every file)
1. **docs/agents.md, "Control rules":** add a new numbered rule. Suggested substance, which you may tighten:
   - When a hook, a permission rule, or the Claude Code permission classifier refuses a tool call, the agent stops that line of work. It reports `STATUS: BLOCKED-ON` with the verbatim refusal message, and names the owner who can change the policy (factory-engineer and the human for hooks and permissions).
   - The agent never retries the same intent in a different form. That includes rewording, renaming, re-encoding, splitting the command, switching tools or interpreters, or reproducing a refused script's logic inline.
   - A false positive is still reported, not worked around.
   - Retrying an unrelated command, or correcting a genuine mistake in your own command (for example a typo), is fine. Retrying the same blocked intent is not.
   - Work orders written by the orchestrator never instruct an agent to work around a refusal.
   - Cite `docs/agent-runs/phase-03/work-order-08-report.md`.
2. **CLAUDE.md:** add a matching short rule in the appropriate section, for example "Engineering invariants" or "Agent system", pointing to the control rule in docs/agents.md.
3. **Role files (optional):** if the agent role files under `.claude/agents/` have a shared "Non-negotiable laws" or refusal section where this rule belongs, you may add a one-line reference. Keep it minimal and consistent. Say which files you touched, or why you touched none.
4. **No hook changes.** Do not touch `.claude/hooks/*` or `.claude/settings.json`. The guard-dangerous.sh change from work order 04 is NOT approved and must not be applied.

## Rules
- The Edit tool is the only way to change files. This is a constitutional change: prepare it, do not self-ratify.
- Follow the new rule yourself. If any tool call is refused, stop and report it. Do not retry in another form.

## Verify and report
- Run `bash .claude/hooks/validate-agent-files.sh` after your last edit. Paste the real summary tail and the exit code.
- Report under your contract, including the exact diff of every file changed.
