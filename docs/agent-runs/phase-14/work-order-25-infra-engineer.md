# Work order 25: infra-engineer, fix the dashboard body and analyse the deploy-03 failure (ruling F1)

Authority: docs/agent-runs/phase-14/human-rulings.md, "Ruling F1". Read it; it is binding. Speed matters, because Neptune and the NAT are billing now. Keep the diff minimal.

## Inputs
- docs/agent-runs/phase-14/deploy-03.txt, the human-recorded log of the failed apply. Read it with `Read`.
- infra/terraform/modules/observability/main.tf, around line 395, and whatever renders the dashboard body.
- docs/agent-runs/phase-14/plan-normalized-03.txt and plan-summary-03.txt, for the planned resource list (text files; never read a .tfplan file).

## Tasks
1. **Fix the dashboard body** (F1 item 1).
   - Every widget's `metrics` must be an array of arrays: `[namespace, metric name, dim name, dim value, ..., optional trailing options object]`. Fix this for every widget, not just widget 2; AWS reported 24 validation errors.
   - Check expression and search entries, and the `region`, `stat`, `period` and `view` fields, against the CloudWatch dashboard body structure reference. Use the aws-docs MCP.
   - Keep the content the elasticity evidence needs: ECS CPU, memory and running task count; API latency and errors; Neptune CPU; NAT.
   - Change nothing else in Terraform.
2. **Offline validation test.** Add a check.sh gate that renders the dashboard JSON offline and asserts the shape for every widget, with no AWS call.
   - A suitable route is `terraform console`, or `terraform plan` against a local state. Pick whatever already works in check.sh without credentials, for example evaluating the module's `jsonencode` input through a test fixture, or extracting the body into a `templatefile` or local that can be rendered offline.
   - It must fail on the current (broken) shape and pass on the fixed one. Show both runs.
3. **Failure analysis** (F1 item 2).
   - From deploy-03.txt, list exactly which planned resources were created, which failed, and which were NOT created (skipped after the error). Base this on the "Creation complete" lines compared with the plan-normalized-03 create list, with each address given.
   - Predict the plan-04 counts at the new commit: creates, updates in place, destroys and stateful changes.
   - Say explicitly whether the image tag change (a new commit means a new tag) makes the task definition or service an update in place or part of the not-yet-created set. Also say whether anything already created would be replaced.
   - Flag every created resource that the new plan would touch.
4. **Checks.** Run `bash -n` and `shellcheck -x` on changed scripts, `terraform fmt -check` and `terraform validate`, then `/bin/bash scripts/check.sh --skip-sbt`, and paste the exact output.
5. Do not run plan.sh against AWS or any human-only script, do not run any AWS command, do not read Terraform state or the state backup, and do not commit. A refusal ends that line of work. Report: STATUS, files, diff summary, the failure analysis, the predicted plan-04 counts, and the commands with their output.
