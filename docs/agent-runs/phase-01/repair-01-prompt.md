Use the factory-engineer agent to apply Phase 1 repair 01, fixing these findings from the Phase 1 probes:

guard-dangerous.sh normalizes only straight quotes. Normalize Unicode curly quotes (‘ ’ “ ”) and backticks before matching, for all blocked categories including terraform, force push, destructive AWS, and secret paths like cat ‘.env’.
Built-in agent types (claude, general-purpose, Explore, Plan, statusline-setup, claude-code-guide) are not in the ownership map. Make the hooks treat any agent_type not in the roster as having no write authority outside docs/agent-runs/**, and state in CLAUDE.md and docs/agents.md that artifact work must go only to roster agents.
hooktest.sh depends on /private/tmp leftovers. Make it self-contained (it creates its own temp fixtures), move it under .claude/hooks/tests/, and have the validator run it.
The guard doesn’t inspect scripts run from docs/agent-runs/. Block executing scripts from docs/agent-runs/** or anywhere outside the approved script locations.
Agent reports listed fewer tool calls than the run metadata. Update the report contract in every agent file so COMMANDS RUN lists every tool call, including read-only ones.
Add validator probes for items 1, 2, and 4. Run the validator and the hook tests. Show the complete diff, test results, and validation output. Do not commit. Stop for ratification.
