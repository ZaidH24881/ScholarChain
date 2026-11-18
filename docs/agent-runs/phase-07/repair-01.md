# Phase 7, repair 01: review majors M1 and M2

Owner: `storage-engineer`
Issued by: orchestrator, 2026-11-17
Territory: `modules/storage/**` only.

## Standing instructions

As in work orders 04 and 05 (`docs/agent-runs/phase-07/standing-instructions.md`):
- narrow sbt tasks only, foreground, one at a time, never the full `sbt check`;
- Read and plain single read-only commands; Write or Edit only;
- no process tools, no AWS, no network;
- do not run AwsLive suites on their own;
- a refusal ends that line of work;
- do not commit.

## Scope

Fix **only** the two majors from `docs/agent-runs/phase-07/work-order-06-review-report.md`. The standing instructions allow repairs only for true majors. Every minor (3–12) is a carry-over: do not fix minors, even when they are in the same file, unless a minor's code is literally the code you are changing for a major. If you touch such code, say so.

### M1. Accepted rejects must never make a partial load permanent

Where: `DynamoDbLoader.scala` (row-count and logical-hash check skipped when rejects exist, around lines 155-161; skip at 119-120; CURRENT recorded at 194-206) and the same pattern in `VectorLoader.scala` (around 207-209, 317-323, 422-433).

Required behavior:
- The line count of the files is always checked against `rowCount` (rejected lines are still lines). A mismatch fails the table before any write.
- A table or index load with `rejectCount > 0` never leads to a later skip. Choose one rule and apply it the same way in both loaders:
  - (a) CURRENT is not advanced when rejects exist; the load is reported as partial, and the next run loads it again;
  - (b) the skip requires both `sameLogicalContent` and `rejectCount == 0`.

  Justify the choice. Rows and vectors that were written stay valid either way, because items and vectors are pure functions of their lines.
- For S3 Vectors this includes vectors rejected through `ValidationException` isolation: a reload retries them.
- The logical-hash check still runs whenever it can be computed meaningfully. State what you do when there are rejects; for example, the hash cannot match, so the entry is never recorded as the manifest's logical content.

Tests (feature tests that fail on the current code):
- a missing or truncated part file plus one malformed line within `max-rejects` fails, or is reported partial and is **not** skipped on the next load;
- a load with rejects followed by a reload of the same manifest attempts the table again;
- the vector equivalent, including a ValidationException-rejected vector that is retried on reload.

Update `DynamoDbLoaderSuite.scala:61-97` and `S3VectorsSuite.scala:304-316`, which currently assert the old behavior.

### M2. Replacing-load semantics must not depend on registry state

Where: `NeptuneLoad.scala:874` (`updateSingleCardinalityProperties` is TRUE only when the registry has CURRENT).

Required behavior: always send `updateSingleCardinalityProperties: "TRUE"` (N2: "by default property values of an existing node or relationship are not updated"; TRUE is harmless on a first load). Update the scaladoc, the golden file `test/resources/neptune/loader-request-coauthored-with.json`, and the NeptuneSuite expectations. Add a test showing that a load with no registry CURRENT (the "registry lost" or "earlier job outlived polling" case) still sends TRUE.

## Done criteria

- `sbt -batch storage/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- List each changed file and line range, each new or changed test with what it asserts, and confirm that each new test fails without the fix (by reasoning about the old code; do not revert your changes to demonstrate it). `COMMANDS RUN` lists every tool call.
