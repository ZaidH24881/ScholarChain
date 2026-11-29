# Work order 02 report (documentation-engineer), received 2026-11-26

Saved by the orchestrator from the agent's final report.

STATUS: COMPLETE
FILES CREATED: docs/architecture.md, docs/data-lineage.md, docs/threat-model.md, docs/service-limits.md, docs/evaluation.md (entry page, P17-R3), reports/final-report.md.
FILES MODIFIED: none. The agent made 3 corrective Edits to its own new files.

Link check (inline python3 -I): 336 relative links, 1 missing: ../docs/deliverables.md, which WO 01 is writing. The other 10 links are https links to the aws-docs pages listed below.

Refusals: refusals.md rows 8 (the guard crash at line 1176, hit again) and 9 (the executable-location false positive). Neither was retried.

aws-docs pages re-verified on 2026-11-25:
- s3-vectors-limitations
- s3-vectors-regions-quotas (us-east-2 listed)
- http-api-quotas (30 s maximum integration timeout)
- emr-spark800-release
- neptune engine-releases-1.4.8.1
- neptune instance-types
- ecs-arm64
- ecs task_definition_parameters
- dynamodb Constraints (400 KB item)

The Anthropic and Voyage values come from committed config only; they were not re-verified.

Findings (from the records):
- Deploy 03 does not use the DynamoDB service-jobs or idempotency-keys tables. Jobs and idempotency keys are in memory (Composition.scala Stores.inMemory; Main.scala). Only query-records is used, for evidence and explain (request_records = "dynamodb").
- The recorded EMR runs did not use the Step Functions state machine. run-bounded-pipeline.sh calls `emr create-cluster` directly (step 10).
- The smoke-03 question text is not stored, only questionHash sha256:289874f0…. The text was rebuilt from the template at scripts/smoke-test.sh:403, and the documents say so.
- The traced lineage example is the Mengying Zhao – Zhiping Jia edge (ev:f32e9696…, ce:a9af81dc…), because none of the 40 rows of p16-graph-provenance.csv involves her. In smoke 03 the claim citing that evidence (c7) was removed under R10.
- Sizes are below both the spec and the instructor guidance:

  | | Actual | Spec | Guidance |
  |---|---|---|---|
  | Works | 5,421 | 100,000 | about 10,000 / 50,000 |
  | Edges | 108,091 | 1,000,000 | |
  | Vectors | 6,039 | | 10,000 |
  | Benchmark questions | 23 | 30 | |

  The final report states this.
- Cumulative cost estimate: about 14.7 USD AWS to 2026-11-26T02:40Z (about 11.0 + 3.72, from the Phase 17 ledger rows). Labelled as an estimate.

NOT RECORDED (marked in the text):
- DBLP keys and Hadoop output per record for the traced edge.
- The reason for the slice size and for using 23 questions.
- The time spent on ER labelling.
- Whether the S3 Vectors indexes are CLASSIC or ENHANCED.
- Commit signing.
- The Phase 17 live, dry-run and teardown outputs (not yet run).
- Individual test names (refusal 8).

Carry-forwards:
- CF-4 (factory-engineer): the guard crash at line 1176.
- CF-5 (factory-engineer): the `rg -o` false positive.
- A later documentation work order: update final-report sections 21 (cost) and 26 (reproduction and cleanup) after the live session and teardown.
