# Work order 01: factory-engineer (constitutional changes for Phase 13)

Owner: factory-engineer. Phase 13. Orchestrator, 2026-11-21.

Read first: `docs/agent-runs/phase-13/common-rules.md`, `prompt.md`, `human-rulings.md` (Q1 to Q4 and the human confirmation; binding), `standing-instructions.md`, `docs/agent-runs/phase-12/review-report.md` (findings B16-1 to B16-4), and `docs/agent-runs/phase-12/carry-forward.md`.

Authority: P13-R2, P13-R3, P13-R5, P13-R8, P13-R11; human rulings Q1, Q2 (all four additions approved), Q3 (d), and Q4. Everything here takes effect only after human ratification and a fresh session. Do not change any other decision logic, tool list, ownership entry, or permission rule.

Interface facts fixed by this phase. infra-engineer implements them in parallel (work order 04), so use these names exactly:
- `scripts/deploy.sh` and `scripts/rollback.sh` take `--approved-plan-sha256 <64-hex>` (replacing `--plan-sha256`). `scripts/deploy.sh` also takes `--package-manifest <path>`, the manifest from `scripts/package.sh`, and refuses a manifest with `"releasable": false`.
- Approval record: `releases/approvals/<env>-<plan-sha12>.md`, where `<plan-sha12>` is the first 12 hex characters of the plan file's sha256. The human writes and commits it. Agents never write it. Rollback plans and the ECR bootstrap plan use the same mechanism.
- `scripts/verify-release-tree.sh --env dev --source-sha <40-hex> --plan-sha256 <64-hex>` is read-only. It makes no AWS call and has no CLAUDECODE refusal. It runs the same function that `deploy.sh` and `rollback.sh` use for the release-tree check (Q1 rule below) and exits 0 (pass), 2 (usage), or 4 (refused).
- `scripts/collect-evidence.sh` is local only. It writes `evidence/<utc-timestamp>-<git-sha12>/` with `SHA256SUMS` and has no CLAUDECODE refusal.
- Every human-only script gets `--dry-run`, which makes no AWS or network call (P13-R2).
- The ECR bootstrap plan (`scripts/plan.sh ... --target ecr-bootstrap`) now also creates the 3 Secrets Manager secret containers, with no versions or values (Q3 (d)).
- The `dev` Terraform state is local on the human's machine (Q3). `deploy.sh` and `rollback.sh` back it up after every apply, and `cleanup.sh` before its destroy, to `~/scholarchain-tfstate-backups/`, and print the backup path and its sha256.
- Standard exit codes: 0 OK; 1 failure during execution; 2 usage; 3 missing prerequisite; 4 refused by policy.

## Tasks

1. **Script-authority table (`docs/agents.md`), Q2 (1) and (2).** Add these rows:
   - `scripts/collect-evidence.sh`, executors `*`, env-required `no`;
   - `scripts/verify-release-tree.sh`, executors `deploy-engineer,infra-engineer`, env-required `yes`.

   In the text below the table, add:
   - `collect-evidence.sh` is the approved local-only half of the archive-evidence split (Phase 12 human-rulings-04, P13-R8). `archive-evidence.sh` stays `none`.
   - The `--dry-run` and `--help` forms of the `none` scripts are human-run like every other form (P13-R2).
   - `package.sh` stays agent-runnable. It builds locally only and pushes nothing (P13-R5).

   Keep every existing row unchanged.

2. **Ownership map, Q2 (3) and (4).**
   - Add `releases/approvals/** human` above `releases/** deploy-engineer`, and add `releases/approvals/**` to the non-agent owners table (meaning: human approval records for plans and experiment manifests; no agent or orchestrator tool call writes them).
   - Add `evidence/** generated` and extend the `generated` row of the non-agent owners table: written only by `scripts/collect-evidence.sh`, never by a tool call; the human commits small text evidence and never binaries.
   - Make sure first-match order gives these entries precedence.

3. **Release-tree rule, Q1 and P13-R3.** Amend the "Release tree rule (B08-3)" bullet, the `deploy-engineer` rows of the ownership and routing tables, and the deployment-or-rollback human-gate row. Wherever the same rule is restated, also amend the `deploy-engineer` role file, `/deploy`, and `/rollback`. The new rule:
   - The plan is made by `scripts/plan.sh` from a clean tree (`source_git_clean = true`).
   - HEAD equals the plan's `source_git_sha`, or HEAD is a descendant in which every later commit and the net diff touch only `docs/agent-runs/` and exactly the file `releases/approvals/<env>-<plan-sha12>.md`.
   - That approval record is tracked, committed at HEAD, and unmodified.
   - Modified or untracked files are allowed only under `docs/agent-runs/`.
   - `deploy.sh` and `rollback.sh` refuse on any mismatch: a dirty tree, a different account or region, a missing record, a plan sha256 different from `--approved-plan-sha256`, or (`deploy.sh`) a non-releasable package manifest.

   The human-gate row must say that the human writes and commits the approval record. `scripts/run-bounded-pipeline.sh` keeps its own clean-tree rule.

