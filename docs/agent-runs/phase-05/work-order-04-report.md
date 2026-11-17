# Phase 5, work order 04: report record (orchestrator)

- Agent: `build-engineer`
- Status: `STATUS: COMPLETE`. The work order was read-only: no files were changed, no sbt was run, and nothing was refused.
- The orchestrator accepts the report as a proposal. Control rule 11 does not apply because the agent made no source change.

## Measurements

Source: `human-sbt-check-wo02-jdk17.txt`, cross-checked against the JUnit XML under `*/target/test-reports`.

| Project | Tests | Suite time (s) | How it runs |
|---|---|---|---|
| core | 370 | 2.6 | in process |
| entityResolution | 101 | 1.9 | in process |
| contractTests | 4 | 0.1 | forked |
| hadoop | 106 | 269.8 | forked, serial |
| adversarialTests | 45 | 405.7 | forked, serial, after hadoop |

- Wall time was 707 s; the test phase (`markTestRun`) took 679 s.
- Slowest suites:
  - PipelineIntegrationSuite: 163.9 s
  - DblpXmlAdversarialSuite: 134.7 s
  - DeterminismAdversarialSuite: 110.6 s
  - DuplicateIdsAdversarialSuite: 77.6 s
  - OutcomeAccountingSuite: 46.7 s
  - DblpCommentSuite: 41.8 s

## Bottlenecks

**A. Hadoop client completion polling (dominant).**
- `Job.waitForCompletion(false)` sleeps `mapreduce.client.completion.pollinterval`, which defaults to 5000 ms. The test configurations never set it.
- The evidence:
  - The 75 job submissions in the adversarial suites are spaced about 5.15 to 5.25 s apart.
  - The hadoop per-test times are multiples of about 5.17 s.
- About 125 local jobs each wait roughly 4 to 5 s, for an estimated 500 to 600 s of waiting. That fits the 35% CPU.
- `progressmonitor.pollinterval` is used only on the verbose path, so it costs nothing here.

**B. DEBUG logging, in adversarialTests only.**
- Logback reaches the test classpath because `services % Test` brings in logback at Runtime scope.
- No `logback-test.xml` exists, so logback's built-in default applies: the root logger at DEBUG.
- The human's log file is 57 MB and about 381k lines.
- Estimated cost is 10 to 40 s (not measured).

**C. Serial forked test groups.** sbt's default `Tags.limit(ForkedTestGroup, 1)` runs the hadoop and adversarial forks one after the other.

**D to F.** JVM startup, heap and GC, and fixture size are not significant. The large StreamingBlockHeapSuite fixture is required by what the test asserts.

## Proposal

No test is removed, skipped, re-tagged, or weakened.

| # | Change | Owner | Estimated saving |
|---|---|---|---|
| P1a | `mapreduce.client.completion.pollinterval=50` in `LocalRepo.localConf` (`modules/hadoop/src/test`) | hadoop-engineer | about 500 to 600 s together with P1b |
| P1b | The same key in `Adv.localConf` (`tests/adversarial/.../AdversarialSupport.scala`) | test-engineer | (included in P1a) |
| P2 | `Global / concurrentRestrictions` with `ForkedTestGroup` limited to 2 | build-engineer | about 40 to 80 s after P1 |
| P3 | Build-owned `logback-test.xml` at WARN, passed to forked tests through `-Dlogback.configurationFile` | build-engineer | about 10 to 40 s; the log shrinks to kilobytes |
| P4 | Split the hadoop suites into 2 forked groups | build-engineer | about 15 to 40 s; only if still over 5 min |
| P5 to P7 | Parallel suites within one fork, JVM flags, fixture changes | n/a | not recommended |

- Estimated full check:
  - P1 only: about 2 to 3.5 min.
  - P1, P2, and P3: about 1.5 to 2.5 min.
  - These are estimates; they need one measured full check.
- Risks:
  - P2 and P4 raise peak memory to about 5 to 8 GB. The human machine's RAM has not been checked.
  - Console output from parallel forks interleaves.
  - Test configuration differs from production in one more client-side key.
- Suggested order: land P1, then run one full check to measure, then decide on P2 to P4.
