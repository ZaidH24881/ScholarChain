Factory-engineer made all four text fixes, and the validator passes. I re-ran it
  myself: it exited 0, with 335 shell-level passes and 57 of 57 hook tests passing.
  Only CLAUDE.md and docs/agents.md changed, and nothing is committed.

  What this work order changed:
  
  # CLAUDE.md — Runtime platform invariants
  -- **Spark runtime.** ... (Spark 4.0.2, Scala 2.13.16, Corretto 17), and Spark
  code builds against Scala 2.13. Evidence: ...
  +- **Spark runtime.** ... (Spark 4.0.2, Scala 2.13.16, Corretto 17), and Spark
  code is Scala 3 and compiles against Spark's Scala 2.13 artifacts (`for3Use2_13`).
  Evidence: ...

  -- **Spark APIs.** DataFrame and Java APIs remain the preferred Spark APIs, per
  the course specification.
  +- **Spark APIs.** DataFrame and Java APIs remain the preferred Spark APIs, per
  the course specification. Scala-specific Spark APIs (`spark.implicits`, Scala
  UDFs, case-class encoders) do not compile under Scala 3 and must not be used.

  -- **Container architecture.** ... Evidence:
  `docs/agent-runs/phase-02/work-order-08-report.md` (image),
  `docs/agent-runs/phase-02/docker-local-verification.md` (arm64 build).
  +- **Container architecture.** ... Evidence:
  `docs/agent-runs/phase-02/work-order-08-report.md` (image),
  `docs/agent-runs/phase-02/docker-local-verification.md` (arm64 build),
  `docs/agent-runs/phase-02/review-02-evidence-build.txt` (pinned build:
  `dockerLocal: docker build --platform linux/arm64 ...`).

  # docs/agents.md — Known limitations intro
  -Accepted by the human architect on 2026-10-28. These are known properties of the
  deterministic floor, ...
  +Limitations 1 to 12 were accepted by the human architect on 2026-10-28.
  Limitations 13 and 14 were accepted in Phase 2 on 2026-11-12. These are known
  properties of the deterministic floor, ...

  The CLAUDE.md lines above are shown as edits to text from work order 09, which was
  never committed. The real git diff compares against the last commit, so it shows
  the whole "Runtime platform invariants" section as new. The full diff of
  everything not yet ratified since phase-01 is in
  docs/agent-runs/phase-02/work-order-10.patch. That covers work orders 04, 07, 09
  and 10, including the hook and hook-test changes, and the validator output is in
  work-order-10-validate.txt.

  Factory-engineer pointed out that the new limitations line says 13 and 14 "were
  accepted … on 2026-11-12". That's only true once you ratify. If you don't, the
  line needs changing.

  Still open from review 02:
  - Minor 4: the Versions.scala comment overstates what verifyLedger checks. It
    belongs to build-engineer and I haven't sent it.
  - Minor 5: the job-jar proof. I've already captured it.
  
  Ready for your gate:
  1. Ratify work orders 04, 07, 09 and 10, the work order 08 build, and the Scala
     3.3.7 / munit 1.3.3 downgrades. Then commit and start a fresh session. 
  2. MapReduce: rule on whether it runs on emr-spark-8.0.0, and how the Hadoop jar
     gets scala-library. The reviewer advised settling this before any Hadoop job is
     written.
