# Phase 12 repair log

Round 1 rerun evidence (orchestrator, 2026-11-20, after WO 09 and WO 10):
- `terraform fmt -check -recursive infra/terraform`: OK.
- `terraform validate`: "Success! The configuration is valid."
- `bash -n` on all 9 shell files: OK.
- `shellcheck -x`: clean.
- `ls -l scripts`: 8 scripts are `-rwxr-xr-x`.
- `validate-agent-files.sh`: rc 0, 296 hook tests passed, 465 shell-level passes, 0 failures.
- Plan-02: pending (human).
- Re-review: pending.

| Id | Sev | Owner | Round | Work order | Status |
|---|---|---|---|---|---|
| B08-1 deployment trust is the account root | major | infra-engineer | 1 | WO 09 | repaired (named role ARN variable, validated); awaits plan-02 and re-review |
| B08-2 no loader principal | major | infra-engineer | 1 | WO 09 | repaired (`<p>-loader-task` role, ECS-task trust, attached to no service); awaits plan-02 and re-review |
| B08-3 plan evidence blocks deploy | major | infra-engineer | 1 | WO 09 | repaired (source SHA in the plan; only `docs/agent-runs/` may differ; worktree build); awaits re-review |
| B08-4 reports GetObject | minor | infra-engineer | 1 | WO 09 | repaired |
| B08-5 paid smoke query under agents | minor | infra-engineer | 1 | WO 09 | repaired (FAIL under CLAUDECODE) |
| B08-6 Step Functions input shape | minor | infra-engineer | 1 | WO 09 | repaired (CheckSteps Map, DataLimitExceeded catch) |
| B08-7 cleanup verify coverage | minor | infra-engineer | 1 | WO 09 | repaired |
| B08-8 README and WO 06 counts | minor | infra-engineer / orchestrator | 1 | WO 09 | repaired |
| B08-9 env-required column | minor | factory-engineer | 1 | WO 10 | repaired (constitutional; ratified at the gate) |
| B08-10 stale refusal text | minor | factory-engineer | 1 | WO 10 | repaired (constitutional; ratified at the gate) |
| B08-11 scripts not executable | minor | infra-engineer | 1 | WO 09 | repaired (orchestrator confirmed the modes) |
| Neptune alarm form | ruling | infra-engineer | 1 | WO 09 | done (the existing alarm retuned to 30 min; the second alarm removed) |

## Round 2 (review WO 13: REQUEST_CHANGES; repairs WO 14 and WO 15; re-review WO 16: APPROVE)
Rerun evidence (orchestrator, after WO 14 and WO 15):
- `validate-agent-files.sh`: rc 0, 334 hook tests, 528 shell-level passes, 0 failures.
- `bash -n` and `shellcheck -x` on all scripts: clean.
- `terraform fmt -check`: OK.
- No Terraform change, so plan-02 is final.

| Id | Sev | Owner | Round | Work order | Status |
|---|---|---|---|---|---|
| B13-1 release-tree text in the control plane | major | factory-engineer | 1 | WO 14 | FIXED (WO 16 verified) |
| B13-2 CLAUDECODE tampering | minor | factory-engineer | 1 | WO 14 | FIXED for the listed forms (WO 16); the residue is B16-2 |
| B13-3 bootstrap image text | minor | infra-engineer | 1 | WO 15 | FIXED (WO 16 verified) |
| B13-4 rollback plan gate | minor | factory-engineer | 1 | WO 14 | FIXED (WO 16 verified) |

## Round 3 minors (WO 16, APPROVE): not repaired; carried forward pending a human decision
B16-1, B16-2, B16-3, B16-4 (factory-engineer). See `carry-forward.md`.

Not repaired (contract wording, owner storage-engineer): `storage-contract.md:217` (`by-target`) and `:124` ("project KMS key"). Carry forward to Phase 14 unless the human rules otherwise.
