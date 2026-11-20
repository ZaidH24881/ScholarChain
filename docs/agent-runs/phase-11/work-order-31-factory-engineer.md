# Phase 11, work order 31: remove the aws-api MCP server (ruling 7, constitutional)

Owner: `factory-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `human-rulings.md` ruling 7, verbatim: "REMOVE. This is a constitutional change I approve. No AWS MCP server is used in this project. Remove its documentation and any configuration entry (.mcp.json or settings), and replace the control text with: "AWS access occurs only through phase work orders, via the aws CLI or Terraform under profile scholarchain (aws login temporary credentials, home region us-east-2), run by the human or by the deploy/infra agents when a work order authorizes it." Add a changelog note naming this ruling."
Territory: `CLAUDE.md`, `docs/agents.md`, `.claude/agents/*`, `.claude/hooks/*`, `.claude/settings.json`, `.mcp.json`.

Read first: `docs/agent-runs/phase-11/common-rules.md` (binding), `work-order-05-report.md` (B05-1, B05-2), `docs/spec/aws-account-setup.md`.

## Required
1. Remove the `aws-api` server entry from `.mcp.json`.
2. In `docs/agents.md`:
   - Remove the aws-api row from the MCP table, together with its environment variables (`SCHOLARCHAIN_AWS_READONLY_PROFILE`, `AWS_REGION` default `us-east-1`, `READ_OPERATIONS_ONLY`, `REQUIRE_MUTATION_CONSENT`).
   - Remove every other aws-api mention, including the prerequisites line and the pinned-versions list.
   - Insert the replacement control text verbatim as given above.
   - Leave the other three servers (github, terraform, aws-docs) unchanged, except for counts such as "declares four servers".
3. Remove `mcp__aws-api` from the `tools:` line of every agent definition that lists it, and from any settings permission or allow entry. List every file you change.
4. Check `CLAUDE.md` and the hooks for aws-api references. Change only what is needed for consistency with ruling 7. Hooks that block AWS mutation stay in place.
5. Add a changelog note naming ruling 7, Phase 11, dated 2026-11-20. Put it in `docs/agents.md`, for example in a "Changelog" section; if a constitutional changelog already exists, use that.
6. Run `bash .claude/hooks/validate-agent-files.sh` and report the full result.

This is a constitutional change. It was approved by the human in ruling 7, and it takes effect only after the human ratifies the diff in a fresh session. Do not self-ratify. Report the complete diff summary for human review.

## Report
Use your role's report contract.
