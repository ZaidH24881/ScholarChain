# Phase 6, work order 03: paths, communities, bridges, k-core (jobs 5–8)

Owner: `spark-engineer`
Issued by: orchestrator, 2026-11-17
Territory: `modules/spark/**` only.

This is the second of three Spark work orders. It extends the work order 02 foundation (`docs/agent-runs/phase-06/work-order-02-report.md`, `repair-01.md`) and does not rework it. Work order 04 covers jobs 9–11. The full phase prompt is in `docs/agent-runs/phase-06/prompt.md`.

## Standing instructions and Spark rules

Everything in the "Standing instructions" and "Spark rules" sections of `docs/agent-runs/phase-06/work-order-02-spark-engineer.md` applies unchanged:
- DataFrame and Java APIs only.
- No GraphX, `spark.implicits`, Scala UDFs, encoders, or new libraries.
- No graph collected to the driver.
- Checkpointing, iteration caps, and convergence flags on every iterative algorithm.
- Configuration from the run spec.
- Narrow sbt only. Stop on any refusal. Do not commit.

Lessons from work order 02:
- Search with simple literal patterns. Words such as `source` in a shell command can trip the guard; use Read to inspect files you wrote.
- Make every source edit with Write or Edit, never with a shell or interpreter.
- Keep expensive fixture builds at suite level, as in repair 01.

## Required work

All per window, using the windows in the run spec. The all-years window is mandatory; other windows are configurable.

5. **Paths (job 5).**
   - Bounded bidirectional or single-source BFS as an iterative DataFrame frontier expansion, for a configured list of benchmark (source, target) researcher pairs.
   - Bounded by a max depth and a frontier-size cap. Hitting the cap is reported, not hidden.
   - Output: one shortest path per pair (deterministic tie-break), or a clear `NO_PATH_WITHIN_BOUND` or `DIFFERENT_COMPONENT` result.
   - Path evidence: each hop's edge ID and its supporting work IDs, plus the pair→work pointer from job 2.
   - Benchmark pairs come from the run spec. For the slice, the agent picks and documents a deterministic selection rule (for example seeded sampling within the largest component, plus a few cross-component and same-researcher cases). Pair selection may collect a bounded sample of IDs to the driver.
   - Estimate per-component average path length and effective diameter (90th percentile) by sampled-source BFS: K seeded sources per component, with K and the seed in config. Write down the estimator and its bias (sampling, truncation at max depth).
6. **Communities (job 6).**
   - Label propagation as an iterative DataFrame algorithm with a deterministic tie-break (for example highest summed edge weight, then smallest label). Synchronous updates and a known oscillation risk call for a documented mitigation (for example a cap plus a stop when the change fraction falls below a threshold).
   - Record iterations, the convergence flag, and the final change fraction.
   - Store community ID, community size, membership, and the cross-community edges table (edge, both communities).
   - Note: label propagation does not optimize modularity. Compute and report modularity for the result as a quality figure, if you can do it with aggregations only.
7. **Bridges (job 7).** Computed exactly from community membership.
   - Cross-community degree: the number of incident edges, and their weight, whose other endpoint is in a different community.
   - Distinct neighbouring communities: the number of distinct communities directly connected, own community excluded.
   - Participation coefficient: P_i = 1 − Σ_c (k_ic / k_i)², on unweighted degree. Optionally a weighted variant, reported separately, never mixed. For k_i = 0, P_i is undefined and stored as null.
   - Document the definitions and their limitations: the measures depend on the community method, they are not betweenness, and in small communities they are unstable.
   - Approximate betweenness is optional. Skip it unless it is cheap.
   - Fill `ResearcherMetrics.bridge` with one named measure (state which one), and keep the others as their own columns.
8. **K-core (job 8).**
   - Coreness by iterative peeling with DataFrames: for k = 1, 2, …, repeatedly remove vertices of degree < k until stable, and assign coreness k−1 to the removed vertices.
   - An h-index local-update algorithm is an acceptable alternative if you document it.
   - Checkpointing and iteration caps apply. Use unweighted degree on the simple graph.
   - Fill `ResearcherMetrics.coreness`. Report the coreness distribution and the max core size.
   - Merge `componentId`, `communityId`, `bridge`, and `coreness` into the `ResearcherMetrics` output from job 3, so one row per researcher and window carries every measure.

## Tests

Use hand-checkable fixtures, `local[2]`, one shared session, and a suite-level fixture build.

**Test-time budget.** The full `sbt check` grew from 197 s to 273 s with work order 02. The standing instruction is to keep it near its current runtime. Two rules follow:
- Keep the total `sparkAnalytics/test` time in isolation at or below about 75 s; it is about 51 s now.
- Test jobs 5–8 directly on small in-memory edge tables, not through extra full-pipeline runs. If you add jobs 5–8 to `SparkGraphJob`, extend the existing single `beforeAll` pipeline build rather than adding another.

Report the before and after times. Tests must cover:

- **BFS:** path on a known graph; tie-break determinism; no path between components; the depth bound reached; source equals target.
- **Path length:** the average path length and diameter estimator on a tiny graph where every source is sampled, giving the exact value.
- **Label propagation:** two cliques joined by one edge give two communities. Also test an oscillation-prone bipartite case: the cap stops it, and it is reported as not converged.
- **Bridges:** cross-community degree and participation coefficient checked by hand, including a k = 0 vertex.
- **K-core:** the coreness of a known graph (for example a 4-clique with a pendant path: clique nodes 3, path nodes 1), a triangle with a tail, and an isolated vertex with coreness 0.

## Local slice run

Run the job again on the slice through the local runner. Report:

- the summaries from work order 02 again, briefly;
- path test results for each benchmark pair (found or not, length, hops);
- average path length and effective-diameter estimates per large component;
- community count, size distribution, top-10 sizes, iterations, convergence, change fraction, and modularity;
- the cross-community edge count;
- participation coefficient and distinct-neighbour-community distributions;
- the coreness distribution and max k-core size;
- partition counts and the new shuffle boundaries;
- durations per job;
- invariant failures;
- the output path.

Also report the Spark stage and job counts and the total shuffle read and write bytes for the run. Capture them programmatically with a `SparkListener` (Java API) writing into the run summary. Do not scrape logs.

## Done criteria

- `sbt -batch sparkAnalytics/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- The slice run completes.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- `COMMANDS RUN` lists every tool call.
