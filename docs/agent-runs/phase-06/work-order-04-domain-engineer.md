# Phase 6, work order 04: core contracts for Spark exports (load manifests, semantic summaries, graph analytics records)

Owner: `domain-engineer`
Issued by: orchestrator, 2026-11-17
Territory: `modules/core/**` only.

## Standing instructions (Phase 6)

- **Reading and searching:** use Read, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple literal patterns: no backslashes, parentheses, `$`, `>`). No pipes, no redirects.
- **Bash:** only for narrow sbt tasks, run bare in the foreground with timeout 600000. Examples: `sbt -batch core/test`, `sbt -batch fmt`, `sbt -batch scalafmtCheckAll`. **Do not run the full `sbt check`.**
- **Edits:** make every edit with Write or Edit, never with a shell command.
- **Refusals:** a refusal ends that line of work. Report it verbatim. Do not retry it in another form.
- Do not commit.

## Background

Phase 6 (`docs/agent-runs/phase-06/prompt.md`, jobs 5–11) has Spark export data that later phases load:
- `storage-engineer` loads Neptune, DynamoDB, S3 Vectors, and S3;
- `rag-engineer` embeds the summaries and cites path evidence.

`CLAUDE.md` requires these modules to exchange data only through versioned files described by `core` contracts. Today `core` has `RunManifest`, `GraphNode`, `GraphEdge`, `CoauthorEdge`, `ResearcherMetrics` and others, but nothing for the following:

1. **Load manifests.** One per target store: `NEPTUNE`, `DYNAMODB`, `S3_VECTORS`, `S3`. Each manifest needs:
   - the producing run ID and run-manifest hash, policy and code versions, and the graph window(s);
   - a list of entries, one per exported table, giving the logical table name, record kind and schema version, file format (`PARQUET`, `CSV_NEPTUNE_OPENCYPHER`, `JSONL`), relative path or prefix, partition columns, row count, and content hash (hash of the sorted file hashes);
   - for Neptune, the node/edge role and label;
   - for DynamoDB, the target logical table and key attributes;
   - for S3 Vectors, the summary kind, text field, metadata fields, and the content-hash field;
   - no bucket names, ARNs, or endpoints, only logical names and relative paths. Configuration supplies physical locations at load time.
2. **Semantic summary record**, for later embedding:
   - summary ID (stable, derived), summary kind (`RESEARCHER_PROFILE`, `COMMUNITY`, `COLLABORATION_PATH`, `WORK`, `TOPIC`), subject IDs, window, and template version;
   - the rendered text and its SHA-256 `contentHash`;
   - the evidence IDs the text was rendered from (record IDs, edge IDs, metric row keys);
   - provenance.
   - Validation: the hash matches the text; there is at least one evidence ID; the text has a bounded length (configurable cap, or a documented constant in the contract); and no free-form numeric claim. The last one is enforced by the producer test, not the contract, so document it.
3. **Graph analytics records** that `ResearcherMetrics` does not cover:
   - community membership and community record (ID, size, window, algorithm and parameters, convergence flag);
   - component record (ID, size, window);
   - path result (pair, window, status enum such as `FOUND`, `DIFFERENT_COMPONENT`, `NO_PATH_WITHIN_BOUND`, `FRONTIER_CAP`, `ENDPOINT_NOT_IN_WINDOW`, length, ordered researcher IDs);
   - path hop evidence (hop index, edge ID, supporting work IDs);
   - cross-community edge;
   - bridge measures per researcher and window (cross-community degree and weight, distinct neighbouring communities, participation coefficient unweighted and weighted, as separate optional fields, never combined).

   Coreness stays in `ResearcherMetrics`.

   Spark's current column shapes are in `modules/spark/src/main/scala/scholarchain/spark/` (`PathAnalysis`, `CommunityDetection`, `BridgeMeasures`, `GraphMeasures`, `ComponentAnalysis`). Read them so the contracts fit what exists. Do not edit them.
4. **Optional:** a canonical work record. Spark currently uses its own `canonical-work-v1` shape. Add it if it is cheap, and report either way.

## Required change

- Add the records, enums, stable ID functions (summary ID, community ID, path result ID), schema versions, JSON support, and validators, following existing `core` conventions (`Versioned`, `RecordKind`, `JsonSupport.versioned`, `@allowUnknownKeys(false)`, `Validation`).
- Existing contracts and wire formats stay unchanged. Additions only.
- Contract tests under `modules/core/src/test`: a JSON round trip for every new record, strict decoding (unknown keys rejected), validator failures (bad hash, empty evidence, unordered pair, negative counts, path length ≠ hops), and stable-ID determinism, with real value assertions.

## Done criteria

- `sbt -batch core/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- List every new type with its fields, so the Spark work order can cite them. `COMMANDS RUN` lists every tool call.
