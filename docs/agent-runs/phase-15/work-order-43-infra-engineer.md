# Work order 43: infra-engineer, Track 2 serving switch. PREPARED; start only after 7d shows POLL lines

Read common-rules.md, human-rulings.md (P15-R17, Track 2, 8e confirmation), work-order-27-report.md. Write only infra/terraform/environments/dev.tfvars, and docs/infra-design.md if its text states the old values. No script, sbt, docker, AWS or plan.

1. Set exactly two lines: `query_serving_backend = "aws"` and `semantic_query_vectors = "stored-document"`. Reader backends stay image-standin. Show the git diff: two changed lines.
2. Confirm from the module source that the query task gets what AwsReadSettings needs, that the reader tasks keep image-standin and what the semantic line does to them (WO 27: it reaches the readers, a failed open fails them; say exactly which code path and what would make it fail: RUN_MISMATCH, missing manifest).
3. fmt -check, validate, offline tests (tests that name these values must be deliberate: query-task-env.tftest.hcl needs no change per WO 27; confirm).
4. Predicted cycle 3 counts add=3 change=3 destroy=3, IAM none, stateful none, no SG rule; STOP rules as in WO 27.
5. Report STATUS: BLOCKED-ON (review, full check by the orchestrator).
