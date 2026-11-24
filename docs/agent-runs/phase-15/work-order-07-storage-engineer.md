# Work order 07: storage-engineer, loaders, request records, hybrid AWS reads (P0-b, P0-c, P1-a)

Read common-rules.md, prep-interfaces.md (sections 1, 3, 4, 5), plan.md (F-b, F-c, F-g), work-order-06-report.md, and docs/agent-runs/phase-14/work-order-02-report.md first. Time-box 150 minutes. You hold the sbt slot until you report; narrow `storage/testOnly` tasks only. Deliver in this order, so a cut leaves a usable part: A, B, C.

A. Loader and verify library (section 5): composition of the existing DynamoDbManifestLoader, NeptuneBulkLoader and VectorIndexLoader over the AWS adapters, S3 ExportFiles, cache-only embeddings (a miss is a typed refusal; no embedding port is constructed), the COMPLETE gate unchanged, output lines exactly as specified. Bounded concurrency and timeouts; the DynamoDB on-demand ceiling (200 WRU per table) must not exhaust retries. `verify` checks of section 5 (read-only; a new count template only if it is fixed, parameterized and allowlisted). Return exit status values; no `main` (services dispatches).
B. Request records (section 3): typed store over `KeyValueStore` for `query-records`, TTL-as-absent, size refusal, hash check, conditional last-writer-wins, bounded retries. No table or index change.
C. Hybrid AWS reads (section 4): `scholarchain.storage.aws.AwsReads.open` over the Neptune openCypher port, S3 Vectors reader, S3 semantic-context store and DynamoDB pointers; fail closed on run mismatch, missing pointer, or incomplete load; never opens a write path.
D. Extend the AwsLive suites (DynamoDB and S3 Vectors, read-only, loaded run) and tag them AwsLive; the Neptune one is a library check used by `verify-stores` in the VPC.

Tests: fakes and contract tests for each, failing without the change. Report the exact public signatures for rag and services, and the live test command with its environment variable names.
