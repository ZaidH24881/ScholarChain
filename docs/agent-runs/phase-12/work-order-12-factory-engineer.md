# Phase 12, work order 12: rulings-04 items 3, 4, and 5 (constitutional; the human ratifies them at the gate)

Owner: `factory-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `docs/agent-runs/phase-12/human-rulings-04.md` items 3, 4, and 5 (verbatim, binding); `human-rulings-02.md` item 1.
Territory: `docs/agents.md`, `CLAUDE.md`, `.claude/agents/*`, `.claude/commands/*`, `.claude/hooks/*`, `.claude/settings.json`. infra-engineer runs WO 11 in parallel on `infra/terraform/**`.

## Read first
- `docs/agent-runs/phase-12/common-rules.md` (binding: never put the word "aws" or a `scripts/` path into a shell search; only literal paths in write commands; prefer Read)
- `docs/agent-runs/phase-12/human-rulings-04.md`, `human-rulings-02.md`
- `docs/agent-runs/phase-12/work-order-07-report.md` and `work-order-10-report.md`, your earlier unratified diffs; build on them
- `docs/spec/project-spec.md`, read only, for what `run-experiment.sh` and `archive-evidence.sh` are meant to do
- `.claude/agents/experiment-engineer.md`, `.claude/agents/deploy-engineer.md`, `.claude/commands/experiment.md`

## Required
1. **Item 3.** Neither `scripts/run-experiment.sh` nor `scripts/archive-evidence.sh` exists yet. Decide which side of the principle each falls on from its specified purpose (spec, role files, commands), with the reason quoted with file:line:
   - Human-only (CLAUDECODE refusal; executor `none`) if the script calls a paid API or writes to or changes AWS.
   - Agent-runnable if it only reads and writes local files.
   
   Update their rows in the script-authority table, and the role files and commands that name them as executors, in the same pattern as WO 07. Where a script's purpose has a local-only part and an AWS part, say so, and recommend a split for the human (for example a local `archive-evidence` that collects files and a human-run upload). Do not create the scripts. infra-engineer authors them in a later phase, and the orchestrator records the CLAUDECODE requirement for that work in the carry-forward.
2. **Item 4.** Add `permissions.deny` entries in `.claude/settings.json` for `scripts/deploy.sh`, `scripts/rollback.sh`, `scripts/run-bounded-pipeline.sh`, and `scripts/cleanup.sh`. Follow the existing `Bash(scripts/cleanup.sh:*)` form, and cover the common invocation forms you can express: bare path, `./scripts/...`, `bash scripts/...`, and the absolute repository path, if the existing pattern style supports them.
   - If item 3 makes either new script human-only, include its entry too.
   - Update `validate-agent-files.sh` (deny-rule presence checks) and `.claude/hooks/tests/hooktest.sh` (or validator probes) so they prove each of these scripts is blocked for every agent and the orchestrator.
   - Do not weaken any existing deny or allow rule.
3. **Item 5.** Narrow the deploy-engineer AWS wording in `docs/agents.md` (the "AWS access" section and anything else that grants deploy-engineer AWS access "via the aws CLI or Terraform") and in `CLAUDE.md` ("No console mutation") to read-only describe/list/get/logs commands, only when a work order authorizes it. State that the human executes the AWS-mutating scripts.
   - The human and infra-engineer wording stays as already ratified in rulings-02 item 3: infra-engineer stays read-only in its role file.
   - Check that the deploy-engineer role file already says read-only, and fix it if not.
4. Add a changelog entry naming rulings-04 items 3, 4, and 5 and work order 12. It takes effect only after ratification and a fresh session.
5. Run `bash .claude/hooks/validate-agent-files.sh` and report its exact final summary lines.

## Report
Use your role's report contract. Include the complete unified diff of every file this work order changed, against pre-edit copies.
