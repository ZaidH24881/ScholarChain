# Work orders 32 and 33 (infra-engineer fix; code-reviewer APPROVE), recorded by the orchestrator

## Fix (work order 32)
- **Root cause**, agreeing with service-engineer (work order 31): `var.embedding_model_version` defaults to CHANGE_ME and dev.tfvars did not set it.
- **Fix:** dev.tfvars `embedding_model_version = "ems1-8904872500bf63ee"`. All 6039/6039 baked vectors and the rebuild logs carry that version, with provider voyage and model voyage-4-lite. The local container check passed only because it supplied dummy values (`example-embedding-v1`).
- **Key cross-check:** the 17 required keys match service-engineer's list. All the others were already wired from Terraform resources and variables. Secrets stay as ARNs.
- **New gate `query-task-env`** (infra/terraform/tests/query-task-env.tftest.hcl, check.sh 10c):
  - mock provider, plan;
  - extracts RequiredKeys, RuntimeRequiredKeys and EnvBindings from ConfigLoader.scala at check time;
  - asserts every key is present in the rendered query container env, with no blank or CHANGE_ME value;
  - applies the runtime format rules, with the patterns read from the code.

  It failed before the fix, only on SCHOLARCHAIN_EMBEDDING_MODEL_VERSION. It passes after the fix, and the negative mutation fails.
- **Other files:** a child-only output `query_container_environment` in runtime/main.tf (root outputs stay 44); description text in variables.tf.
- **Predicted plan 08:** add=1 change=1 destroy=1 (the task definition replaced, the service in place). No Cloud Map, integration or dashboard change.

## Orchestrator check
`/bin/bash scripts/check.sh --skip-sbt`: all gates OK, including query-task-env ("Success! 1 passed, 0 failed.") and dashboard-shape 2/0. No Scala changed.

## Review (work order 33)
APPROVE. Minor findings, carried to Phase 15 (infra-engineer):
- P14-G-1: the `Vector\(([^)]*)\)` capture stops at a `)` inside a list, for example a comment. Keys after it would be dropped without notice.
- P14-G-2: only string literals are extracted, so a required key written as a constant reference would be missed. Pin the expected count against a core test.

## Open, outside F3: the /tmp audit-root writability
- The task has readonlyRootFilesystem = true and an empty task volume at /tmp, and runs as UID 10001.
- AWS bind-mount docs: a volume gets the image directory's contents and ownership only when a Dockerfile `VOLUME` path equals `containerPath`; otherwise it is "0755 and the owner as root". The Dockerfile has no VOLUME and creates nothing under /tmp.
- So the runtime most likely cannot create /tmp/scholarchain/audit, and the task would be healthz 200 but readyz 503.
- The fix is in docker/** (owner build-engineer): before `USER`, create /tmp/scholarchain/audit owned by 10001 and set /tmp to 1777, then add `VOLUME ["/tmp"]`.
- Escalated to the human, because it is outside ruling F3.

Refusals in work order 32: rows 42-45, including a guard internal error (`ARGS[@]` unbound at guard-dangerous.sh:1269) for factory-engineer.
