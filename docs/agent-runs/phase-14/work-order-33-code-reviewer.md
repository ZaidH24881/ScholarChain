# Work order 33: code-reviewer, quick review of the ruling F3 diff only

Scope: the work order 32 changes.
- infra/terraform/environments/dev.tfvars: the `embedding_model_version` value and its comment.
- infra/terraform/variables.tf: description text only.
- infra/terraform/modules/runtime/main.tf: the new child output `query_container_environment`.
- infra/terraform/tests/query-task-env.tftest.hcl: new.
- scripts/check.sh: gate `query-task-env` and header 10c.

Context:
- docs/agent-runs/phase-14/human-rulings.md, "Ruling F3";
- work-order-31-report.md, the independent required-key list from service-engineer;
- work-order-32-infra-engineer.md;
- the code lists in modules/core ConfigLoader.scala: RequiredKeys 257-271, RuntimeRequiredKeys 157-162, EnvBindings 45-136, Reader.str 509-526;
- RuntimeConfigValidation.scala.

Owner's evidence:
- The gate failed before the fix, only on SCHOLARCHAIN_EMBEDDING_MODEL_VERSION (CHANGE_ME), and passes after it.
- A negative mutation (`embedding_provider=Voyage_X`) fails assertion 4.
- check.sh --skip-sbt passes all gates. The orchestrator will rerun it.

Questions:
1. Does the gate extract the required keys and env bindings from the code at check time, robustly? Would it fail closed, or pass vacuously, if the Scala layout changed (for example, empty lists or a renamed object)? Does it cover all 17 keys service-engineer listed?
2. Are the dev values right and sourced correctly? The version ems1-8904872500bf63ee matches the baked vectors. Are the secrets kept as ARNs?
3. Is the gate offline only: mock provider, plan, no state or AWS? Do the mock overrides hide any real failure, for example by making a computed attribute look set when it is not in a real plan?
4. Does the new child output change any root output or resource? Are the predicted plan-08 counts plausible: add=1 change=1 destroy=1, with no Cloud Map, integration or dashboard change?
5. Is the change confined to F3?

Use Grep restricted to *.tf, *.tfvars, *.hcl and *.scala; never read terraform.tfstate*. Return APPROVE or REQUEST_CHANGES with findings (file:line, severity, owner). Be quick.
