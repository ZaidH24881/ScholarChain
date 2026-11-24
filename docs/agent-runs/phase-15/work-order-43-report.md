# Work order 43 report: infra-engineer (saved by the orchestrator; condensed)

STATUS: BLOCKED-ON (review, full check). Modified infra/terraform/environments/dev.tfvars (exactly two lines: query_serving_backend "aws", semantic_query_vectors "stored-document"; the second line's trailing comment dropped to avoid realignment, "(Track 1)" became "(Track 2)") and docs/infra-design.md under infra/terraform (section 3, one line replaced by two). Reader backends stay image-standin.
Query task: settings, IAM and network sufficient by reading; StoreSettings read only in part; no s3:ListBucket, so a missing semantic document would read as access denied (inference). Open order: baked data, AwsHybrid.open, AwsReads.open, `served` (Neptune, vector manifest, every index), QueryVectorSource. NO_ACTIVE_RUN, RUN_NOT_COMPLETE, RUN_MISMATCH, AWS_CONFIG or AWS_OPEN_FAILED leave the task live but /readyz 503 for its life; ECS still counts it deployed. A stopped Neptune passes open and readyz.
Readers: the semantic line builds the stored-document source without any store or AWS read; fails only on the template registry, the researcher-profile entry or runtime.retrieval.profile-window; RUN_MISMATCH cannot reach the readers (narrows WO 27). Unused if it opens.
Tests: query-task-env with dev.tfvars 1 passed; dashboard 2; emr-security-groups 1; fmt, validate pass. No test pins the two new values.
Predicted cycle 3: add=3 change=3 destroy=3; IAM, SG, stateful none. STOP rules as WO 27.
Refusal 49: multi-pattern `rg` containing "aws" on two tests ("... is not a read-only AWS operation."), not retried. Process: several Bash calls per batch.
Risks: hybrid memory unmeasured; docs/reproduce.md may be stale; the tree is dirty with two tracked files while the Spark script runs.
