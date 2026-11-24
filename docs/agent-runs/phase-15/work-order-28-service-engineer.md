# Work order 28: service-engineer, P15-2-7 test strengthening. PREPARED, NOT STARTED

Start only when the orchestrator says so AND grants the sbt slot (no sbt while the human runs sbt or docker). Time-box 30 minutes. modules/services/src/test only; a production change is not expected: if a test exposes a defect, stop and report it.

1. HybridServingSuite: replace `assert(ports.collaboration != null)` with behavior: with a Neptune fake and a baked graph that hold different coauthors for the same researcher, graph reads, direct coauthors and shortest paths through the hybrid ports return the Neptune data, and the analytics reads return the baked data.
2. A test that `semantic-query-vectors = stored-document` on the hybrid looks vectors up through the AWS stored vectors (not the baked ones), reads the context document from the AWS object port, and fails closed on a run mismatch.
3. Mutation check for 1 and 2: temporarily stop `AwsHybrid.over` replacing `collaboration`, then `vectorSearch`, see the tests fail, restore, confirm with `git diff` that no production line changed.
4. Narrow `services/testOnly` only. Report counts and what is still untested (RagRuntime.ports success path, StoreCommandRunner.execute).
