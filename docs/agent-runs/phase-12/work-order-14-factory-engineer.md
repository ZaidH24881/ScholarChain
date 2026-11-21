# Phase 12, work order 14: review round 2 repairs B13-1, B13-2, and B13-4 (constitutional; the human ratifies them at the gate)

Owner: `factory-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `docs/agent-runs/phase-12/review-report.md` (Round 2: B13-1, B13-2, B13-4); `human-rulings.md` sections 2 and 5.
Territory: `docs/agents.md`, `CLAUDE.md`, `.claude/agents/*`, `.claude/commands/*`, `.claude/hooks/*`, `.claude/settings.json`. infra-engineer runs WO 15 in parallel on `scripts/**`.

## Read first
- `docs/agent-runs/phase-12/common-rules.md` (binding: never put the word "aws" or a `scripts/` path into a shell search; only literal paths; never put file content in a shell command; prefer Read)
- `docs/agent-runs/phase-12/review-report.md` (Round 2)
- `infra/terraform/README.md` (plan, commit, apply runbook), `scripts/lib/common.sh` lines 358-457 (`sc_require_plan_commit`, the worktree build), `scripts/rollback.sh` lines 1-60. Read these only.

## Required
1. **B13-1 (major).** Align `.claude/agents/deploy-engineer.md` (law 1 around :24, procedure step 2 around :35) and `.claude/commands/deploy.md` (gate 6 around :23, the work-order text around :30) with the B08-3 rule that the scripts implement:
   - HEAD equals the approved plan's source SHA, or is a descendant whose commits touch only `docs/agent-runs/`;
   - modified or untracked files are allowed only under `docs/agent-runs/`;
   - the image is built from the approved SHA (a worktree), never from HEAD.
   
   Name the read-only verification commands the agent uses: `git merge-base --is-ancestor <sha> HEAD`, `git diff --name-only <sha> HEAD`, and `git status --porcelain`, each checked for paths outside `docs/agent-runs/`.
   - Make the same check of the "clean tree" wording in `docs/agents.md` (the ownership and routing rows, the human-gate table), `.claude/commands/rollback.md`, and `.claude/commands/run-pipeline.md:19`. Align it where it applies to the plan-based scripts.
   - `run-bounded-pipeline.sh` has its own dirty-tree rule; read only its header to confirm what it requires, and state it accurately.
2. **B13-4 (minor).** In `.claude/commands/rollback.md`, add a gate and a preparation step for the human-run rollback plan:
   - the human runs `scripts/plan.sh --env dev --phase <NN> --image-tag <earlier approved sha> --expect-account <id>`;
   - the human records its sha256;
   - the deploy-engineer preparation work order then writes the exact `scripts/rollback.sh --env dev --to-sha ... --plan-file ... --plan-sha256 ... --expect-account ...` command.
   
   Check `rollback.sh` lines 1-60 for its exact required flags.
3. **B13-2 (minor).** Add a `guard-dangerous.sh` rule that refuses tampering with `CLAUDECODE` in any Bash command, for every writer:
   - `unset CLAUDECODE`;
   - `env -u CLAUDECODE`, including `--unset=CLAUDECODE`;
   - `env -i`;
   - any assignment to `CLAUDECODE` (`CLAUDECODE=`, `export CLAUDECODE=`, `declare`/`typeset` of it).
   
   Add block probes for each form, including behind a `nice -n 5` wrapper. Add allow probes showing that an ordinary command that only mentions the word in a quoted search is either allowed or knowingly refused; state which, under limitation 1.
   - Add a known-limitation note: other ways to clear the environment, for example a program that execs without it, are not seen.
   - Keep every existing probe and hook test passing. Do not change any other decision logic.
4. Add a changelog entry naming B13-1, B13-2, B13-4, and work order 14. It takes effect only after ratification and a fresh session.
5. Run `bash .claude/hooks/validate-agent-files.sh` and report its exact final summary lines.

## Report
Use your role's report contract. Include the complete unified diff of every file this work order changed, against pre-edit copies.
