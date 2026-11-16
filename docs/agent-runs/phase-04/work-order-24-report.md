# Phase 4 work order 24: code-reviewer scoped re-review (summary recorded by orchestrator)

Reviewer status: COMPLETE. Verdict: **REQUEST_CHANGES** (1 major, 3 minor). No files changed.

## Per-ruling status (rulings-10, rulings-11)
1. Major 1, work-topic links: **resolved** (core record and validator; mapping, collapse, drop counters; J02 write and J07 export; sample 12 links covering all 4 OpenAlex works, scores exact, every exported topic linked).
2. Major 2, run identity and policy version: **partly resolved** — build identity, fail-closed BuildIdentity, manifest fields, change-each-field test, PolicyVersion, composite version on every sampled record all verified; not resolved on the cloud path (major finding below).
3. Major 3, streaming: **resolved** within the ruled scope (J04 secondary sort, partitioner, comparators, combiner, one-sub-block reducer; J05 compact `pair-observation-v2`; exhaustive SPLIT equivalence; heap test bounds memory). The old-code OOM is an agent claim without pasted output.
4. Major 4, smoke config path: **resolved** (default outside the repository, in-repository and symlink refusal, `.gitignore` `*.dev.conf`). New lines look bash-3.2 safe; `bash -n` not re-run on this version.
5. Minors fixed now: **resolved** (no literal Cf characters in modules/** or tests/** Scala; DBLP venueType fixed and tested; remaining v1 strings are deliberate).
6. Accepted changes with new tests: **resolved** (homonym test; GiantTeam expectation via `PipelineVersions.recordPolicyVersion`, with the component set pinned independently in BlockingAndFeaturesSuite:324-341).

## Major
1. **Smoke run bypasses the manifest-derived run ID, and no output records the commit.** `scripts/run-bounded-pipeline.sh:593-598, :680` generates a random `run-<32 hex>` and passes it as `--run-id`; `HadoopPipeline.resolveRunId` (:181) uses a valid run ID as given, so the manifest is never built; `RunSummary` (:402-430) never writes it; the sample `_run-summary.json` has no git, commit, policy, or manifest fields. On the only cloud path the run ID is not derived from commit, dirty flag, ER versions, and config, and S3 output cannot be traced to its code. Records still carry the composite policy version. Suggested repair: hadoop-engineer always builds and persists the RunManifest (including `build.git-commit`, `build.git-dirty`) with the output (`_run-summary.json` or `_run-manifest.json`), whether the ID was derived or given; infra-engineer has the script pass a label (or record the manifest-derived ID), or documents the random ID. Owners: hadoop-engineer, infra-engineer.

## Minor
2. J03 (DownstreamJobs.scala:89), J06 (:497), J07 (:624-650) and IdentifierConsolidation.scala:57-70 still materialize all values of a key (`Values.sorted`); popular ISSN or topic groups grow with the number of works. Scoped out by rulings-10 item 3 but missing from its carry-over table; needs a human carry-over entry or ruling. Owner: hadoop-engineer.
3. `hadoop.policy-version` set to a code-version-family token (e.g. `scholarchain-hadoop-pipeline-v1`) passes the startup check (HadoopPipeline.scala:234-237, composed without CodeVersion) but throws in every task (`TaskSettings.policyVersion`), or as an uncaught IllegalStateException in `resolveRunId`. Fails loudly. Owner: hadoop-engineer.
4. TestSourceHygieneSuite skips non-UTF-8 files silently (:41-48, :80) and scans only `tests/`; `modules/**/src/test` has no such guard (no Cf literals found today). Owners: test-engineer; module owners.

## Manual actions raised
- Human: re-run `bash -n` on the current `scripts/run-bounded-pipeline.sh` (new lines 363-390).
- Human: cross-check `wt:91b8010570ca529fd60d29422ec844ac` (no record of a cross-check).
- Human: rule on or add a carry-over for the J03/J06/J07 materialization.

## Risks
`git.dirty=true` does not distinguish two different dirty trees (covered by the jar-provenance carry-over); J04 emits twice as many map records; Spark-visible changes (new export, composite policyVersion, new MatchCandidate IDs, DBLP venueType values).
