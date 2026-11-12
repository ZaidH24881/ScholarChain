# Phase 03 — Human rulings, round 3 (relayed to the orchestrator on 2026-11-12)

1. **Validation:** the human ran both dataset validator scripts in their own shell. Evidence:
   - `human-validate-manifest.txt`: "OK: 4 datasets, 8 samples, 199067 bytes of samples, 10 sample links".
   - `human-test-validate-manifest.txt`: "33 passed, 0 failed".

   This satisfies the gate "dataset manifest validation passes" for manifest version 2.1.0.
2. **Guard change:** the human asked for the exact proposed guard-dangerous.sh diff for review. It is NOT approved and NOT to be applied.
3. **Schema versions:** keep v1 after removing Semantic Scholar from core, since no data was ever written in the old format.
4. **New control rule:** factory-engineer adds a control rule to CLAUDE.md and docs/agents.md:
   - When a hook or permission refuses a command, an agent must stop and report BLOCKED-ON with the refusal message.
   - An agent must never retry the same intent in a different form.
   - Work orders must never instruct agents to work around a refusal.

   Evidence: `work-order-08-report.md`. Use the Edit tool only, then run the validator.
5. **Do not commit.**
