# Work order 27: infra-engineer, Track 2 switch (P15-R15 to R17). PREPARED, NOT STARTED

Start only when the orchestrator says D's raw results are committed. Time-box 30 minutes. infra/terraform only, named files; no recursive search, no state, no plan. One simple command per Bash call.

1. `environments/dev.tfvars`: `query_serving_backend = "aws"`, `semantic_query_vectors = "stored-document"`, and correct the comments beside them. Change nothing else. The readers stay `image-standin`.
2. Confirm by reading (and cite file:line): which task definitions change; that the query role and security group allow what the aws-hybrid needs (neptune-db read, S3 Vectors GetIndex/GetVectors/QueryVectors, semantic-context GetObject, artifact-registry reads); that every environment variable AwsReadSettings.from requires is set on the query task (Neptune endpoint, vector bucket, indexes, dimension, embedding identity, table prefix, rag bucket and prefix). Report a missing one as a blocker before anything else.
3. Predicted plan counts against the state after deploy 01: the orchestrator's estimate is add=3 change=3 destroy=3 (three task definition replacements, three service updates). Confirm or correct it, with a reason per resource; stateful 0; IAM none. State any drift from the normalization issue (Phase 14 carry-forward 16).
4. Update tests/query-task-env.tftest.hcl only if it pins the old values, without weakening it. `terraform fmt -check` on changed files, `validate`, the two offline tests.
5. docs/infra-design.md: one paragraph: hybrid (graph Neptune, vectors S3 Vectors, analytics image), disclosures, how to switch back (the two lines, a new cycle).
