# Phase 12, work order 03 report (infra-engineer), recorded by the orchestrator

STATUS: COMPLETE. Only infra/terraform/** was changed. No refusals. No AWS calls.

## Changes by ruling
- **Q4 (environment):** created `environments/dev.tfvars` with the same cleanup-mode values as before and deleted `course.tfvars`.
  - The environment validation accepts only `dev` or `persistent`.
  - The state key becomes `dev/scholarchain.tfstate`.
  - Docs say that `dev` is the course (cleanup-mode) environment of P12-R3.
- **Q3 (runtime writes):** the query-task role gains two statements.
  - `RuntimeConditionalWrites`: PutItem and UpdateItem on `<p>-query-session` and `<p>-evidence-bundle` only, with `ReturnValues = NONE`.
  - `WriteOnceOversizedItems`: `s3:PutObject` on `<b>-reports/reports/*`, only with `If-None-Match`.
  - IAM cannot require a ConditionExpression; the code enforces one (RuntimeTables.scala:60-73).
  - UpdateItem is granted per Q3 but is unused by the current code.
- **Q2 (cost):**
  - CPU credits cannot be pinned to standard. Neptune T-class instances run in EC2 unlimited mode, and the provider has no argument for credit specification.
  - The CPU-credit risk is documented. Worst case over 72 h: $17.28 at $0.15 per vCPU-hour, or $5.76 at the doc page's $0.05 rate. The expected charge is about $0.
  - A human runbook step, "Stop Neptune when idle", is added to README.
  - The 72 h estimate is $11.53 (high $12.51). With Neptune stopped for 24 h it is $9.44 (high $10.16).
  - The free trial is marked unverified. The prices are marked "to be verified by the human".
- **Q1 (worker):** the worker stays gated off, and the worker-task role is now gated too.
  - `infra-design.md` section 3.1 states how async work and loaders run.
  - Async jobs run in the query-service process (QueryService.scala:18-23, Composition.scala:130, 150-165). The `jobs` role serves only the GET job routes.
  - The storage loaders are library classes with no entry point.
  - `run-bounded-pipeline.sh` implements only the hadoop stage. It creates its own EMR cluster and does not use the state machine.
  - So the loaders have no runner yet.
- **Q1(b) (Step Functions failure paths):**
  - CreateCluster is request-response. The steps run in a Parallel state with a deadline branch.
  - Every failure (`States.ALL`) goes to TerminateAfterFailure, then PipelineFailed.
  - The terminate tasks retry 3 times. Every Fail state has an Error and a Cause.
  - CreateCluster and AddStep are not retried, because they are not idempotent.
- **Drift:** the GSI name `entity-link-by-target` follows the code. `storage-contract.md:217` says `by-target` (owner: storage-engineer).

## Validation (agent-reported)
- fmt -check: exit 0.
- validate: "Success! The configuration is valid."
- trivy with dev.tfvars: the same 14 accepted findings, none new.
- Expected plan: add=172 change=0 destroy=0. Identity drops from 11 to 9 because the worker role and its policy are gated.

## Agent-raised risks and human items
1. The success signal is a branch Fail named "StepsComplete", so it appears in the ERROR log of every successful run.
2. StopExecution and the execution timeout cannot be caught. In those cases the cluster ends by idle auto-termination.
3. The first step's timeout also covers cluster start-up.
4. Terminating a cluster that already ended in TERMINATED_WITH_ERRORS may end in TerminateFailed.
5. **Human ruling needed:** `iam:CreateServiceLinkedRole` for AWSServiceRoleForEMRCleanup is not granted. If the account has never run EMR, the first execution may fail at CreateCluster, leaving nothing running.
6. CPU-credit cost is bounded only by usage.
7. UpdateItem is granted but unused.
8. The loaders have no runner. Phase 14 must decide where they run.
