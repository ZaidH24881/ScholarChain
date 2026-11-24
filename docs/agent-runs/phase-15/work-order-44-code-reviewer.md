# Work order 44: code-reviewer, round 8 (Track 2 switch)

Read common-rules.md, human-rulings.md (P15-R17, Track 2), review-report.md, work-order-27-report.md, work-order-28-report.md, work-order-43 order and the infra-engineer's report pasted by the orchestrator. Read-only; Grep over infra/terraform only on named files.

1. dev.tfvars: exactly two values changed; reader backends stay image-standin; no test needs or hides the change.
2. Independent trace: variable to task-definition environment to ServingRuntime/Main (which code opens the aws hybrid, what it reads at startup, which AwsRefused reasons make it unready, what the semantic line does on query and reader tasks). Task role permissions and network paths for Neptune (8182, SG), S3 Vectors and S3 for the query task: by reading, sufficient or not. The load's state: COMPLETE for run-038f..., VERIFIED twice.
3. Request-time bounds: 15 s sync deadline, Neptune query timeout, number of registry reads per graph read, memory 3072 MiB hybrid: what a slow path or failure shows to a caller (D and the smoke had one 504).
4. What cannot be tested before the deploy, and what the operator checks first (startup log line, readyz, semanticItems).
5. Rollback: two lines back and another cycle; nothing partially applied.

Verdict APPROVE or REQUEST_CHANGES, findings P15-9-N, what was not read.
