# Work order 08: storage-engineer (baked data-index verifier)

Phase 14, Stage A prep, wave 1 (Scala: after work order 05 finishes its sbt). Orchestrator, 2026-11-21.
Read first: `common-rules.md`, `prep-interfaces.md` (sections 2, 3, 5 bind you), `human-rulings.md` (E1 ruling 1c and 2), your `work-order-04-report-storage.md`.

## Task
1. `scholarchain.storage.local.DataIndexVerifier` (or an equally named object in `modules/storage`): given a data root, read `data-index.json` (prep-interfaces section 3), and return a typed `Either[StorageError, VerifiedDataRoot]` with the run id, the `run/`, `store/`, `er/` paths, and the index sha256. Refuse: bad JSON or schema, an unsafe path (absolute, `.`/`..`, backslash, outside the root, symlink escaping the root), a missing file, an extra file (walk the tree; `data-index.json` itself excepted), a size or sha256 mismatch, a `loadManifestSha256` that does not recompute, or a `runId` that differs from the run manifests. Stream hashing (no whole-file reads into memory). Bounded file count and total bytes (constructor parameters).
2. Fix the scaladoc residue `by-target` at `RuntimeTables.scala:503` (carry-forward wording).
3. Feature tests with a tiny fixture tree written under a test temp directory: a correct tree passes; each refusal above is refused with the expected error; the recipe matches a golden `data-index.json` and a golden `loadManifestSha256` computed in the test from fixed bytes, so package.sh (shell) can be checked against the same golden values. Put the golden values in your report so infra-engineer uses them.

## Limits
Only `modules/storage/**`. No AWS code, no S3 fetch (ruling 1d). Narrow sbt only: `sbt -batch storage/test`. Report `STATUS: BLOCKED-ON`, `BLOCKED-ON OWNER: orchestrator` for the full check.
