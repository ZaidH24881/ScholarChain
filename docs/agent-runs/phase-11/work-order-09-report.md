# Phase 11, work order 09 report (build-engineer): Jackson test-classpath alignment and the Undertow override. Archived and summarized by the orchestrator, 2026-11-20. The results and the version facts are as the agent reported them.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending)
OWNER: build-engineer

FILES MODIFIED: `build.sbt` and `project/Versions.scala`. The orchestrator read the diff.
- New ledger entries: `undertow = "2.3.27.Final"` and `sparkJackson = "2.18.2"`, both with a comment that cites the source. No existing value changed.
- New `undertowOverride`, applied to `services` and to the four `tests/**` projects.
- New `sparkJacksonOverrides` (seven Jackson artifacts), applied to the four `tests/**` projects only.
- No change to `libraryDependencies`, the Provided scopes, other module projects, or assembly.

Facts reported:
- Jackson 2.19.4 comes from `com.anthropic:anthropic-java-core` 3.4.0, which is compile scope in `entityResolution`. The services runtime classpath has no Anthropic SDK. After the change, the adversarialTests classpath has no `*2.19.4.jar` and has seven `*2.18.2.jar`.
- On the services runtime classpath, Undertow moves from 2.3.18.Final to 2.3.27.Final. Transitive effects: jboss-threads 3.5.0 → 3.7.0.Final; jboss-logging 3.4.3 → 3.6.1.Final; new smallrye-common-annotation, -constraint, -cpu and -function at 2.6.0. xnio, wildfly and Java-WebSocket are unchanged.

Narrow results (observed by the agent):
- `adversarialTests/test`: the summary line was cut off in the tool output. The JUnit XML of the same run shows 95 tests, 1 failure, 0 errors, 0 skipped. The failure is the expected WO 01 CDATA failure 1 (hadoop-engineer). GraphKnownCases 10/10 and ResolvedGraph 11/11 now pass.
- `services/test`: Passed: Total 59, Failed 0.
- `contractTests/test`: Passed: Total 4, Failed 0.
- `verifyLedger`: success (54 declarations pinned, mirrors consistent, scala-library 2.13.16 within the ceiling).
- `scalafmtSbtCheck`: success after `scalafmtSbt`.

Process notes:
- One sbt key error (`whatDependsOn`) was a mistake, not a refusal.
- `scalafmtSbt` reformatted the two build files from the shell, so the stop hook did not record it (known limitation 2). A later Edit to `build.sbt` was recorded.
- Resolving the new versions downloaded artifacts from Maven Central through sbt and Coursier. The orchestrator classifies this as normal build-tool resolution. It is not a paid or AWS API (R1 and R2), and spend stays at $0.00.
- No refusals.

Risks reported:
- The Anthropic SDK runs on Jackson 2.18.2 in the cross-module tests. Safe use with Jackson 2.13.4 or later is the agent's understanding and was not verified against the SDK documentation.
- The Undertow 2.3.19 to 2.3.27 release notes were not reviewed.
- The new smallrye-common 2.6.0 and the newer jboss artifacts should be added to the dependency advisory re-check.
