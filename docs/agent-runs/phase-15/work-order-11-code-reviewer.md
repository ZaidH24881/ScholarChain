# Work order 11: code-reviewer, Phase 15 prep diff, part 1 (everything outside modules/)

Read common-rules.md, prep-interfaces.md, prompt.md, and the reports of WO 01-05, 10, 16, 17 in docs/agent-runs/phase-15/. Review only: `.claude/hooks/**`, docs/agents.md, infra/terraform `.tf`/`.hcl`/docs, scripts/**, experiments/**, load-tests/**. modules/** is part 2 (later). Never open terraform.tfstate* or plans. Grep over the root or infra/terraform needs a glob or type.

Judge by reading, and treat agent claims as claims. In particular:
1. Guard: any command that became allowed, fail-open path, or bypass; was an existing check weakened?
2. Terraform: container health check validity; Cloud Map and API Gateway path overwrite and throttling; autoscaling; alarms and dashboard; predicted plan 25/3/1; stateful replacement; the Neptune S3 egress rule (is it needed?); IAM sufficiency of the query and loader roles against the actual AWS SDK calls in modules/storage (read-only check the infra agent could not do); model keys in reader tasks.
3. Scripts: human-only guards, approval and budget checks, conditional puts, record write-once, evidence secret screen, deploy/rollback verification, smoke-test results that cannot be mistaken for smoke=full; the spec's "never discard failed runs".
4. run-bounded-pipeline.sh: external-slice exception scope, Spark stage, step 12 record gaps.
5. Experiments: loadgen and derive correctness (percentiles, cap and cooldown, no interpolation), schema vs common.sh validator, manifests' bounds and costs against the ledger ($6, 20 LLM calls), D's ability to show scale-out and scale-in, dishonest or unsupported text.
6. Contract mismatches between WO 02, 05, 10, 16 and prep-interfaces.
Return APPROVE or REQUEST_CHANGES; findings as P15-1-N with severity, file:line, failure scenario, owner. Separate "blocks the prep commit" from "can be carried".
