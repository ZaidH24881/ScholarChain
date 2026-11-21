# Phase 12, work order 07: script-authority amendment (rulings-02 item 1)

Owner: `factory-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `docs/agent-runs/phase-12/human-rulings-02.md` item 1 (verbatim, binding; constitutional, the human ratifies it at the gate). Item 3 of the same file: no change to the infra-engineer role's read-only AWS setting.
Territory: `docs/agents.md`, `CLAUDE.md`, `.claude/agents/*`, `.claude/commands/*`, `.claude/hooks/*` (factory-engineer files only). infra-engineer is editing `scripts/**` in parallel (work order 06); do not touch those files.

## Read first
- `docs/agent-runs/phase-12/common-rules.md` (binding; never put the word "aws" or a script path in a shell search; prefer Read)
- `docs/agent-runs/phase-12/human-rulings-02.md`
- `docs/agent-runs/phase-12/work-order-02-report.md` (your earlier P12-R9 diff, still unratified; build on it)
- `docs/agents.md` (script-authority table and the text below it), `.claude/agents/deploy-engineer.md`, `.claude/agents/experiment-engineer.md`, `.claude/agents/infra-engineer.md`, `.claude/agents/incident-responder.md`, `.claude/commands/{deploy,rollback,run-pipeline,experiment,incident}.md`, `.claude/hooks/guard-dangerous.sh` (how executors are parsed, including `*` and `none`), `.claude/hooks/validate-agent-files.sh` and `.claude/hooks/tests/hooktest.sh` (probes and tests that assume an agent executor)

## Required
1. Amend the script-authority table so that the human is the executor of the AWS-mutating scripts. Target mapping:

   | Script | Executors |
   |---|---|
   | `scripts/check.sh` | `*` |
   | `scripts/plan.sh` | `infra-engineer` |
   | `scripts/package.sh` | `infra-engineer,deploy-engineer` (local build only, no push) |
   | `scripts/smoke-test.sh` | `infra-engineer,deploy-engineer,incident-responder` |
   | `scripts/deploy.sh`, `scripts/rollback.sh`, `scripts/run-bounded-pipeline.sh`, `scripts/cleanup.sh` | human only |

   - Express "human only" with the existing `none` token. `none` already means no tool call may run it; the human runs it outside Claude Code. Explain this in the text below the table, unless a new token is clearly better. A new token would need a hook change; keep hooks unchanged if `none` works.
   - Keep `env-required` as it is.
2. `scripts/run-experiment.sh` and `scripts/archive-evidence.sh` do not exist yet. They probably change AWS state or spend money. Do not change their rows; list them under "Open decisions" so the human decides whether the same principle applies.
3. Update the prose so it matches item 1: agents prepare the commands, read the outputs, and verify. Places to update:
   - `docs/agents.md`: approved environments and script authority, the lifecycle routing rows for deployment and the pipeline, and any human-gate rows;
   - the `deploy-engineer` role file (Execution authority; the agent now prepares exact commands, reads outputs and smoke tests, and writes release records);
   - the `experiment-engineer` role file, if it refers to executing pipeline or deploy scripts;
   - the commands `deploy`, `rollback`, and `run-pipeline`;
   - the `CLAUDE.md` lines that say `deploy-engineer` executes the apply path.
   
   Do not widen any agent's privilege. Item 3: no change to the infra-engineer AWS access.
4. Update `validate-agent-files.sh` probes and `hooktest.sh` cases that assume `deploy-engineer` may execute `deploy.sh`, `rollback.sh`, or `run-bounded-pipeline.sh`. They should now expect a refusal for every agent. Add a probe that `scripts/check.sh` is still allowed for an agent.
5. Add a changelog entry naming rulings-02 item 1 and work order 07, which takes effect only after ratification and a fresh session.
6. Run `bash .claude/hooks/validate-agent-files.sh` and report its exact final summary lines.

## Report
Use your role's report contract. Include the complete unified diff of every file changed in this work order.
