# Phase 11, work order 09: align Jackson on the cross-module test classpath (repair loop, round 1)

Owner: `build-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `prompt.md` (repair loop), WO 01 failures 2 and 3 (`work-order-01-report.md`).
Territory: `build.sbt` and `project/**` only. **Test scope only: no change to any production classpath, packaged jar, or Provided scope.**

Read first: `docs/agent-runs/phase-11/common-rules.md` (binding; restated below), `work-order-01-report.md` (failures 2 and 3), `build.sbt` (`crossModuleDeps`, `crossModuleTestProject`, `sparkProvided`, `forkedTestSettings`), and `project/Versions.scala`.

## Defect
In the four `tests/**` projects (`contractTests`, `integrationTests`, `endToEndTests`, `adversarialTests`), a local SparkSession fails to start: `java.lang.ExceptionInInitializerError` in `org.apache.spark.rdd.RDDOperationScope`, "Scala module 2.18.2 requires Jackson Databind version >= 2.18.0 and < 2.19.0 - Found jackson-databind version 2.19.4". `jackson-module-scala_2.13` 2.18.2 comes from Spark 4.0.2. `jackson-databind`, `core` and `annotations` 2.19.4, plus `jackson-module-kotlin` 2.19.4, come from another module on the merged classpath (likely the Anthropic SDK through `rag` or `entityResolution`). The test-engineer reports that the module's own `sparkAnalytics` tests are not affected.

## Required
1. Find which dependency brings in Jackson 2.19.4 on the cross-module test classpath, using one narrow sbt task (for example `sbt -batch "show adversarialTests/Test/update"` or `evicted`).
2. Make the Jackson family consistent on the cross-module test classpath only, so that a local SparkSession starts there. Choose the smallest change, for example test-scoped `dependencyOverrides` in `crossModuleTestProject`. Any new version value must go in the ledger `project/Versions.scala` as an exact pin, and `verifyLedger` must still pass. Explain why the chosen versions are safe for both Spark 4.0.2 and the code that brought in 2.19.4, as far as the cross-module tests exercise it.
3. Do not change module classpaths, `Provided` scopes, or the services or job jars. If the only fix needs a production classpath change or a major-version change, stop and report `BLOCKED-ON` with the human as owner (R9).

## Item B: Undertow override (R4, `dependency-review.md`)
4. Add a ledger entry `undertow` with the value `2.3.27.Final` in `project/Versions.scala`, with a comment that cites `docs/agent-runs/phase-11/dependency-review.md` (CVE-2025-12543, CVE-2025-9784, CVE-2024-4109). Add `dependencyOverrides += "io.undertow" % "undertow-core" % Versions.undertow` in the `services` settings, and on any other project whose classpath carries Cask. This is a patch bump within 2.3.x. Report every transitive version that changes as a result (xnio, jboss-threads, wildfly-common).
5. Run `sbt -batch services/test` (59 tests; the loopback-server Lifecycle and ApiExamples suites must pass) and `sbt -batch "show services/Runtime/fullClasspath"` to confirm that 2.3.27.Final resolved.

## Commands (one at a time, foreground, no pipes, no background runs)
- `sbt -batch adversarialTests/test`: the two Spark suites must now start. Their assertions may fail, and that is fine: report the exact counts and the failing test names. Do not change any test.
- `sbt -batch contractTests/test`
- `sbt -batch verifyLedger`
- `sbt -batch scalafmtSbtCheck`

## Report
Use your role's report contract. Include the before and after Jackson versions on the classpath, the exact change, and every test count line. Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
