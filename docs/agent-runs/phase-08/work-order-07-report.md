# Phase 8, work order 07 report (storage-engineer): repair of M1

Transcribed by the orchestrator from the agent's final report (2026-11-18). STATUS: BLOCKED-ON (orchestrator, full sbt check pending).

## Change (M1 only)
- `RuntimeTables.scala`: `TableLoadRecord.embeddingModel: Option[String] = None` (last field); `toItem`/`fromItem` (string-checked); `recordLoad` treats a replay as the same only with the same `embeddingModel`; S3 Vectors history key `LOAD#<loadManifestId>#MODEL#<label>`.
- `VectorLoader.scala`: skip only when CURRENT has the same run, the same logical content, and `embeddingModel` = `settings.embeddingModel.label` (`provider/modelId@modelVersion/dimension`); CURRENT stores `Some(model)`; `VectorSearch` fails closed through new private `sameModel` on any hit whose provider, model ID, version, or dimension differs.
- `StorageError.scala`: new non-retryable `EmbeddingModelMismatch(what, expected, found)`.
- `S3VectorsSuite.scala`: helper `Env.WithModel`; two new tests:
  - (a)+(c) same run, new version token: `Loaded`, written/unchanged/restamped/fromCache 3/0/0/3, three replacements logged, every vector at v2 and still run 1, pointer `Unchanged`, CURRENT label v2, search with v2 returns 3; rerun with v2 → `Skipped`, 0 written, no embedder calls.
  - (b) search with another version token, model ID, or provider → `Left(EmbeddingModelMismatch)` with exact labels; a stored hit with dimension 16 also fails.
  - The agent argued (did not run) that both fail without the fix.
- DynamoDB and Neptune records leave `embeddingModel` out (unchanged). An existing CURRENT without the field is never skipped (per-key compare avoids rewriting unchanged keys). No change to vector metadata, keys, or index specs. No rag call site changes.

## Evidence
- `sbt -batch storage/test`: 145 passed, 0 failed (143 → 145), 04:09:16. `scalafmtCheckAll` success 04:09:22. Formatting via `sbt -batch storage/scalafmtAll` (shell-side, limitation 2), as in WO 02 and 03.
- 51 tool calls; no refusals.

## Assumptions and risks
- CURRENT label omits input type (loads are always `document`); the per-key compare includes it.
- `VectorSearch` assumes the query vector's model is `settings.embeddingModel`.
- A real dimension change also needs a new index (infra-engineer).
- A same-run model reload overwrites in place; searches during it fail closed rather than mix models (as WO02 risk 1).
