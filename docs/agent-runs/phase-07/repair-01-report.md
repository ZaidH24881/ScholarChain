# Phase 7, repair 01 report (storage-engineer), condensed by the orchestrator

STATUS: BLOCKED-ON (orchestrator: full sbt check pending). Fixes M1 and M2 only; no minor fixed.

## M1: rule (a)
CURRENT is not advanced when a load has rejects. Both loaders return a new outcome, `TableOutcome.Partial(rejectCount)` or `IndexOutcome.Partial(rejectCount)`.
- **Line count** is always compared with `rowCount`; a mismatch fails the table or index before any write.
- **Logical hash** is compared only when there are no rejects; with rejects it cannot match, so the entry is never recorded.
- **What counts as a reject (S3 Vectors):** scan rejects, embedding checks, and `ValidationException` isolation. The decision comes after the write pass, so a reload retries those vectors.
- **Effect on reloads:** written items and vectors stay valid, and a reload writes only missing or changed ones.
- **Partial loads:** no registry history item is written. `succeeded` stays true for Partial, so callers must check for it.
- **Why (a) rather than (b):** under (b), CURRENT would name a manifest whose logical hash was never checked.

## M2
`NeptuneBulkLoader.request` always sends `updateSingleCardinalityProperties: "TRUE"`. The scaladoc cites N2, and the golden `loader-request-coauthored-with.json` is updated.

## Files (`modules/storage/src`)
- main: `DynamoDbLoader.scala`, `VectorLoader.scala`, `NeptuneLoad.scala`.
- test: `Fixtures.scala` (the default `rowCount` is now the number of lines, as Spark writes it), `DynamoDbLoaderSuite.scala`, `S3VectorsSuite.scala`, `NeptuneSuite.scala`, `resources/neptune/loader-request-coauthored-with.json`.

## Tests (each fails on the old code, by the agent's reasoning)
- DynamoDB:
  - rejects now give `Partial(5)` and no CURRENT;
  - a truncated file plus one malformed line fails before any write;
  - a load with rejects is retried on reload; a repaired export then gives `Loaded`, and a further reload `Skipped`.
- Vectors:
  - malformed metadata gives `Partial(2)`;
  - a ValidationException-rejected vector is retried on reload;
  - a truncated file fails before any write;
  - a load with scan rejects is not skipped on reload.
- Neptune:
  - a job that outlives polling leaves no CURRENT, and the reload still sends TRUE;
  - the golden file now has TRUE.
- Final `sbt -batch storage/test`: 101 passed, 0 failed. `sbt -batch scalafmtCheckAll`: success. Formatting fixes were made by hand with Edit.

## Refusal (not retried)
Command 14: `rg -n "def recordLoad|def current|def history|final class ArtifactRegistry|TableLoadRecord\(" modules/storage/src/main/scala` was refused by guard-dangerous.sh: "ScholarChain policy BLOCKED this action. Blocked: Executing 'modules/storage/src/main/scala' is denied: it is not an approved script location." This is known limitation 1. The agent's pattern broke the standing rule (no `|` or `\(`). The line of work stopped; neither fix needed it. Policy owners: factory-engineer and the human.

## Risks
- A table with lasting bad lines is rescanned on every run until the export is fixed.
- A Partial load's only audit record is the returned result (minor 12 still open).
- The AwsLive suites were compiled but not run.

## Commands run
73 tool calls, listed in the agent's report.
