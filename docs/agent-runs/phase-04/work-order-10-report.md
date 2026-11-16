# Phase 4 work order 10: test-engineer report (summary recorded by orchestrator)

Agent status: BLOCKED-ON (refusal on reading a JUnit report). Orchestrator disposition: **FAILED** (control rule 11; `sbt check` fails).

## Files created (tests/adversarial only)
AdversarialSupport, DblpXmlAdversarialSuite, UnicodeAdversarialSuite, MissingFieldsAdversarialSuite, DuplicateIdsAdversarialSuite, CommonNameBlockingAdversarialSuite, GiantTeamAdversarialSuite, DeterminismAdversarialSuite (package `scholarchain.tests.adversarial`). No other file changed.

## Refusal (verbatim, call 79)
"Blocked: Output redirection would modify ']*name=[^]*' outside the territory of 'test-engineer'." (`>` inside a grep pattern over a JUnit XML report; known limitation 1). The agent stopped and did not retry.

## Orchestrator runs
1. Main-session Stop hook `sbt check` (log in the hook state directory): FAILED at `adversarialTests / Test / scalafmtCheck`: "8 files must be formatted (/Users/zaidhaidry/ScholarChain/tests/adversarial)". All 8 new files.
2. `sbt -batch adversarialTests/test`, after the agent's background run exited: exit 1, 308 s. **Total 40, Failed 5, Errors 0, Passed 35.**

| Suite | Total | Failed |
|---|---|---|
| MissingFieldsAdversarialSuite | 3 | 0 |
| UnicodeAdversarialSuite | 12 | 1 |
| DuplicateIdsAdversarialSuite | 5 | 1 |
| DblpXmlAdversarialSuite | 8 | 3 |
| DeterminismAdversarialSuite | 3 | 0 |
| GiantTeamAdversarialSuite | 5 | 0 |
| CommonNameBlockingAdversarialSuite | 4 | 0 |

## Failures
| Test | Observed | Expected | Owner (orchestrator triage) |
|---|---|---|---|
| DblpXml: a comment inside a record that holds a record-like element neither splits the record nor creates a phantom work (line 122) | `conf/adv/Phantom1` emitted as a work | only Host1 and After1 | hadoop-engineer (DblpRecordScanner ignores comments) |
| DblpXml: a commented-out record is not extracted when a split boundary falls inside the comment (line 315) | at split.maxsize=421: {C0, C1, Ghost1} | {C0, C1} | hadoop-engineer (split start inside a comment) |
| DblpXml: records straddling split boundaries are read exactly once ... (line 278) | fails the fixture-size precondition "fixture too small for the anchors" | precondition holds, then the real assertions run | test-engineer (test fixture defect; the boundary behavior was not exercised) |
| DuplicateIds: J02 Crossref: a differing copy that is itself duplicated is counted once per input record (line 123) | accepted=1 rejected=2 duplicate=1 conflict=1; outcome sum 4 | 3 (one outcome per input record) | hadoop-engineer (second copy counted as both duplicate and reject) |
| Unicode: zero-width and bidirectional format characters inside a name token do not split the token (line 119) | invisible characters change the folded name | token not split | entity-resolution-engineer, after a human policy ruling: the expectation is test-engineer's assumption and conflicts with TextFold's documented "non-letter becomes space" rule |

Passing coverage includes: XXE and external entities not resolved (0 loopback hits, no canary), billion-laughs bounded, 520-author team with exact 134,940 pairs and OVERSIZE_TEAMS=1, common-name SPLIT with exact sub-block sizes and counters and TRUNCATE failing the job, duplicate collapse across arrival orders, blank sourceRecordId = 1 reject, and full-pipeline determinism across file order and split size.
