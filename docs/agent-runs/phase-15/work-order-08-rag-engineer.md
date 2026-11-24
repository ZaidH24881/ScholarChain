# Work order 08: rag-engineer, port-typed reads, stored-document vectors, retrieval modes (P1-a, P1-b)

Read common-rules.md, prep-interfaces.md (sections 1, 4), plan.md (F-g), work-order-07-report.md first. Time-box 90 minutes. You hold the sbt slot until you report (narrow `rag/testOnly`).

1. `LocalRuntimeReads` (rag/runtime/Reads.scala) takes the port types from storage instead of the concrete LocalRuntime, so the hybrid `aws` reads and the image-standin share one implementation. No behavior change for the standin (existing tests stay green).
2. `QueryVectorSource.storedDocument`: the query vector of a subject is its stored vector. The current trait signature has only the question and kind; the resolved subject IDs are not passed. Extend it minimally. Choose per kind only what the index supports; a missing stored vector is `None` (index skipped), recorded in the semantic output; never an embedding call. Self-hits (the subject's own unit) must be handled and documented. Behind `services.runtime.semantic-query-vectors`.
3. Retrieval-mode tool for Experiment E: given the fixed question list (at most 10, from experiments/manifests/e-retrieval-modes.json or your own list reported back), run graph-only, vectors-only and fused retrieval with NO LLM call and print per question: IDs retrieved, gold overlap where gold plans exist (prompts/benchmark/collab-benchmark-v2.json), and latency per mode. The query plan must come from the gold plans, not the LLM. Report the gold fields used. It runs over whichever reads are live (image-standin locally, aws-hybrid in the VPC); print which. Give a main class and the exact human command.
4. Confirm the workflow still passes the benchmark rules; tests for each change that fail without it.
Report the signatures services will call.
