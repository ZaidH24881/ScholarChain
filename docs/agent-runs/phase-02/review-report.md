Code-reviewer returned REQUEST_CHANGES, with one blocking finding and six minor
  ones; everything else on your gate list passed. Nothing is committed. Here is its
  full report, lightly condensed; the full text is saved in
  docs/agent-runs/phase-02/review-01-report.md.

  Blocking (major)

  1. The Spark rule and the Spark job packaging together make ordinary DataFrame
  code fail on EMR. The reviewer cites CLAUDE.md:72 (the Spark API restriction) and
  build.sbt:78-81 and 145-150 (Spark compiled for Scala 2.13, and the job jar's
  renaming of the bundled Scala library: ShadeRule.rename("scala.**" ->
  "scholarchain.shaded.scala.@1").inAll).

  - Which calls fail: any DataFrame call whose Spark signature includes a Scala
    library type. Examples:
    - df.select(col("a"), col("b")), groupBy and .agg(c, cs*);
    - join(other, Seq("k")) and write.partitionBy;
    - Column.isin and functions.struct/array/concat;
    - anything that takes or returns Option, Function1, Tuple or Map.
  - Why the renamed jar fails:
    - Scala 3 compiles those calls against Spark's Scala 2.13 signatures, for
      example select(Lscala/collection/immutable/Seq;).
    - The .inAll rename then rewrites the job's own call sites to
      scholarchain.shaded.scala.*.
    - Spark isn't in the jar, so its methods keep the original names. Every such
      call fails with NoSuchMethodError, even on a cluster running Spark for Scala
      2.13.
  - Removing the rename doesn't help on EMR 7.14. Spark there is built for Scala
    2.12, whose signatures use scala.collection.Seq, so the calls still don't match.
    EMR's Scala 2.12 library would also take precedence over the bundled 2.13 one.
  - Why it's blocking:
    - The rule presents the DataFrame API as safe when most realistic DataFrame code
    - Local tests run without the rename against Spark 2.13, so they pass while the
      job is broken.
    - The planned EMR smoke run would catch it, but only after spark-engineer has
      written code under a misleading rule. 
  - Fix options:
    - Tighten the rule to: no Spark method whose JVM signature mentions a scala.*
      type may be called directly from Scala. The allowed routes would be Java shims
      under src/main/java that call Spark's Java-facing overloads (such as
      select(Column...)), SQL strings, and Java functional interfaces.
    - Optionally, build-engineer adds a build check that scans the Spark job jar for
      such calls. 
    - Or you reopen ruling 1.
  - Context: build-engineer's original Risk 2 ("string-named classes") understated
    this.
  - Owners: factory-engineer for the rule text, build-engineer for the packaging and
    optional check, you for ruling 1.
  - Basis: the reviewer worked this out from reading the code and couldn't run it.
  
  I think the finding holds. The renaming rewrites the job's calls but not Spark's
  own code, and Scala 2.12 and 2.13 really do use different collection types in
  those signatures.

  Minor

  1. The arm64 rule isn't enforced (CLAUDE.md:73 versus build.sbt:324 and
     Dockerfile:6). docker build isn't given --platform, so the image was arm64 only
     because this Mac is. A build on an amd64 machine or CI runner would produce
     amd64, which fails on ARM64 Fargate. The fix is to pin --platform linux/arm64
     (build-engineer) or reword the rule (factory-engineer). The rule also has no
     written ruling from you.
  2. One quoted status line waives the new Stop check (verify-tests-ran.sh:114-118).
     The hook lets the stop through if STATUS: BLOCKED-ON or STATUS: FAILED appears
     anywhere in my final message. So if I quote one agent's blocked status, the
     check is waived for every other agent's stale edits too. It doesn't weaken the
     old protection, but it limits what the new check adds. Owner: factory-engineer.
  3. Wrong test count in my records. Work order 07 added 16 hook tests, not the 17 I
     reported (41 + 16 = 57). I repeated factory-engineer's number without checking
     it, so this one is my error. Owner: orchestrator.
  4. Image:
     - services has no main class yet, so java -jar would fail; this is already a
       known risk.
     - COPY --chown lets the runtime user write to app.jar. Owning it by root and
       making it read-only would be safer.
     - Owners: build-engineer and service-engineer.
  5. Tags.AwsLive is visible only in tests/contracts, so other test projects would
     have to redefine it. Owners: build-engineer and test-engineer.
  6. The build doesn't enforce the "pure functions only" limit on what hadoop may
     use from entityResolution; this is already a known risk. Owners: build-engineer
     and code review.

  Gate checks that passed

  - No application logic anywhere.
  - The module graph has no cycles and matches CLAUDE.md.
  - Every version comes from the single ledger, the copied versions are guarded, and
    nothing floats.
  - check and markTestRun run in the right order.
  - Scopes are correct: Hadoop and Spark Provided, tests Test, logging Runtime.
    There's one JSON library and one test framework.
  - The image is pinned by tag and digest, runs as non-root, uses percentage memory
    flags and is never pushed.
  - No secrets, endpoints or environment reads.
  - .gitignore has every required entry.
  - Every path matches its owner.
  - The work order 07 hook change is correct:
    - it's safe when no state files exist or when variables are unset;
    - the loop guard applies only when my own edits aren't stale;
    - deleted files are handled;
    - it stays within one session;
    - a subagent's stop still checks only that agent's edits;
    - it grants no new authority, and its tests can fail.

  Other risks it noted:
  - Every turn I end may re-run sbt check (up to 900 seconds) while a subagent's
    edits stay stale.
  - The hook's sbt check could run at the same time as a subagent's sbt in the same
    folder.
  - The test projects pull mismatched Hadoop-client and Scala-library versions.
  
  Decisions for you

  1. Spark (blocking): choose one:
     - tighten the rule to the "no scala.* in the signature, Java shims allowed"
       version, plus build-engineer's packaging and check changes;
     - or reopen ruling 1, for example to choose a different Spark runtime.

     The reviewer recommends holding ratification of the work order 04 rules until
     this is settled.
  2. arm64: have build-engineer pin --platform linux/arm64 in dockerLocal, or have
     factory-engineer reword the rule.
  3. Minor items: tell me which ones to send to their owners now, if any. After the
     repairs, the next step is your ratification, then a fresh code-reviewer
     re-review.

