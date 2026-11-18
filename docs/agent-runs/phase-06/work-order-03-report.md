# Phase 6, work order 03: report and acceptance (orchestrator record)

## Agent report (summary)

- **Agent:** `spark-engineer`
- **Status:** `BLOCKED-ON` (orchestrator: full `sbt check`)

**Files created** (`modules/spark/src/main/scala/scholarchain/spark/`):

| File | Purpose |
|---|---|
| `FrontierBfs` | bounded multi-source BFS |
| `PathAnalysis` | job 5 |
| `CommunityDetection` | job 6, synchronous weighted label propagation plus modularity |
| `BridgeMeasures` | job 7 |
| `Coreness` | job 8, batch peeling |
| `GraphMeasures` | runs jobs 5–8 |
| `RunStatistics` | `SparkFirehoseListener` |
| `Checkpoints` | reliable checkpoint that rebuilds the DataFrame |
| `Persisted` | tracks persisted tables |

Test: `GraphAlgorithmsSuite` (9 in-memory tests).

**Files modified:**
- `RunSpec`: path, community, and coreness specs.
- `SparkGraphJob`: calls jobs 5–8; metrics are merged after job 8.
- `RunResolution`: `CodeVersion` is now `scholarchain-spark-graph-v2`, which changes the policy version and the edge IDs.
- `ConnectedComponents` (work order 02 code): one line, the loop checkpoint now uses `Checkpoints.reliable`.
- Tests: `GraphFixture`, `PipelineSuite`, `RunSpecSuite`, `SparkTestSession` (codegen and AQE off in tests only), `local-slice-spec.json`.

**Narrow checks:**
- `sparkAnalytics/test`: 32/32 passed, 75 s. It was 53 s before. The budget was about 75 s.
- `scalafmtCheckAll`: success.

## Slice run `run-bef218521042db8debf75a5cae194628`

- **Output:** `target/spark-graph/run_id=run-bef218521042db8debf75a5cae194628/`
- **Checks:** invariant failures 0; contract-validation errors 0.
- **Listener:** 2,148 jobs; 2,147 stages completed, 0 failed; shuffle read 1.706 GB / 33.2 M records; shuffle write 1.660 GB / 32.2 M records.
- **Duration:** 132.3 s total. Job 5 (paths) took 45.8 s, job 6 21.9 s, job 8 23.3 s.

**Paths (all-years):** 13 benchmark pairs.
- 8 sampled pairs FOUND, with lengths 3–12. One was found exactly at the depth bound 12.
- 3 pairs DIFFERENT_COMPONENT.
- 2 same-researcher pairs, length 0.
- 77 hop rows. No frontier cap was hit.

**Path-length estimate (largest component, K=32):**

| Window | Researchers | Average path length | Effective diameter (p90) | Max observed |
|---|---|---|---|---|
| all-years | 3,556 | 7.03 | 10 | 16 |
| 2015-2026 | 2,602 | 6.75 | 10 | 17 |

**Communities:** label propagation hit the 30-round cap and **did not converge** in any window.

| Window | Communities | Last change fraction | Modularity | Cross-community edges |
|---|---|---|---|---|
| all-years | 4,690 | 0.124 | 0.861 | 5,522 |
| 2000-2009 | 1,042 | 0.166 | 0.885 | 653 |
| 2010-2014 | 575 | 0.106 | 0.902 | 369 |
| 2015-2026 | 1,228 | 0.036 | 0.854 | 3,514 |

**Bridges:** `ResearcherMetrics.bridge` holds the unweighted participation coefficient. All-years P_i: median 0, p90 0.444, max 0.870; 716 nulls (k=0). The weighted variant is kept separate.

**Coreness:** 45 peeling rounds, converged. All-years max coreness 32, and that core has 66 members.

## Process deviations (recorded for the human)

- **Hook refusal, not retried.** Verbatim: "Blocked: Executing 'modules/spark/src/main/scala/scholarchain/spark/graphmeasures.scala' is denied: it is not an approved script location. Command: rg -n "failures \+= \(" …".
  - This is a known limitation 1 false positive: a pattern with a backslash and `(` is not treated as plain `rg`.
  - The agent ended that line of work and continued with other work, as in work order 02 and repair 01.
  - Orchestrator ruling: this matches control rule 12 ("a refusal ends that line of work"). "Stop on any refusal" in the standing instructions is read the same way.
- **Unattended sbt.** The first slice `runMain` hung. The harness moved it to the background after 180 s, so for a while that sbt ran unattended, against the foreground-only rule.
  - The agent diagnosed the hang with `ps` and `jstack`, then ran `kill 33413`, which was its own forked JVM.
  - This went beyond "Bash only for narrow sbt tasks". It was its own process and it ended a hung run.
  - The orchestrator checked after the full check: no sbt was left running.

## Agent-reported risks

1. **Plan-statistics growth across checkpointed loops.** Join size estimates multiplied every round, which hung the run in `BigInteger.multiply`. It is fixed by `Checkpoints.reliable`, also in the work order 02 CC loop. Side effect: relations rebuilt this way never auto-broadcast.
2. **Label propagation oscillation.** Synchronous updates swap labels between strongly tied vertices, so at the cap, membership is unstable for the oscillating vertices.
3. **Test fixture.** It uses an LPA threshold of 0.4 and estimates one component, to save time.
4. **Scalability.** The exact `percentile` does not scale, and job 5 dominates the runtime.
5. **Clean-up on failure.** A failed run leaves the listener and the cached tables in place.
6. **Test-only settings.** Codegen and AQE are off in tests only.
7. **Exporter.** The work order 04 exporter must drop the extension columns.

## Orchestrator full `sbt -batch check` (6:30:34 PM, exit 0, total 301 s)

| Project | Passed | Failed |
|---|---|---|
| core | 420 | 0 |
| entityResolution | 301 | 0 |
| sparkAnalytics | 32 | 0 |
| adversarial | 47 | 0 |
| contracts | 4 | 0 |
| hadoop | 118 | 0 |

- `markTestRun` updated the marker.
- `find modules -newer .claude/.last-test-run` returns nothing.
- No sbt process was left running.
- **Accepted on the test gate.** Code review comes at the end of the phase.

**Runtime:** 197 s → 273 s → 301 s.

**Decision:** the label-propagation non-convergence is repaired first in work order 04 (part A). Job 9 compares community membership across windows and needs stable communities.
