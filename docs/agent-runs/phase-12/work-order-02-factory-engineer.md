# Phase 12, work order 02: AWS access wording (P12-R9) and B35a-8

Owner: `factory-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `docs/agent-runs/phase-12/prompt.md` ruling P12-R9; `docs/agent-runs/phase-11/human-gate.md` (Rulings and ratifications); `docs/agent-runs/phase-11/carry-forward.md` rows B35a-2/B35a-3 and B35a-8.
Territory: `CLAUDE.md`, `docs/agents.md`, `.claude/agents/*`, `.claude/hooks/*` (factory-engineer files only). This is a constitutional change: prepare the diff; the human ratifies it at the Phase 12 gate.

## Read first
- `docs/agent-runs/phase-12/common-rules.md` (binding; no AWS calls)
- `docs/agent-runs/phase-12/prompt.md`, ruling P12-R9
- `docs/agent-runs/phase-11/human-gate.md`, section "Rulings and ratifications"
- `CLAUDE.md`, `docs/agents.md`, `.claude/agents/experiment-engineer.md`, `.claude/agents/incident-responder.md`, `.claude/agents/infra-engineer.md`, `.claude/agents/deploy-engineer.md`

## Required
1. Replace the AWS access control text in `docs/agents.md` ("### AWS access") with the P12-R9 wording, verbatim in substance: AWS access occurs only through phase work orders, via the aws CLI or Terraform under profile scholarchain (temporary credentials, home region us-east-2), run by the human, or by the deploy and infra agents when a work order authorizes it. The experiment and incident-responder roles may run read-only describe/list/get/logs commands only when a work order authorizes it. The credentials are AccountFullAccessRole, so "read-only" is a procedural control, not an IAM restriction.
2. Align `CLAUDE.md` (Security and cloud invariants, "No console mutation": "Agents may inspect AWS read-only") with the same rule, and the AWS-access lines in the four role files listed above, so no file grants wider access than P12-R9. Do not widen any tool list or hook behaviour. Keep the aws-docs MCP server as is (human gate: retained, public documentation only) and make sure the text no longer reads as if it contradicts "No AWS MCP server" (B35a-3).
3. B35a-8: fix `validate-agent-files.sh` (around line 223) so it does not print OK after a FAIL for the aws-api fence. Keep the overall result logic unchanged.
4. Add a changelog entry in `docs/agents.md` naming P12-R9 and Phase 12 work order 02, stating it takes effect only after human ratification and a fresh session.
5. Run `bash .claude/hooks/validate-agent-files.sh` and report its exact final result.

## Report
Use your role's report contract. Include the complete unified diff of every changed file in the report (the human ratifies it).
