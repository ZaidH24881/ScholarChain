# Phase 6, rulings 02 (human, 2026-11-17, answer to the orchestrator's question, transcribed)

## Question

The one major review finding (work order 06, M1): Parquet table content hashes differ between two runs of the same run manifest in separate JVM processes, because the core hash covers raw file bytes and the order of Parquet footer metadata varies. CSV hashes match. Under your standing rule, true majors get a repair. How should it be fixed?

## Answer

**"Logical hash (Recommended)"**, with the option description as offered:

> domain-engineer adds a format-independent logical content hash (canonical core JSON of each row, in key order) to core and the load manifest; the byte hash stays per file. spark-engineer implements it and records a cross-process run proving the logical hashes match. Then a fresh reviewer re-checks only this finding. Costs roughly 3 more work orders and full checks.

## Consequences

- Repair 03 goes to `domain-engineer` and covers the contract.
- Repair 04 goes to `spark-engineer` and covers the writer, the test, and a cross-process run.
- Work order 07 goes to a fresh `code-reviewer` and re-reviews M1 only.
- The minor findings m1 to m10 are carried over (standing instructions, scope rule).
