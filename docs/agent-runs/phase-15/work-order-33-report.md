# Work order 33 report: storage-engineer, S3 Vectors empty lists, edits only (saved by the orchestrator; condensed)

STATUS: BLOCKED-ON (sbt slot). Nothing compiled, formatted or run. Modified under modules/storage: S3Vectors, StoreCommands, fake/InMemoryGraphVectors, scholarchain-store-load.conf (comment), tests EmbeddingWork, S3Vectors, StoreCommands, GraphVectorAwsLive suites. No signature change; VectorMetadata.OptionalListKeys added; version unchanged.
- researcherIds, topicIds, institutionIds written only when non-empty; absent and [] decode to empty; no filter distinguishes them (source reading). Consumers go through fromMap.
- LOAD_DETAIL one line per failed or partial index: reject count per reason and the first reject (at most 500 characters; '=' shown as ':'). LOAD and LOAD_RESULT unchanged.
- Fake refuses empty lists in putVectors; restore unchanged. That refusal encodes the inference: passing fakes are not evidence about AWS.
- Live suite: the two S3 Vectors tests show the AWS error; delete of exactly the three keys in finally, retried, and reported on failure. A killed JVM would leave the vectors.
sbt needed: storage/scalafmtAll; storage/testOnly S3VectorsSuite EmbeddingWorkSuite StoreCommandsSuite; storage/test; rag/test; then the full check.
Human probe (after checks, before any package): `sbt -batch 'storage/AwsLiveTests/testOnly scholarchain.storage.GraphVectorAwsLiveSuite -- *Vectors*'` with SCHOLARCHAIN_AWS_LIVE_ENV=dev, SCHOLARCHAIN_VECTOR_BUCKET, SCHOLARCHAIN_VECTOR_DIMENSION=1024, SCHOLARCHAIN_VECTOR_DISTANCE_METRIC=cosine, exported session credentials, SCHOLARCHAIN_NEPTUNE_ENDPOINT unset. Success = two tests PASSED, 0 skipped. The filter is untested; only the two S3 Vectors tests may run (P15-R18 decision 1).
A passing probe shows the new form is accepted by one index; it does not prove the cause.
Refusal 39 (line ended). Multi-pattern and compound searches disclosed.
