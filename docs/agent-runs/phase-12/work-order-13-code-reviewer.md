# Phase 12, work order 13: re-review of the repaired infrastructure diff against plan-02 (fresh context)

Owner: `code-reviewer` (read-only)
Issued by: orchestrator, 2026-11-20. Authority: `prompt.md` (Gate, P12-R10), `human-rulings.md`, `human-rulings-02.md`, `human-rulings-03.md`, `human-rulings-04.md`, `review-report.md` (round 1).

## Evidence
- Plan-02: `docs/agent-runs/phase-12/plan-output-02.txt` (6,481 lines) and `plan-summary-02.txt`.
  - Summary: status OK; add=173 change=0 destroy=0; 0 stateful deletes; plan sha256 `824e9ec7…`.
  - The deployment trusted role is `arn:aws:iam::653749717498:role/managed/AccountFullAccessRole`.
  - Git dirty is true and `source_git_clean` is false; both are expected for an uncommitted review plan.
- The orchestrator confirmed that no file under `infra/terraform` (excluding `.terraform/` and `plans/`) changed after plan-02. The plan ran at 2026-11-21T02:12:23Z (20:12:23 CST); the last edit was 19:13:13 CST.
- Orchestrator re-verification after the last change:
  - `terraform fmt -check`: OK.
  - `validate`: Success.
  - `bash -n`: OK on all 9 shell files.
  - `shellcheck -x`: clean.
  - `settings.json`: valid JSON.
  - `validate-agent-files.sh`: rc 0, 296 hook tests, 480 shell-level passes, 0 failures.
- check-01 (`check-01-evidence.txt`): the full sbt check passed (1809 tests, 0 failed). No Scala, build, or test source changed in Phase 12.

## Scope (read every file)
Same as WO 08 (`work-order-08-code-reviewer.md`, Scope): all of `infra/terraform` (except `.terraform/` and `plans/`), all of `scripts/`, the constitutional files (`CLAUDE.md`, `docs/agents.md`, `.claude/agents/*`, `.claude/commands/*`, `.claude/hooks/*`, `.claude/settings.json`), the contracts for the drift check, and the work order 09 to 12 reports.

## Required
1. **Verify each round-1 finding B08-1 to B08-11 against the current source and plan-02:** fixed, partly fixed, or not fixed, each with file:line evidence. Pay particular attention to:
   - **B08-1:** the deployment trust in plan-02 names exactly the role ARN, has no `:root` and no `*`, and the variable validation refuses both.
   - **B08-2:** the loader role exists in plan-02; it holds the DynamoDB, S3 Vectors, and Neptune loader actions on named resources only; it has no runtime, deployment, secret, ECS, ECR, or IAM powers; query-task has no loader actions.
   - **B08-3:** the deploy.sh and rollback.sh commit and worktree logic is correct. Look for ways it could deploy uncommitted code or code other than the plan's SHA, and check the edge cases: merge commits, renames, untracked files.
2. **Re-check the human's items (a) to (d) against plan-02.**
3. **Check the new changes:**
   - WO 11 `SetAutoTerminationPolicy`: scope and condition key.
   - WO 12:
     - the script-authority rows for run-experiment and archive-evidence (`none`);
     - the settings.json denies (forms covered, and nothing weakened by removing the 15 ask entries);
     - the narrowed deploy-engineer wording;
     - consistency across `docs/agents.md`, `CLAUDE.md`, the role files, and the commands.
   - Neptune alarm retune: CPUUtilization above 80% for 30 minutes; at most 10 alarms in total, including the target-tracking alarms.
4. **Gate re-check:**
   - no unexplained stateful destroy or replacement;
   - IAM scoped to real resources and actions;
   - no public buckets or databases;
   - bounded default capacity;
   - no secrets in source or in `plan-output-02.txt`;
   - P12-R5 drift (known carry-forwards: `storage-contract.md:217` and `:124`).
5. Report any new defect introduced by the repairs.

## Report
Return APPROVE or REQUEST_CHANGES. Then give:
- the B08 status table;
- findings with an id (`B13-n`), severity, file:line, owner, and a suggested fix;
- an explicit answer to (a) to (d) for plan-02.

Mark every finding verified or unverified.
