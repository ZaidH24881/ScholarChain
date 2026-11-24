# Work order 32 report: storage-engineer, S3 Vectors reject diagnosis (saved by the orchestrator; condensed; the work order was given in the agent prompt because no file could be written)

STATUS: COMPLETE (read-only; nothing executed).
- Load attempt 01: s3-vectors 322 rejects: researcher 101 (Failed), community 100 of 100 (Partial), path 8 of 8 (Partial), abstract 101 (Failed), topic 12 of 12 by arithmetic (its text was cut at 500 characters, StoreCommands.scala:155). The log holds no reject reason.
- Root cause INFERRED (high confidence): every vector has `institutionIds: []` (S3Vectors.scala:337, 376), an empty filterable list, and PutVectors answers 400 (VECTOR_REJECTED). AWS documentation neither allows nor forbids empty lists. Not excluded: a live index that differs from Terraform, or another 400 common to all vectors. Timing favours VECTOR_REJECTED over EMBEDDING_INVALID (inferred).
- Limits checked against AWS pages (filterable metadata, keys, key length, dimension, batch, overwrite): not the cause. IAM sufficient from source; 403, throttling and sidecar failures would show as Failed(message).
- Fix: omit empty lists; log reject reasons per index; stricter fake; tests. Scala only; the loader runs from the image, so package and deploy. No Terraform, data, or index change. No max-rejects change.
- Missed because the fake accepts empty lists, two tests assert them, and GraphVectorAwsLiveSuite (which records the assumption) did not run.
- Rerun --load-only: all three stores invoked; neptune and dynamodb skipped as COMPLETE (checked); vectors fully compared; no conflicts; loaded=0 counts registry records and does not prove that no vector was written. P15-1-8 not needed.
- Estimate 3 to 3.5 hours elapsed.
Refusals 35 and 36; several multi-pattern searches and one recursive search on a missing path (disclosed).
