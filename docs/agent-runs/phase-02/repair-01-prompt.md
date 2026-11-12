Use the factory-engineer agent to close the gap found in docs/agent-runs/phase-02/work-order-06-probe-result.md: a subagent’s STATUS: COMPLETE reaches the orchestrator before SubagentStop runs, so the stop hook’s refusal arrives too late.

Add an orchestrator acceptance rule to CLAUDE.md and docs/agents.md: before accepting STATUS: COMPLETE from any agent that changed source or build files, the orchestrator confirms .claude/.last-test-run is newer than every changed file, or runs sbt check itself. Otherwise the result is treated as FAILED and routed back to the owner.
Assess whether the main-session Stop hook can enforce this mechanically, by refusing to let the orchestrator end its turn while any source changed in the session (including by subagents) is newer than the marker. Implement it if that is straightforward and testable, with probes; otherwise document why not as a known limitation.
Edit tool only. Run the validator and hook tests and show the diff. Do not commit.
