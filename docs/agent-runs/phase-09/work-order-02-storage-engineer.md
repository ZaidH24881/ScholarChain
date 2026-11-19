# Phase 9, work order 02: local runtime stand-in and read coverage for the Graph-RAG stages

Owner: `storage-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/storage/**` only.

Read `docs/agent-runs/phase-09/standing-instructions.md` and `docs/agent-runs/phase-09/rulings-01.md` (items 1 and 3) first. Process rules (carried from Phases 6–8):
- Reading: Read, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple literal patterns: no backslashes, parentheses, `$`, `>`, `|`, `*`). No pipes or redirects.
- Bash: only narrow sbt (`sbt -batch storage/test`, `sbt -batch "storage/testOnly scholarchain.storage.X"`, `sbt -batch fmt`, `sbt -batch scalafmtCheckAll`), bare and in the foreground, timeout 600000, one at a time. Never the full `sbt check`.
- Edits: Write or Edit only. Do not reformat files from the shell (Phase 8 rule departure).
- No process tools. 8 GB RAM; keep tests small and unforked.
- No network and no AWS in any test.
- A refusal ends that line of work: report it verbatim and do not retry.
- Do not commit.

## Context

Phase 9 runs the runtime Graph-RAG stages (rag-engineer, work order 03) against local stand-ins, because no AWS account exists yet:
- an in-memory graph that executes the **same parameterized openCypher templates** as Neptune;
- DynamoDB tables loaded from the real Spark export;
- the Phase 8 local vector store.

Real Neptune and S3 Vectors come in Phases 14–15.

- Spark run: `target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7`.
  - Exports under `export/`: `neptune/{nodes,edges}`, `load/dynamodb/*`, and `manifests/{neptune,dynamodb,s3-vectors,s3}.json`.
  - DynamoDB tables: coauthor-edges, communities, community-membership, components, path-hops, path-results, researcher-bridges, researcher-metrics.
- Vector store: `target/rag-store-p8` (Phase 8 `LocalStandIn`; vectors scoped to the same run). Do not modify it. The stand-in may read it, or open a copy, but must never write to it.
- Today `InMemoryNeptuneGraph` and the other runtime fakes live in `scholarchain.storage.fake` and read from `InMemoryObjectStore`. Phase 8 review minor m2 (`docs/agent-runs/phase-08/work-order-06-review-report.md`) asks rag to stop using fake classes.

## Required

1. **Public local runtime stand-in.**
   - Provide a factory outside the `fake` package, for example `scholarchain.storage.local.LocalRuntime.open(sparkRunRoot, vectorStoreDir, settings)`. It returns only the runtime read surface, through public port and reader types: `GraphReader`, `AnalyticsReader`, the vector reader or query path, `ActiveRunPointers`, and the runtime tables `QuerySessions`, `EvidenceBundles`, and an `ObjectStore` for audit records. It must not return the fake classes or SDK types.
   - Load the graph through the same Neptune load path and staged-CSV validation the real loader uses.
   - Load the DynamoDB tables through `DynamoDbManifestLoader` from the export manifests.
   - Set the `neptune` and `dynamodb` active-run pointers to that run.
   - Reuse the Phase 8 vector pointers.
   - Audit writes (QuerySessions, EvidenceBundles, audit objects) go to a separate writable directory the caller names, never to the Spark run or the Phase 8 store.
   - Graph and DynamoDB state may live in memory, and must be rebuilt deterministically on each open.
   - Report the load time and memory footprint on the Phase 8 run (keep it within an 8 GB machine running one sbt).
2. **One template semantics.** The in-memory graph must answer each allowlisted template with exactly the meaning of its openCypher text: run scope, window bounds, limits, and depth. Add a golden equivalence test per template, on a small known graph, that pins the result. State any template whose text and in-memory meaning could diverge.
3. **Read coverage for the stages.** Rag work order 03 needs the reads below. For each one, say which existing template or table serves it, with the exact method signature:
   - researcher by ID and by normalized name, with source identifiers, affiliations if any, mention counts, and the entity-resolution decisions or confidence behind the canonical ID;
   - direct coauthors in a window, with edge weight, joint publication count, first and last year, and supporting publication IDs;
   - **shortest** coauthorship path between two researchers, bounded by depth, result count, and a timeout, with per-hop edge weight, supporting publication IDs, and years. Say whether `bounded-path` returns shortest paths first; if not, fix it.
   - researcher metrics per window: publication count, distinct coauthors, total coauthor occurrences, average and maximum team size (with the max-team work IDs), weighted degree, component, community, bridge measure, and coreness, each with its metric version and run ID;
   - ranking of researchers by one metric in a window, bounded;
   - community membership and size, cross-community edges, bridge metrics, and neighbouring communities;
   - component lookup and size;
   - temporal comparison of one researcher across two windows;
   - the provenance of each record.

   Add a read where an existing table supports the need. Where the Spark export lacks the data (for example the `temporal/` outputs are not exported, or coreness is not in `researcher-metrics`), do not invent it. List the gap with the owner (`spark-engineer`) and the minimal export change. If a gap blocks a stage named in the phase prompt, report `BLOCKED-ON` with that owner for that item and finish the rest.
4. **Bounds and timeouts.** Every new read is bounded by configuration (result count, depth, page count) and checked by a test at the bound. The in-memory graph enforces the same per-query timeout the Neptune adapter would use, with a test.

5. **Carry-over from work order 01.**
   - Core now has `answer-response-v2` and `answer-claim-v2`, and v1 can no longer be read. `VerificationStatus` is `VERIFIED`, `PARTIALLY_SUPPORTED`, `UNSUPPORTED`, `CONFLICTING` (`docs/agent-runs/phase-09/work-order-01-report.md`).
   - Change `"answer-response-v1"` to `"answer-response-v2"` in `modules/storage/src/test/scala/scholarchain/storage/Fixtures.scala` (lines 366 and 380), so `RuntimeTablesSuite` passes.
   - Check that nothing else in storage uses the old versions or statuses.

## Done criteria

- `sbt -batch storage/test` and `sbt -batch scalafmtCheckAll` pass after your last source change. Report the `storage/test` time.
- You may open the stand-in once on the real Phase 8 run from a small test-scoped main or a test tagged so that `sbt check` excludes it. If you do, report the counts it loaded per table and graph label, and the load time.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`, plus any spark-engineer gaps.
- The report gives:
  - the exact public API rag will use (signatures);
  - the template list with its openCypher text;
  - the read-coverage table from item 3, with any gaps and owners;
  - the configuration keys added;
  - every changed file;
  - `COMMANDS RUN`, listing every tool call.
