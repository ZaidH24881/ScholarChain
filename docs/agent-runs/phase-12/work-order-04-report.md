# Phase 12, work order 04 report (infra-engineer), recorded by the orchestrator

STATUS: COMPLETE. No script was executed. No AWS or Terraform command was run.

## Files
- **Created:** `scripts/lib/common.sh`, `plan.sh`, `deploy.sh`, `rollback.sh`, `smoke-test.sh`, `cleanup.sh`, `check.sh`, `package.sh`, `scripts/README.md`.
- **Modified:** `scripts/run-bounded-pipeline.sh`, `scripts/config/bounded-pipeline.dev.example.conf`.
  - Added the CLAUDECODE refusal.
  - `--profile` removed; the script uses exported temporary credentials and refuses `AKIA` keys.
  - `--cost-ledger` is required, with a budget step against the $24 project cap and the $8 per-run cap.
  - New `--terraform-outputs` flag.
  - Three EMR security-group keys are now required, and the managed-policy tag is added.

## Validation (agent-reported)
`bash -n` passes on all 9 shell files. No refusals. `shellcheck -x` 0.11.0 is clean on all 9 files, with each inline disable reasoned.

## Design choices
- **plan.sh:** pins `allowed_account_ids` to the caller account and uses `-no-color` (colour codes only; no lines are filtered). It runs `init -lockfile=readonly`.
- **deploy.sh:**
  - The first deploy is a two-step bootstrap: a targeted ECR-only plan, applied with `--bootstrap-ecr`, then the image push, then the full plan.
  - It refuses a stateful delete or replace unless `--allow-stateful-destroy` is passed.
- **rollback.sh:** allows only an ECS service update and an ECS task definition create or replace.
- **cleanup.sh:**
  - Prints the inventory and a saved destroy plan, then applies exactly that plan. `--list-only` stops after the inventory.
  - Terminates EMR clusters first.
  - Inventories the Spark checkpoints from `_run-summary.json`.

## Risks raised
1. **Human ruling needed (P12-R7 conflict).** The CLAUDECODE refusal covers deploy, rollback, run-bounded-pipeline, cleanup, and also check.sh and package.sh. So no agent can run them, even though the script-authority table names agent executors for all of them except cleanup.sh.
2. **Terraform gap.** The EMR security group IDs are not in the outputs. Fixed in WO 05.
3. **Terraform gap.** The state machine's cluster tags may lack `for-use-with-amazon-emr-managed-policies=true`. Fixed in WO 05.
4. With `init -lockfile=readonly`, init needs lock hashes for the human's platform. The lock was created on this Mac.
5. Rollback allows the delete half of a task definition replacement.
6. Every CLI flag and query is untested live. Phase 14 is the first real run.
7. **Manual action.** The cost ledger needs a `CUMULATIVE_AWS_SPEND_USD=<decimal>` line.