4. **B16-1 (P13-R11, Q4).**
   - Replace the read-only git command list for `deploy-engineer` with one call: `scripts/verify-release-tree.sh --env <env> --source-sha <sha> --plan-sha256 <sha256>`. Change it in the release-tree bullet, `deploy-engineer` law 1 and procedure step 2, `/deploy` gate 6 and its work orders, and `/rollback` gate 6 and its preparation work order. The agent-side check is then identical to the script's, by construction.
   - `deploy-engineer` reads the sha256 from the plan summary. It never reads the plan file.
   - Keep `git rev-parse HEAD` and `git status --porcelain` only as supporting evidence, if you want them.
   - Remove references to the dropped multi-command check.
   - `scripts/run-bounded-pipeline.sh`'s clean-tree gate stays `git status --porcelain`.

5. **B16-3 (P13-R11, Q3 (d)).** Add a first-deploy bootstrap variant to `/deploy`, in exactly this order:
   1. The human runs `scripts/plan.sh --env dev --phase <NN> --target ecr-bootstrap --expect-account <id>` from a clean tree. The plan creates only the ECR repository, its lifecycle policy, and the 3 secret containers.
   2. On the same clean tree, an agent executor (or the human) runs `scripts/package.sh --env dev`, which produces a releasable manifest.
   3. The human writes and commits `releases/approvals/dev-<plan-sha12>.md`.
   4. `deploy-engineer` runs `scripts/verify-release-tree.sh` and prepares the command `scripts/deploy.sh --env dev --bootstrap-ecr --plan-file <plan> --approved-plan-sha256 <sha256> --package-manifest <manifest> --expect-account <id>`. The deploy creates the EMR service-linked role, applies, pushes the image, and backs up the state.
   5. The human puts the 3 secret values outside Claude Code. No agent sees, prepares, or logs a value. The prepared text names only the secret names, from Terraform outputs or the plan summary.
   6. The human commits the bootstrap evidence, runs the full `scripts/plan.sh` from the clean tree, runs `scripts/package.sh` at that commit, and writes and commits the approval record.
   7. `deploy.sh` (normal mode) applies.

   Remove every remote-state bootstrap step from the control plane, if any exists. The dev environment uses local state for the whole course window (Q3), so there is no remote-state step.

6. **B16-2 (human confirmation, item 4).** Not a hook change. In known limitation 18, under "Other ways to clear or change the environment are not seen", record these forms as documented gaps: ANSI-C and locale quoting of the name (`unset $'CLAUDECODE'`, `unset $"CLAUDECODE"`), tcsh `unsetenv`, and fish `set -e` / `set --erase`. Cite `docs/agent-runs/phase-12/review-report.md` B16-2 and `docs/agent-runs/phase-13/human-rulings.md` (Q4 and the human confirmation).

7. **Validator and probes (`validate-agent-files.sh`, and `hooktest.sh` only if needed).** Add:
   - allow probes: `scripts/collect-evidence.sh` for the orchestrator and one subagent; `scripts/verify-release-tree.sh --env dev ...` for `deploy-engineer` and `infra-engineer`;
   - block probes: `scripts/verify-release-tree.sh` for another agent (for example `rag-engineer`) and for the orchestrator; it is not `*`;
   - block probes: a `Write` to `releases/approvals/dev-000000000000.md` for `deploy-engineer` and for the orchestrator;
   - block probes: a `Write` to `evidence/x/y.txt` for any agent and for the orchestrator;
   - a structural check that fails unless `collect-evidence.sh` is `*` and `verify-release-tree.sh` is exactly `deploy-engineer,infra-engineer`.

   Keep the existing checks: all six human-only scripts are `none`, and `.claude/settings.json` denies their relative forms. Do not change `.claude/settings.json` unless the validator proves that a deny or allow rule is needed; if one is, explain why.

8. **Changelog.** Add a dated Phase 13 changelog entry to `docs/agents.md` listing each change above and its authority. If wording elsewhere in `CLAUDE.md` contradicts the new rule, align it. Expected: only the AWS-access and "Terraform only" lines might mention deploy steps; change them only if they contradict.

## Gate
- `bash .claude/hooks/validate-agent-files.sh` exits 0. Report the exact hook-test and probe counts.
- Return the complete unified diff of every changed file in your report. The orchestrator stores it as `docs/agent-runs/phase-13/work-order-01-diff.txt`.
- List every open decision for the human.

Do not edit `scripts/**`, `infra/**`, `releases/**`, or any other owner's files. Report `STATUS: COMPLETE` only if the validator passed after your last change.
