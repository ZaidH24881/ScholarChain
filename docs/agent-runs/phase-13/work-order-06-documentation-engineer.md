# Work order 06: documentation-engineer (docs/reproduce.md, P13-R13)

Owner: documentation-engineer. Phase 13. Orchestrator, 2026-11-21.

Read first: `docs/agent-runs/phase-13/common-rules.md`, `prompt.md` (P13-R3, R5 to R10, R12, R13), `human-rulings.md` (Q1 to Q4), `work-order-04-report.md` (the inventory, exit codes, environment variables, and audit), `check-evidence.txt`, and `docs/spec/aws-account-setup.md`. Then read the scripts themselves: every `scripts/*.sh`, `scripts/lib/common.sh`, and `scripts/README.md`, plus `infra/terraform/README.md`, `infra/terraform/docs/infra-design.md` section 5, `experiments/README.md`, and the experiment schema. Read the `/deploy` and `/rollback` command files in `.claude/commands/` for the human steps. The scripts are the source of truth: where the WO 04 report and a script disagree, document the script and list the disagreement in your report.

**Do not execute anything.** Another heavy build (`package.sh`) is running, and the human-only scripts are not agent-runnable. Command replay for this page is done by the human's dry runs and the clean-checkout run at the gate. Mark the page "Commands verified by: the human dry runs (Phase 13) and the clean-checkout check.sh run; cloud steps first run in Phase 14/15".

## Write `docs/reproduce.md` with these sections:
1. **Purpose.** The scripts under `scripts/` are the reproducibility interface. GitHub Actions and CI are not used and not configured, and are optional (P13-R12). Phase 17's README links here.
2. **Prerequisites with versions.** The versions observed in `check-evidence.txt` and the WO 04 report: JDK 17 via `JAVA_HOME`, sbt, Terraform 1.17.2 (AWS provider 6.70.0), shellcheck, python3, jq, git, bash. Docker, only for `package.sh` (the daemon must be running; it builds linux/arm64 images). AWS CLI v2, for human cloud steps only. Give each version as observed and the minimum that the repository pins, if any (`project/Versions.scala`, `infra/terraform/versions.tf`). Mention the 8 GB RAM practice: never run Docker builds and sbt at the same time.
3. **One-time AWS setup facts.** Summarize and link `docs/spec/aws-account-setup.md`: region us-east-2, profile scholarchain, temporary credentials via `aws configure export-credentials`. No IAM users or long-term keys.
4. **Terraform state.** `dev` uses local state on the operator's machine for the whole course window. The human's rationale is quoted from Q3. Backups go to `~/scholarchain-tfstate-backups/`. The remote-state design is the path for persistent environments (link to `infra/terraform/README.md`). Agents never read state.
5. **Lifecycle, as an ordered command sequence.** For each step give: who runs it (human, agent, or either); the exact command line; the required environment variables by NAME only; approval points; the evidence written (paths); and the rollback behaviour. Steps:
   1. clean-checkout check;
   2. `scripts/check.sh`;
   3. `scripts/package.sh`;
   4. `scripts/plan.sh`;
   5. approve: the human writes and commits `releases/approvals/<env>-<plan-sha12>.md`. Give a template with the exact required lines from `deploy.sh`;
   6. `scripts/verify-release-tree.sh`;
   7. `scripts/deploy.sh`: the first-deploy bootstrap variant (Q3 (d) order) and the normal deploy;
   8. `scripts/smoke-test.sh`;
   9. `scripts/run-bounded-pipeline.sh`;
   10. `scripts/run-experiment.sh`: experiment approval records `releases/approvals/dev-experiment-<id>.md`, with their required lines;
   11. `scripts/collect-evidence.sh`, then `scripts/archive-evidence.sh`;
   12. `scripts/rollback.sh`: rollback plan, approval, and command;
   13. `scripts/cleanup.sh`: inventory, preservation policy, and confirmation.

   Say for each human-only script that it refuses under Claude Code, and that every human-only script has a `--dry-run` that makes no AWS or network call.
6. **Exit codes.** A table per script (P13-R10), taken from the script headers. Include the shared 0/1/2/3/4 meaning and any script-specific codes.
7. **Timeouts and retries.** A short summary of the policy and a link to the scripts' audit (`scripts/README.md`).
8. **Evidence and the `evidence/` directory.** Small text evidence is committed; binaries never are. List what `collect-evidence.sh` includes and excludes.
9. **First real cloud run per script** (P13-R1).

Write only `docs/reproduce.md`. Use environment variable names only, never values. Use no real account ID; write `<12-digit account id>`. Report `STATUS: COMPLETE` with the list of script-versus-report disagreements you found.
