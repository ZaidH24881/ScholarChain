# Phase 12, work order 14 report (factory-engineer), recorded by the orchestrator

STATUS: done. The agent reported BLOCKED-ON, but the only owner is the human, for constitutional ratification and the open decisions below. No refusals. The full diff against the pre-edit copies is in `work-order-14-diff.txt`.

## Repairs
- **B13-1 (major).**
  - A new "Release tree rule (B08-3)" bullet under the script-authority table in `docs/agents.md`: HEAD is the plan's `source_git_sha`, or a descendant whose commits and net diff touch only `docs/agent-runs/`; dirty or untracked files are allowed only there; the image is built from a worktree of the approved SHA.
  - The following now point to that rule: the deploy-engineer law 1 and procedure step 2, `/deploy` gate 6 and its work orders, `/rollback` gate 6, and the ownership, routing, and human-gate rows.
  - Read-only checks: `git rev-parse HEAD`, `git status --porcelain`, `git log --format=%H HEAD..<sha>` (the ancestry check), `git log --name-only --format= <sha>..HEAD`, and `git diff --name-only <sha> HEAD`.
  - `git merge-base` is not used, because the guard's operator allowlist refuses it.
  - `/run-pipeline` gate 4 states that `run-bounded-pipeline.sh --execute` needs a fully clean tree.
- **B13-4 (minor).** `/rollback` adds:
  - gate 5: the human-run rollback plan, its sha256, the target SHA, and the account, with a plan that changes only the ECS task definition and service;
  - a "Human step: rollback plan" (`scripts/plan.sh --env <env> --phase <NN> --image-tag <earlier sha> --expect-account <id>`);
  - the exact `rollback.sh --env --to-sha --plan-file --plan-sha256 --expect-account` command.
  
  The orchestrator confirmed that `plan.sh` accepts `--expect-account` (plan.sh:63, :97), which resolves the agent's open decision 2.
- **B13-2 (minor).** A new `guard-dangerous.sh` rule for every writer, matching the whole command text, so wrappers do not hide it. It refuses:
  - `unset`, `env -u`, `--unset`, `-uNAME`;
  - any assignment or declaration of `CLAUDECODE`;
  - `unset -m` and `typeset -m`;
  - `env -i`, `env -`, `--ignore-environment`, and `exec -c`.
  
  Coverage: 48 new validator probes (including behind `nice -n 5` and `timeout 5`) and message-checked hooktest cases. New known limitation 18 covers the false positives and what is not seen.

## Validation (orchestrator re-run)
`validate-agent-files.sh` exited 0: "hooktest summary: 334 passed, 0 failed" and "528 shell-level passes, 0 shell-level failures". `bash -n` and `shellcheck` are clean on the scripts, and Terraform fmt is OK.

## Open decisions for the human
1. Add `git merge-base` to the deploy-engineer read-only git allowlist? That would widen a fence. The `git log HEAD..<sha>` equivalent is used today.
2. Ratify or narrow the breadth of the B13-2 rule. It covers more forms than the work order listed, with the false positives listed in limitation 18.
3. `infra-engineer.md` law 6 says "refuse dirty trees before deployment". Align it with the release tree rule in a later amendment, if wanted.
4. Ratify the full constitutional change set (WO 02, 07, 10, 12, 14) and restart the session.
