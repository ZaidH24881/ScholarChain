# Log-group export decision before teardown (scripts/cleanup.sh, policy 3)

Decision (human, 2026-11-26): **keep the log groups**. `scripts/cleanup.sh` runs with `--keep-log-groups` (C4 in live-session-sheet.md, option b). The project log groups are not deleted. They expire by their 7-day retention and are not counted as REMAINING. No export with `scripts/archive-evidence.sh --export-metrics` is made.

Reason: the decision is not destructive and costs almost nothing. The graph and evidence startup lines are NOT RECORDED elsewhere (deploy 03 report, section 5), and keeping the logs leaves them readable until retention ends.

Consequence for the post-teardown inventory: `aws logs describe-log-groups` is expected to list the scholarchain log groups until they expire. That is not a teardown failure.

## Outcome (2026-11-29): the decision was not carried out. All four log groups were deleted.
The paragraph above was wrong. The four project log groups are Terraform-managed, and `terraform destroy` deleted them before `--keep-log-groups` had any effect:
- the destroy plan lists them as "will be destroyed" (teardown-2.txt:4916, 8461, 8482, 9923):
  - module.neptune.aws_cloudwatch_log_group.audit
  - module.runtime.aws_cloudwatch_log_group.this["api_access"]
  - module.runtime.aws_cloudwatch_log_group.this["query"]
  - module.workflow.aws_cloudwatch_log_group.pipeline
- they were destroyed in the terraform-destroy step (teardown-2.txt:11211-11412): /aws/vendedlogs/states/scholarchain-dev-emr-pipeline, /scholarchain/dev/ecs/query, /scholarchain/dev/apigw/access and /aws/neptune/scholarchain-dev-graph/audit;
- in the remove-leftovers step, the keep message lists none (teardown-2.txt:11458: "the project log groups are kept and expire by their retention: " followed by nothing), because none were left;
- the post-teardown inventory (2026-11-29T10:04:30Z) finds no log group under /scholarchain, /aws/neptune/scholarchain or /aws/vendedlogs/states/scholarchain (post-teardown-inventory.txt).

`--keep-log-groups` covers only the leftovers step of scripts/cleanup.sh, not the Terraform-managed log groups. The log data are lost, and no export was made. This includes the graph and evidence startup lines, which were already NOT RECORDED.

Who missed it:
- infra-engineer's C4 text (WO 03) and the orchestrator's decision record and sheet claimed the groups would be kept. The orchestrator did not check this against the destroy inventory. This is orchestrator error E-3.
- The human's review of cleanup-list-only.txt before C4 also did not catch it. The destroy plan in that inventory names the log groups.

Repair log: row T-3. Carry-forward CF-15.
