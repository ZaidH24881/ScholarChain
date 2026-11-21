# Phase 12, work order 09 report (infra-engineer), recorded by the orchestrator

STATUS: COMPLETE. No refusals, including the chmod on cleanup.sh. No script was executed. No AWS calls.

## Repairs
| Id | Done |
|---|---|
| B08-1 | New variable `deployment_trusted_role_arns`, with no default and validated: `^arn:aws:iam::[0-9]{12}:role/.+$`, refusing `:root` and `*`, and the account must match. The deployment role trusts exactly these ARNs. `plan.sh` resolves the caller's role read-only (`sts get-caller-identity`, then `iam get-role`); `--deployment-trust-role-arn` overrides that. deploy and rollback check that the approved plan carries the value. cleanup reads it from an output. Docs say the role is reserved and unused. |
| B08-2 | New always-created `<p>-loader-task` role and inline policy, with ECS-task trust (`aws:SourceAccount`; `aws:SourceArn` set to `arn:aws:ecs:us-east-2:<acct>:*`, because a narrower value is unsupported per the ECS docs). It is attached to no service. The worker-task role is removed; the gated worker uses the loader role. SQS consume moves to a count-gated `loader_queue` policy. |
| B08-3 | New variables `source_git_sha` and `source_git_clean`, plus an output. `plan.sh` requires `--phase NN` or `--out-dir`. deploy and rollback refuse unless the plan source is clean, and accept HEAD equal to the source SHA or a descendant that touches only `docs/agent-runs/`. Images are built from a `git worktree` of the source SHA. |
| B08-4 | query-task gains `s3:GetObject` on `<b>-reports/reports/*`. |
| Neptune alarm | `neptune_cpu` is above 80% for 30 min (6 x 300 s). `neptune_cpu_sustained` is removed. dev: 6 + 2 = 8 alarms; with the worker, 10. |
| B08-5 | smoke-test.sh: when `SC_SMOKE_API_KEY` and `CLAUDECODE` are both set, it fails with `STEP query FAIL` and sends nothing. |
| B08-6 | A `CheckSteps` Map validates `Name`, `HadoopJarStep`, and `HadoopJarStep.Jar` (present and string) before CreateCluster. An explicit `States.DataLimitExceeded` catch is added. The remaining uncaught paths are documented. PutAutoTerminationPolicy and PutManagedScalingPolicy are not added (see risk 1). |
| B08-7 | The cleanup verify step adds REMAINING checks for DynamoDB, ECR, Cloud Map, alarms, dashboards, log groups, HTTP APIs, VPC links, and state machines. The Cloud Map service gets `force_destroy`. |
| B08-8 | README: the human applies Terraform by running deploy, rollback, or cleanup. |
| B08-11 | `chmod +x` on the 8 scripts; lib/common.sh is untouched. |

## Validation (agent-reported)
- fmt -check: exit 0.
- validate: Success. validate does not need the new variable; plan does.
- `bash -n` and `shellcheck -x`: clean on all 9 files.
- `ls -l scripts`: `-rwxr-xr-x` on the 8 scripts.
- trivy: the same 14 findings, none new.

## Expected plan-02
add=173 change=0 destroy=0 (plan-01 had 172). The difference: the loader role and its policy are added (+2), and `neptune_cpu_sustained[0]` is removed (−1).

New invocation: `scripts/plan.sh --env dev --phase 12 --expect-account <id>`.

## Risks
1. **RunJobFlow permissions.** The Service Authorization Reference lists only RunJobFlow, AddTags, and PassRole. The EMR auto-termination guide says PutAutoTerminationPolicy (and Get and Remove) are needed. If they are needed, the first run fails at CreateCluster, before any cluster exists.
2. If AccountFullAccessRole is recreated, the trust breaks until the next apply.
3. Worktree builds are slower. A SIGKILL can leave stale worktree metadata.
4. Metric-math alarm billing is unverified.
5. Every CLI call is untested live.
