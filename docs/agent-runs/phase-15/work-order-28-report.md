# Work order 28 report: service-engineer, edits only (saved by the orchestrator; condensed)

STATUS: BLOCKED-ON (sbt slot). Modified modules/services/src/test/.../HybridServingSuite.scala only (2 tests added, the non-null assertion removed). Not compiled, formatted, run, or mutation-checked.
- Test 1: different Neptune and baked data; graph reads, coauthors, directCoauthors, shortestPaths, pairEdge must be Neptune's; analytics baked; the baked graph fake receives no query.
- Test 2: stored-document on the hybrid uses AWS vectors and AWS documents; RUN_MISMATCH three ways. Does NOT prove the Main.scala line that picks the AWS stored vectors.
Expected, unverified: dropping `collaboration` fails test 1; dropping `vectorSearch` fails test 2.
Still untested: RagRuntime.ports success path, StoreCommandRunner.execute, hybrid ranking and neighbourhood reads.
sbt needed, one at a time, after WO 33 settles: services/Test/scalafmt; testOnly HybridServingSuite; two mutated runs; restore plus `git diff --stat -- modules/services/src/main` empty; HybridServingSuite and ServingStartupSuite.
## sbt round (fresh context, 2026-11-24): BLOCKED-ON full check
HybridServingSuite 8 passed. Mutants, each restored: no `collaboration =` 1 failed (baked coauthor returned); no `vectorSearch =` 2 failed; no `semanticContext =` 2 failed (NoSuchKey). `graph =` and `graphPointers =` not mutated; shortestPaths and pairEdge not shown to fail on their own. Restored: 31 passed; git diff of services main empty; scalafmtCheck (test) success. No refusal. Untested: Main.scala stored-vector choice, RagRuntime.ports success path, StoreCommandRunner.execute.

Refusal 38 (line ended). Many compound read-only calls (disclosed).
