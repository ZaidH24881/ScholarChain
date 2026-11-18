# Phase 6, repair 03: report (orchestrator record of the `domain-engineer` final report, summarized)

- **Status:** `BLOCKED-ON` (orchestrator: full check after repair 04)
- **Files created:**
  - `modules/core/src/main/scala/scholarchain/core/LogicalTableHash.scala` (`RowValue`, `LogicalRow`, `LogicalTableHash`)
  - `modules/core/src/test/scala/scholarchain/core/LogicalTableHashSuite.scala` (19 tests)
- **Files modified (core):**
  - `LoadManifest.scala`: `contentHash` renamed to `fileContentHash`; `logicalContentHash` and `logicalHashVersion` added.
  - `SchemaVersions.scala`: the version is now `load-manifest-v2` only.
  - `ExportIds.scala`: documentation only (`TableContentHash` is byte-level and process-specific for Parquet).
  - `StableHash.scala`: `isContentHash(null)` now returns false instead of throwing.
  - `ExportFixtures.scala`, `ExportContractSuite.scala`, `WireContractSuite.scala`: updated (the version regex is now `-v[0-9]+`).
  - `wire/load-manifest.json`: the only frozen example amended, and it is uncommitted. Committed examples are untouched.
- **Narrow tests:** `core/test` 548/548; `scalafmtCheckAll` success.
- **Known break:** `sparkAnalytics` does not compile until repair 04, because `Export.entry` still uses `contentHash`. The full check is therefore deferred until repair 04.

## Algorithm `logical-table-v1` (as reported)

1. **Row definition.**
   - Parquet and JSONL tables: one row is one core record with its wire field names. Hive partition columns are excluded.
   - Neptune CSV tables: one row is an object mapping each header name to its typed value, taken before the cell is written. A null cell is `null`.
2. **Canonical text.** UTF-8, no white space.
   - null and None: `null`. Booleans: `true` and `false`. Int and Long: decimal.
   - Double: `Double.toHexString`. In Spark, `format_string('%a', d)` on a DoubleType column.
   - String and enum: wrapped in `"`; backslash is escaped first, then `"`. Nothing else is escaped.
   - Vector: `[a,b]`, in order.
   - Record and Map: `{"k":v,...}` with keys sorted by unsigned UTF-8 byte order. Every field is present.
3. **Row digest.** `d = sha2(text, 256)` (lower-case hex). Lanes: eight 32-bit big-endian slices of `d`, each read as `DECIMAL(38,0)`.
4. **Aggregate.** One aggregate: `count(1)` and `sum(lane_0..lane_7)`. Only that one row goes to the driver.
5. **Final hash.** `LogicalTableHash.fromSums(N, sums)`: `L_i = S_i mod 4294967291`, then `sha256:` of `StableHash.encode(["scholarchain/logical-table/v1", N, hex8(L_0..L_7)])`.
6. **Known answers.**
   - Two-row worked example: `sha256:05c0a844…e7bb`.
   - Empty table: `sha256:57de3858…8166`.
   - The digests were confirmed independently with `shasum`.
7. **Core reference API.** `LogicalTableHash.compute(Iterable[Product])`, `computeRows(Iterable[RowValue])`, `Partial.ofRows`, `++`, `.result`, `LogicalRow.text`, `LogicalRow.digestHex`.
8. **Properties.**
   - The hash does not depend on order, partitioning, or format.
   - Duplicates count rather than cancel.
   - Collision probability is about 2^-256 at N < P.
   - It is not an authenticator.

## Validation (`LoadManifestEntry`)

- `fileContentHash`: required and well-formed. When `fileCount == 0` it must be the empty `TableContentHash`.
- `logicalContentHash`: required and well-formed. `rowCount == 0` must hold exactly when it equals `LogicalTableHash.Empty`.
- `logicalHashVersion`: must be in `{logical-table-v1}`.
- Strict decoding: a v1 key or a v1 document is rejected.
- `LoadManifestId` is unchanged.

## Agent-reported risks

1. Spark compile break, as above.
2. `format_string('%a')` must be shown to equal `Double.toHexString` inside Spark 4, using a Spark test with non-terminating fractions, -0.0, and subnormals.
3. A lone surrogate encodes as `?` (cannot occur in Spark strings).
4. v1 manifests from the superseded slice runs are no longer decodable.
5. The Neptune row definition is generic; spark-engineer must confirm it fits.
6. The scalafmt rewrites were not reviewed line by line.

## Process deviations (recorded)

- **Refusals, not retried.** Each ended that line of work.

  | | Refused command | Verbatim refusal | Cause |
  |---|---|---|---|
  | A | a chained `cd`/`rg` command | ". would read its program from a pipe, process substitution, or the terminal" | The command was chained, against the single-command rule; the agent's own mistake. |
  | B | an `rg -n` command with an alternation pattern | "Executing '…exportcontractsuite.scala' is denied" | a false positive |
  | C | a grep pattern containing `==> X` | "Output redirection would modify 'x'" | known limitation 1 |

- **sbt output piped.** The agent ran sbt with its output piped (`sbt -batch core/test | tail …`), against "never pipe sbt output".
- **Hashes cross-checked by hand.** Scratchpad files were written with Write, then `shasum` and inline `python3 -I -c` were used to confirm the known answers. Neither touched repository territory.
