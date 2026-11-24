# Phase 15 human rulings

The rulings P15-R0 to P15-R8 are in prompt.md (verbatim). Later rulings are appended here verbatim with their UTC date.

## Orchestrator interpretation notes (corrections welcome at any stop)
- N1. F-b: the Neptune half of the P1-a live evidence is an in-VPC `verify-stores` task, because the Mac cannot reach Neptune. DynamoDB and S3 Vectors use `sbt storageAwsLive` from the Mac.
- N2. F-f: the ER step of Experiment A runs locally between the two EMR runs with the recorded adjudications; no LLM call.
- N3. F-g: vector retrieval uses stored document vectors as the query vector (Voyage $0).
- N4. Container Insights stays off; the four free sources in plan.md are the task-count evidence (P0-b allows this with the justification stated).
- N5. `aws` backend is hybrid per P15-R1 P1-a ("everything else may stay on the baked data").
- N7. Experiment A uses the current er-v4 policy; run-038f... (the loaded and served run) used er-v3, which current code cannot reproduce. P15-R1 P0-d asks for comparison "where the inputs match": the Hadoop stage is compared on record counts and counters, the Spark stage is reported as a different-policy run, with the difference explained. Serving and the loaded stores stay on run-038f....
- N8. Finding C1 (WO 13): evidence and explain records expire after 3600 s. Orchestrator choice within the rulings: no TTL change; a fresh smoke query right before D and before F supplies live IDs (about 11 of the 20 allowed queries in total).
- N6. Evidence, explain and query records go to DynamoDB (existing table) so that the evidence service can be stateless (P0-b).
