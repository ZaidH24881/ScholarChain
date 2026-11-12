# Phase 03 — Work order 05 — test-engineer report (accepted)

STATUS: COMPLETE. The orchestrator verified the marker: `.claude/.last-test-run` (1794471101) is newer than `tests/contracts/src/test/scala/scholarchain/tests/contracts/JsonLibraryContractSuite.scala` (1794471070).

## Root cause
The defect is in junit-interface 1.3.3, which MUnit 1.3.3 pulls in. No tripwire failure was hidden.
1. `--exclude-tags=AwsLive` removes the suite's only test.
2. MUnitRunner then fires a suite-level `testIgnored` whose Description has a null method name.
3. junit-interface 1.3.3 `EventDispatcher.elapsedTime(null)` calls `ConcurrentHashMap.get(null)`, which throws a NullPointerException. Version 1.3.6 adds a null guard.
4. JUnit's SafeNotifier turns the listener exception into a TEST_MECHANISM failure. JUnit's Result counts it ("1 failed, 1 ignored, 0 total"), but no sbt event is posted, so sbt reports Failed 0 and the XML shows 0 tests.

The causal check: a session-only override to junit-interface 1.3.6 makes the "1 failed" disappear.

## Fix (tests/** only)
- Added an untagged companion test to `AwsLiveExclusionTripwireSuite`. It asserts `Tags.AwsLive.value == "AwsLive"` and that exactly one test carries the tag. With a test remaining, the suite is never empty, so the NullPointerException path is never reached.
- The tripwire is unchanged. With the exclusion removed, the result is "Failed: Total 2, Failed 1" and EXIT=1, so the tripwire still trips.
- Final `sbt -batch check`: EXIT=0. core passed 132; contractTests passed 4. The tripwire suite reports "0 failed, 0 ignored, 1 total".

## Residual risk
- junit-interface 1.3.3 still swallows listener-mechanism failures. Any suite whose tests are all filtered out would show the same phantom "1 failed".
- The agent recommended bumping munit to 1.3.6. The orchestrator did NOT route this. Per the ledger comment in `project/Versions.scala` and the Phase 2 human gate, munit 1.3.4 to 1.3.6 pull scala3-library 3.3.8 and therefore scala-library 2.13.18, above `scalaLibraryCeiling` 2.13.16.
- An override that pins only junit-interface 1.3.6 might avoid the ceiling. That would be a build-engineer question for the human.
