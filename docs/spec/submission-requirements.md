Agent submission and reproducibility requirements
Every submitted agent is part of the graded artifact. The repository must contain the complete agent system used to generate and maintain the project, not a cleaned-up subset prepared after the work is finished.

The submission must include:

Every file under .claude/agents/ used during the project.
CLAUDE.md and docs/agents.md.
.claude/settings.json and every hook under .claude/hooks/.
Every project command under .claude/commands/.
.mcp.json with secret values omitted and environment-variable names preserved.
The exact phase work order for every phase under docs/agent-runs/phase-NN/prompt.md.
The final agent report for every phase.
Reviewer and test-agent reports when they were required.
Human ratification records and repair records.
The commit hash accepted at each phase.
A version record describing the Claude Code client version, model configuration when known, JVM, sbt, Scala, Terraform, AWS CLI, and other tools needed to replay the workflow.
The README must include an agent catalog with one row per submitted subagent. Each row must identify the agent name, purpose, owned artifact paths, tool fence, prerequisites, an exact example orchestrator instruction such as Use the spark-engineer agent to ..., the deterministic verification command, and the expected final-report fields. This catalog is required even when several agents are normally invoked only through phase prompts.

The root README must contain a subsection named Reproducing the agentic workflow. At minimum it must provide these steps in project-specific form:

1. Clone the private repository and check out the submitted tag.
2. Install the documented Claude Code version and all local toolchain prerequisites.
3. Configure only the required environment variables and authenticated MCP or AWS read access. Never place secrets in the repository.
4. Start Claude Code from the repository root using the documented `claude` command.
5. Confirm that CLAUDE.md, docs/agents.md, .claude/settings.json, hooks, MCP configuration, and all submitted subagents are loaded or discoverable.
6. Run the repository's safe agent-validation command and the documented dangerous-command probe.
7. For a phase to be replayed, open a fresh Claude Code session or clear the existing session, copy the exact work order from docs/agent-runs/phase-NN/prompt.md, and instruct the orchestrator to use the named owning subagent.
8. After the owning subagent returns, invoke the test-engineer or code-reviewer exactly when the phase record requires it.
9. Route BLOCKED-ON findings through the orchestrator to the artifact owner rather than editing another owner's files directly.
10. Compare the reproduced report, tests, and generated diff with the archived phase evidence. Exact natural-language wording is not expected to be byte-identical, but required artifacts, contracts, tests, safety gates, and observable results must be reproducible.
11. Use a fresh session before replaying the next phase so that the ratified repository state, not stale conversation context, becomes the next phase's starting point.
The README must also contain at least one bounded reproduction exercise that a grader can execute without rebuilding the entire cloud environment. A suitable exercise is to run the agent validation, replay one small code-generation or test-hardening phase on a branch, run sbt check, and compare the resulting report to the archived phase evidence.

If a submitted agent requires an external tool, MCP server, account permission, environment variable, model endpoint, or local executable, the instructions must name it and explain how the grader verifies that it is available. Statements such as run the agents are insufficient.

The grader must be able to determine which agent owns any artifact, how that agent is invoked, what it is allowed to change, which deterministic gate checks its work, and how its final report is preserved.