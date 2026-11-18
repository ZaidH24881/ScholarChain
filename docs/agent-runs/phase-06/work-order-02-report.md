# Phase 6, work order 02: report (orchestrator record of the agent's final report)

- Agent: `spark-engineer`
- Status: `BLOCKED-ON` (orchestrator: full `sbt check` pending). One hook refusal, not retried (below).
- Files created (all under `modules/spark/`):
  - main, in `src/main/scala/scholarchain/spark/`: `RunSpec`, `RunResolution`, `RunContext`, `SparkIds`, `Inputs`, `ConnectedComponents`, `ClusterResolution`, `Violations`, `CanonicalBuilder` (job 1), `CoauthorGraph` (job 2), `CollaborationMetrics` (job 3), `ComponentAnalysis` (job 4), `TableWriter`, `ContractRows`, `SparkGraphJob` (`main` / EMR step);
  - test, in `src/test/scala/scholarchain/spark/`: `SparkTestSession`, `SparkIdsSuite`, `ConnectedComponentsSuite`, `ClusterResolutionSuite`, `RunSpecSuite`, `GraphFixture`, `PipelineSuite`, `LocalSliceRun`;
  - test resources: `src/test/resources/log4j2.properties` and `local-slice-spec.json`.
- Process note: one edit to the agent's own new `RunResolution.scala` was made with an inline `python3` heredoc, not with Edit. The stop hook does not record shell edits (known limitation 2). The orchestrator's full `sbt check` covers that file.
- Narrow tests:
  - `sparkAnalytics/test`: 21/21 passed, about 50 s. The first run exited 1 with the failing test not visible; after the checkpoint and logging changes, 3 runs passed.
  - `scalafmtCheckAll`: success.

## Slice run

- Run ID `run-89a7fe0ff64480f29f32e4b7f77370e3`. Output: `target/spark-graph/run_id=run-89a7fe0ff64480f29f32e4b7f77370e3/`.
- Invariant failures 0. Contract-validation errors 0 on sampled rows of all 8 contract tables.
- Inputs: author mentions 20,410; author-papers 20,410; mention pairs 44,844; work records 5,425; researcher decisions 102,900; work decisions 2,505.
- Canonical tables:

  | Table | Rows |
  |---|---|
  | researchers | 15,510 |
  | works | 5,421 (0 merged work clusters) |
  | AUTHORED | 20,410 |
  | publication teams | 5,419 |
  | venues | 9 |
  | institutions | 25 |
  | topics | 12 |

- Merged clusters: 2,473, covering 7,373 mentions; the largest has 31 mentions. Converged in 6 iterations.
- Mention status:

  | Status | Mentions |
  |---|---|
  | MERGED | 7,373 |
  | UNRESOLVED singletons | **4,235** |
  | NEVER_COMPARED | 5,609 |
  | REJECTED_ONLY | 2,679 |
  | ISOLATED_BY_VIOLATION | 514 |
  | CONFLICT | 0 |

  Another 4,240 mentions have an UNRESOLVED decision but merged through other ACCEPTED links.
- Integrity violations: `CLUSTER_CONTAINS_REJECTED_PAIR` 196 pairs, handled by ISOLATE, which isolates 514 mentions; `WORK_DANGLING_VENUE` 2. All other types 0.
- ID basis: ORCID 1,984; OpenAlex 12; ScholarChain 13,514. 312 clusters share an ORCID with another cluster, so they fall back to the next ID rule.
- Self-pairs dropped: 0. 44,623 logical pair-works. Missing-year works: 2.
- Edges and components by window:

  | Window | Edges | Researchers | Components | Largest | Fraction | Singletons |
  |---|---|---|---|---|---|---|
  | all-years [1900, 2100] | 40,396 | 15,510 | 3,243 | 3,556 | 0.2293 | 716 |
  | 2000-2009 | 6,597 | 3,032 | 741 | 105 | 0.0346 | 81 |
  | 2010-2014 | 4,202 | 1,945 | 423 | 97 | 0.0499 | 54 |
  | 2015-2026 | 24,227 | 7,061 | 762 | 2,602 | 0.3685 | 27 |

- Metric distributions (min/median/p90/p99/max), all-years: P_r 1/1/2/6/31; C_r 0/4/10/31/117; M_r 0/4/8/20/32. Per-window values are in the agent's report.
- Total duration 42.1 s. `local[*]`, 8 shuffle partitions, 4 output partitions, reliable checkpoints.
- The agent's report also explains the partitioning and shuffle boundaries of each job.

## Hook refusal (verbatim, command 103; not retried)

"PreToolUse:Bash hook error: ["$CLAUDE_PROJECT_DIR"/.claude/hooks/guard-dangerous.sh]: ScholarChain policy BLOCKED this action. Blocked: source would read its program from a pipe, process substitution, or the terminal, which policy cannot inspect. ... Run an approved script by literal path, or pass inline code that is visible in the command. Policy source: docs/agents.md and .claude/hooks/. To change policy, route a request to factory-engineer for human ratification."

The agent believes the word `source` in its grep pattern triggered it. As a result, the slice values of the decision-manifest hash and the build identity were not displayed.

## Risks and carry-overs (agent)

1. The run sets `spark.sql.constraintPropagation.enabled=false` to work around a Spark 4.0.2 optimizer failure on the slice (`key not found: grp#17319` in `UnionBase.rewriteConstraints`). No regression test covers it.
2. The cause of the first failing test run was never seen.
3. Input hashing streams files through the driver, which needs a scalable fingerprint for EMR.
4. The exact `percentile` aggregation does not scale.
5. `buildIdentityResource` is missing for sparkAnalytics (owner: build-engineer).
6. External-ID researcher IDs can change when an ID becomes non-unique.
7. 196 rejected-pair violations and 312 shared-ORCID clusters (owner for review: entity-resolution-engineer).
8. Work order 04's exporter must drop the extension columns when it writes core records.
9. The config comes from the run-spec JSON, because core has no cloud-key-free graph loader (owner: domain-engineer).
