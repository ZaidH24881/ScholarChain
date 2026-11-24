# Work order 21: code-reviewer, round 2 (repairs) and part 2 (modules, unread scripts)

Read common-rules.md, prep-interfaces.md, review-report.md, reports of WO 06-09, 14, 18, 19, 20. Read-only; never open state or plan files; Grep over the root or infra/terraform needs a glob or type; a refusal ends that line.

A. Verify the repairs of P15-1-1 to P15-1-7, 9, 10, 12 (WO 18, 19, 20). derive.py must match the record fields status, failure {step, reason, exit_code}, run.cluster_may_be_running. Judge the derive.py code by reading (it has never run).
B. modules/** changes: core config; storage (StoreCommands, StoreLoadSettings, RequestRecords, AwsReads, StoreCommandRunner, ActiveRun, OpenCypher, LocalRuntime); rag (Reads, SemanticStage, Pipeline, RetrievalModes); services (SharedRecords, Main, ServingRuntime, Composition, Routes, QueryService). Focus: fail-closed run matching, COMPLETE gate, idempotency, evidence integrity across services, unserved-route leakage, readiness in each role, no paid call in loaders, memory of the loader (about 400 MB of inputs in a 3072 MiB task), the hybrid's ServingRun, tests that would pass if behavior broke.
C. The parts not read in round 1: deploy.sh, rollback.sh, smoke-test.sh, collect-evidence.sh, run-bounded-pipeline.sh, common.sh 795-1160 and 1761 on, guard-dangerous.sh st_* block and zsh scan.
Return APPROVE or REQUEST_CHANGES, findings P15-2-N, with what blocks the prep commit separated from what can be carried, and state what you did not read.
