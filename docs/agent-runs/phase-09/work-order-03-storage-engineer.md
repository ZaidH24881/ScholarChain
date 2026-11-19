# Phase 9, work order 03: ranking index (G2) and identity-resolution evidence (G1)

Owner: `storage-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/storage/**` only.

Read first:
- `docs/agent-runs/phase-09/rulings-02.md`
- your own `docs/agent-runs/phase-09/work-order-02-report.md`
- `docs/agent-runs/phase-09/standing-instructions.md`

Process rules are the same as in work order 02. In addition:
- `rg -F` patterns must hold no `|`, `(`, `*`, `$`, `>`, or backslash;
- no `-D` system properties on the sbt command line; gate the probe some other way, for example with an environment variable or a test that `sbt check` excludes by tag;
- do not reformat from the shell; if `scalafmtCheckAll` fails, fix the files with Edit.

The full check is at 391 s of the 480 s limit, so keep new tests small and use fixtures, never the real run.

## Required

1. **G2: ranking reads.**
   - Add a bounded, GSI-style secondary index over the loaded `researcher-metrics` and `researcher-bridges` items. Partition by window key (and metric where needed), sort by the metric value, Query in descending order, `limit` from configuration.
   - Extend the `KeyValueStore` port, the AWS adapter, the in-memory store, and the local store with index Query in the shape DynamoDB uses (`IndexName`, key condition, `ScanIndexForward=false`, `Limit`, paging), keeping the active-run filter and the page bound.
   - New reads:
     - `AnalyticsReads.rankResearchers(metric: CollaborationMetric, w: YearWindow, limit: Int)` for every numeric metric: publication count, distinct coauthors, total coauthor occurrences, average and maximum team size, weighted degree, coreness;
     - `rankBridges(w, limit)`.
   - Each read returns the full metric or bridge records, with run ID and metric version.
   - Ties are broken deterministically by researcher ID.
   - Say how the numeric sort attributes are written at load time, which attributes and index names exist, and the exact GSI definitions infra-engineer will need.
   - `COMPONENT` and `COMMUNITY` are not rankable. Refuse them with a typed error.
2. **G1: identity evidence.**
   - Add an optional ER decision directory to `LocalRuntime.open`. Load its `researcher-decisions` MatchDecision JSONL through the existing `EntityLinkCache.put`, with a TTL long enough for the session, from configuration.
   - Before loading, check that the Spark run consumed this ER output (manifest reference or content hash) and refuse a mismatch with a typed error.
   - Expose two reads:
     - (a) the decisions for a canonical researcher ID: source identifiers, decision, confidence, policy version, and the decision's provenance. Add an index or reverse lookup if `EntityLinkCache` is keyed only by source ID.
     - (b) the existing lookup by source key.
   - Report the counts loaded from `target/er-decisions/slice-er-v3-adjv2`.
3. **Tests.** Each new read gets a fixture test: rank order, tie-break, the bound, run scoping across a stale run, refusal of a non-rankable metric, ER-mismatch refusal, and decisions by researcher ID. Each test must fail without the change.

## Done criteria

- `sbt -batch storage/test` and `sbt -batch scalafmtCheckAll` pass after your last source change. Report the `storage/test` time.
- You may run the gated probe once on the real run, with the ER directory. Report:
  - the top 5 by weighted degree and by bridge score in one window;
  - the load time;
  - the heap figure.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- The report gives:
  - exact signatures;
  - index names and the GSI definitions for infra-engineer;
  - configuration keys;
  - changed files;
  - `COMMANDS RUN`, listing every tool call.
