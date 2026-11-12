# Phase 02 — Review 01 — code-reviewer report (as returned, 2026-11-12)

STATUS: COMPLETE · OWNER: code-reviewer · VERDICT: REQUEST_CHANGES

## BLOCKING (major)

1. **Spark rule plus job shading break ordinary DataFrame calls on EMR.** `CLAUDE.md:72` (Spark API restriction) together with `build.sbt:78-81, 145-150` (spark-sql_2.13 via `for3Use2_13`; `ShadeRule.rename("scala.**" -> "scholarchain.shaded.scala.@1").inAll` on the sparkAnalytics assembly).
   - Failing inputs: any DataFrame call whose Spark signature has a Scala library type: `df.select(col("a"), col("b"))`, `groupBy`, `.agg(c, cs*)`, `join(other, Seq("k"))`, `write.partitionBy`, `Column.isin`, `functions.struct/array/concat`, anything taking or returning Option, Function1, Tuple or Map.
   - Scala 3 compiles them against 2.13 descriptors (for example `select(Lscala/collection/immutable/Seq;)`). `.inAll` rewrites the job's own descriptors to `scholarchain.shaded.scala.*`, while Spark is Provided and keeps the original names, so every such call fails with NoSuchMethodError, even on a Spark-on-2.13 cluster.
   - Without shading it still fails on EMR 7.14: Spark there is built for Scala 2.12, so varargs descriptors use `scala.collection.Seq`, and EMR's Scala 2.12 library would shadow the bundled 2.13 one.
   - Local tests run unshaded on 2.13 and pass, so tests pass while behavior is broken. The ruled EMR smoke run would catch it, but only after code is written under a misleading rule.
   - Fix options: tighten the rule to "no Spark method whose JVM signature mentions a `scala.*` type, reached directly from Scala"; allowed paths are Java shims in `src/main/java` calling the Java `@varargs` forwarders (`select(Column...)`), SQL strings, and Java functional interfaces. Optionally add a build-engineer bytecode check of the Spark assembly. Or reopen ruling 1. Work order 01 Risk 2 understates this.
   - Owners: factory-engineer (rule text, human ratification), build-engineer (shading, optional guard), human (ruling 1).
   - Verified by reading only; the reviewer could not execute this.

## MINOR

1. **The arm64 rule is not enforced** (`CLAUDE.md:73` versus `build.sbt:324` and `Dockerfile:6`). `docker build` gets no `--platform`, so an amd64 host or CI runner produces amd64, which fails on ARM64 Fargate. Fix: pin `--platform linux/arm64` (build-engineer) or reword the rule (factory-engineer). The rule has no written human ruling.
2. **Quoted statuses waive the main-Stop check** (`verify-tests-ran.sh:114-118`). The BLOCKED-ON/FAILED escape matches anywhere in the orchestrator's final message, so quoting one agent's status waives the union check for every stale subagent edit. The old floor is not weakened. Owner: factory-engineer.
3. **Test count is 16, not 17.** The work order 07 hooktest additions are 16 assertions (41 + 16 = 57), not the 17 recorded. Records inaccuracy only. Owner: orchestrator.
4. **Image hardening** (`Dockerfile:18, 26`; `build.sbt:204-211`). There is no mainClass yet, so `java -jar` will fail (known Risk 7). `COPY --chown` leaves app.jar writable by the runtime user; root-owned and read-only would be harder. Owners: build-engineer, service-engineer.
5. **`Tags.AwsLive` is visible only in contractTests** (`Tags.scala:10`). Other projects would have to redefine the tag. Owners: build-engineer, test-engineer.
6. **The "pure functions only" boundary is not enforced by the build** (`build.sbt:170-176`), for hadoop's use of entityResolution (known Risk 8). Owner: build-engineer, code review.

## Gate checks passed

- **No application logic.**
- **Module graph** acyclic and matches `CLAUDE.md`.
- **Single ledger** with guarded copies and no dynamic versions.
- **`check`:** the alias and `markTestRun` ordering are correct.
- **Scopes** are correct, with one JSON library and one test framework.
- **Image:** pinned tag and digest, non-root user, percentage memory flags, no push.
- **No secrets, endpoints or environment reads.**
- **`.gitignore`** has all required entries.
- **Ownership** paths are consistent.
- **Work order 07 hook change** is correct:
  - safe when the glob matches nothing;
  - safe under `set -u`;
  - the loop guard applies only when the orchestrator's own edits are not stale;
  - deleted files are handled;
  - the check is scoped per session;
  - SubagentStop is isolated;
  - no new authority is granted, and the tests can fail.

## Risks noted

- Each orchestrator turn end may re-run `sbt check` (900 s timeout) while edits stay stale.
- The hook's main-Stop `sbt check` may run at the same time as a subagent's `sbt` in the same tree.
- The tests/** projects evict hadoop-client 3.3.4 to 3.4.2 and scala-library 2.13 to 3.x.

## Next gate

1. Owner repairs: factory-engineer for the `CLAUDE.md:72` text; build-engineer for the shading and guard, and optionally `--platform`.
2. Human ratification, which should wait for the Spark rule repair.
3. Re-review in a fresh code-reviewer context.
