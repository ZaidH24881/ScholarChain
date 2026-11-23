# Work order 32: infra-engineer, the query task definition must carry every required startup key (ruling F3 items 1, 2 and 4)

Authority: docs/agent-runs/phase-14/human-rulings.md, "Ruling F3". Read it; it is binding. AWS resources are billing and the service has 0 running tasks, so be quick and keep the diff minimal.

## Inputs
- docs/agent-runs/phase-14/deploy-07.txt (the failed verify).
- infra/terraform/modules/runtime/ (the query task definition environment and secrets) and its root wiring.
- The service code, read only: modules/core ConfigLoader, ServingConfig and reference.conf; modules/rag RuntimeConfig; modules/services Main and ServingRuntime.
- docs/agent-runs/phase-14/local-container-check.md and human-local-container-check.txt, for the variables docker run supplied by hand.
- The rebuild log values: provider=voyage, model=voyage-4-lite, version=ems1-8904872500bf63ee. service-engineer is producing an independent required-key list in parallel (work order 31); the orchestrator will cross-check.

## Tasks
1. **Derive the required-key list from the code.** List every key that refuses blank, CHANGE_ME or missing at startup in image-standin mode, with file:line of each refusal. Do not work from memory.
2. **Set every required key in the query task definition** with the real dev values:
   - The embedding provider, model ID and version must match the baked vector data. Confirm the version against the data and config, read only, from the stand-in store metadata or the data index, and explain where the value comes from.
   - The synthesis model is claude-haiku-5-5 (D11; already wired? check).
   - Buckets, table prefix, Neptune endpoint, the vector bucket and the index come from Terraform resources or outputs, not literals.
   - Secrets stay as Secrets Manager ARNs in `secrets`.
   - Values that are not resource attributes go in variables with dev values in dev.tfvars, following the existing pattern.
3. **Offline gate in check.sh.** A terraform test with a mock provider renders the query task definition's container environment and asserts:
   - it covers every required key in a list;
   - no value is blank or CHANGE_ME.

   Use a mock provider plan of the runtime module, or whatever works offline. The list must come from the code's own list. If the code has no machine-readable list (for example, every env name bound in reference.conf whose default is CHANGE_ME or blank), make the gate extract it from reference.conf at check time: grep the `${?SCHOLARCHAIN_...}` bindings whose value is CHANGE_ME or blank. Do not use a hand-copied list. If that extraction is impossible, say why, and propose the code-side list for the module owner. Do not edit modules/**.

   Show the gate failing on the current task definition and passing after the fix.
4. **Predict the plan-08 counts.** The ruling expects add=1 change=1 destroy=1: the task-definition replace plus the ECS service in place, with no Cloud Map, integration or dashboard change. Note anything else that would change.
5. **Checks.** `terraform fmt -check`, `terraform validate`, the terraform tests, and `/bin/bash scripts/check.sh --skip-sbt` in plain form, with no redirect into a temporary file.
6. Do not run plan.sh or any AWS command, and do not commit. Never read terraform.tfstate* or .tfplan files: restrict every recursive search to `*.tf`, `*.tfvars`, `*.hcl` or named files. A refusal ends that line of work.
7. Report: STATUS, the required-key table, the values and their sources, files, diff, the gate before and after, the predicted counts, and the commands with output.
