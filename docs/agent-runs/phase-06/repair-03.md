# Phase 6, repair 03 (review M1, contract half): logical table content hash

Owner: `domain-engineer`
Issued by: orchestrator, 2026-11-17
Authority: `work-order-06-review-report.md` (M1), `rulings-02.md`
Territory: `modules/core/**` only.

## Standing instructions

Same as work order 04 (`work-order-04-domain-engineer.md`):
- Read for reading, plus plain single read-only commands with simple literal patterns.
- Bash only for narrow foreground sbt tasks. Do not run the full check.
- Make edits only with Write or Edit.
- A refusal ends that line of work.
- Do not commit.

## Problem

`TableContentHash` (`ExportIds.scala:150-162`) hashes the raw data-file bytes. Parquet footers are not byte-stable across JVM processes; the column-chunk encodings order varies. So the same run manifest, run twice, gives different hashes for all 26 Parquet tables, while all 9 CSV tables match (`repair-02-report.md`).

## Required change

1. **Logical hash.** Add a format-independent logical content hash for a table of contract records. Requirements:
   - **Row encoding.** It is defined over a canonical row encoding that core specifies exactly, as the human's ruling says: the canonical core JSON of each row, in key order. You decide the exact canonical form (field order, number formatting, nulls, nested values) and document it.
   - **Spark-computable.** Spark must be able to compute it with built-in Spark SQL functions only. No UDFs, no encoders, no collection of rows to the driver, at EMR scale. If exact core uPickle JSON cannot be reproduced with Spark SQL functions for some field type (for example doubles), define the canonical encoding so that it can be reproduced, and say why.
   - **Order-independent.** The result must not depend on row order, partitioning, file layout, or file format.
   - **Distributable.** Choose a combine scheme that runs without a global sort of all rows: for example the count plus an order-independent combination of per-row SHA-256 digests, or fixed hash buckets. State its collision and multiset properties honestly. A plain XOR cancels duplicate rows, so either avoid it or handle duplicates explicitly.
   - **Reference implementation.** Core provides one over a `Seq` of decoded records, plus known-answer tests, so a Spark test can compare its result with core on the same rows.
2. **Load manifest.**
   - Add the logical hash to `LoadManifestEntry` (for example `logicalContentHash`, plus the row-encoding version).
   - Keep the byte-level hash, clearly documented as process-specific for Parquet. You decide whether to rename it (for example `fileContentHash`).
   - `load-manifest-v1` is not committed and not consumed yet. You may amend it in place, but update its frozen wire example. Or bump the version. Report which, and why.
   - Validation: the logical hash is required and well-formed. The `TableContentHash` empty-table rule needs an equivalent for the logical hash.
3. **Contract tests.**
   - Known answers.
   - Order and partition independence: the same rows shuffled or split give the same hash.
   - Duplicate rows change the hash.
   - Strict decoding.
   - Every existing frozen example except the one you deliberately amended stays byte-identical.

## Done criteria

- `sbt -batch core/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- Give the exact algorithm, step by step, and the canonical row-encoding rules, so the Spark repair can implement them verbatim. Include one worked example with intermediate digests.
- `COMMANDS RUN` lists every tool call.
