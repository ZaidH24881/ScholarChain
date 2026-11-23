# Work order 31 report (service-engineer, read-only): required startup configuration, recorded by the orchestrator

STATUS: COMPLETE. No files changed.

## Root cause
infra/terraform/variables.tf:543-546. `embedding_model_version` defaults to CHANGE_ME, and dev.tfvars does not override it. Terraform main.tf:211-248 already sets every other required key.

## Required keys
17 keys exit 1 when missing, blank or CHANGE_ME, before the listener binds (ConfigLoader RequiredKeys 257-271, RuntimeRequiredKeys 157-162):
- environment, region, account ID;
- the raw, curated, graph and rag buckets;
- the Neptune endpoint;
- the DynamoDB table prefix;
- the vector bucket;
- the embedding model ID;
- the synthesis and verification model IDs;
- the reports and logs buckets;
- the embedding provider and the embedding model version.

The format rules run only once every key is present, so the runtime format rules have never run in Fargate.

## Dev embedding identity
The baked vectors and the rebuild report give provider voyage, model voyage-4-lite, version ems1-8904872500bf63ee, dimension 1024. The service never compares the core embedding keys with the data; they are presence and format checks only. The values are set to match for truthfulness.

## Other startup checks
- **Exit 1:**
  - the Secrets Manager GetSecretValue of `api_auth_token`, the only network call at startup; a placeholder or unreachable secret exits 1;
  - the wire-logging guard;
  - the HTTP bind on 8080.
- **readyz 503:**
  - the data index check (full SHA-256 of the ~389 MB baked data before ready);
  - prompts;
  - the run snapshot;
  - ANTHROPIC_API_KEY, read when the runtime opens;
  - the local runtime open, including the writable audit root /tmp/scholarchain/audit.
- **Not read:** VOYAGE_API_KEY. ECS still injects it, so the secret must have a value.

## Risks
1. Nothing after config loading has run in Fargate yet. The next likely failures are the api_auth_token read and a placeholder Anthropic key.
2. /tmp writability for UID 10001 under readonlyRootFilesystem with a bind volume. The local check used a 1777 tmpfs, so it never tested this. Relayed to infra-engineer (work order 32 addendum).
3. The data-index hashing time before ready.
4. Composition.build and Stores.inMemory were not inspected (refusal); low risk, since the same image passed the local check.

Refusals: rows 39-41.
