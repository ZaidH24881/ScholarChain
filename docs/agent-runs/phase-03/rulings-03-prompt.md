I ran both validator scripts myself; the output is in docs/agent-runs/phase-03/human-validate-manifest.txt and human-test-validate-manifest.txt.

Paste the exact proposed guard-dangerous.sh diff here so I can review it before deciding. Do not apply it.
Schema versions: keep v1, since no data was ever written in the old format.
Use the factory-engineer agent to add a control rule to CLAUDE.md and docs/agents.md: when a hook or permission refuses a command, an agent must stop and report BLOCKED-ON with the refusal message, and must never retry the same intent in a different form. Work orders must never instruct agents to work around a refusal. Cite docs/agent-runs/phase-03/work-order-08-report.md. Edit tool only; run the validator.
Do not commit.
