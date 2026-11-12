The fresh code-reviewer returned APPROVE with no blocking findings and six minor
  ones; it doesn't think any of them need to hold up ratification. Nothing is
  committed.

  Review 01 findings:
  
  ┌────────────────────────┬────────────────────────────────────────────────────┐
  │        Finding         │                       Status                       │
  ├────────────────────────┼────────────────────────────────────────────────────┤
  │ Major 1: renamed Scala │ Resolved. No rename remains, the job jars leave    │
  │  library breaking      │ out only scala-library, and Spark 4.0.2 and Scala  │
  │ Spark calls            │ 3 now agree on Scala 2.13                          │
  ├────────────────────────┼────────────────────────────────────────────────────┤
  │ Minor 1: arm64 not     │ Resolved: --platform linux/arm64                   │
  │ enforced               │                                                    │
  ├────────────────────────┼────────────────────────────────────────────────────┤
  │ Minor 2: quoted status │ Resolved as documented: limitation 14 matches the  │
  │  waives the Stop check │ hook                                               │
  ├────────────────────────┼────────────────────────────────────────────────────┤
  │ Minor 3: 16, not 17    │ Resolved                                           │
  ├────────────────────────┼────────────────────────────────────────────────────┤
  │ Minor 4: image         │ Partly resolved. The jar is now root-owned and     │
  │ hardening              │ read-only. services still has no main class, which │
  │                        │  is service-engineer's work later                  │
  ├────────────────────────┼────────────────────────────────────────────────────┤
  │ Minors 5 and 6: shared │                                                    │
  │  tag, purity           │ Deferred by your ruling                            │
  │ enforcement            │                                                    │
  └────────────────────────┴────────────────────────────────────────────────────┘

  New minor findings:
  1. Ambiguous wording. "Spark code builds against Scala 2.13" (CLAUDE.md:72) could
     be read as "write the Spark module in Scala 2.13". Suggested wording: "Spark
     code is Scala 3 and compiles against Spark's Scala 2.13 artifacts
     (for3Use2_13)". Owner: factory-engineer.
  2. Old evidence for the arm64 rule. It cites docker-local-verification.md, which
     predates the --platform pin. Owner: factory-engineer for the citation; I've now
     captured the missing evidence.
  3. Wrong acceptance date. The known-limitations heading says everything was
     accepted on 2026-10-28, but limitations 13 and 14 are new and unratified.
     Owner: factory-engineer.
  4. Overstated comment. Versions.scala:14-15 says verifyLedger checks resolved
     versions for floating ranges, but it checks only declared ones. This predates
     Phase 2. Owner: build-engineer.
  5. No orchestrator proof that the job jars leave out scala-library. The reviewer
     judged the exclusion setting itself correct; I've now captured the proof.
  6. Advisory: the new rule drops the old list of Scala-specific Spark APIs.
     spark.implicits, Scala UDFs and the like don't compile under Scala 3, so agents
     will find out by trial instead of from the rule.

  Gate re-check: every item from prompt.md passes:
  - no application logic;
  - no cycles in the module graph;
  - a single version ledger;
  - check and the marker run in the right order;
  - correct scopes;
  - a pinned, non-root image with percentage memory flags;
  - no secrets, endpoints or environment reads;
  - .gitignore complete;
  - the hook change doesn't weaken any existing protection.
  
  The new packaging, the version ceiling check, the Dockerfile and the rewritten
  rules were all judged correct.

  Evidence I captured after the review (covers minors 2 and 5): sbt packageJobs 
  dockerLocal exited 0.
  - Job jars: each has 677 scala/ classes, all from the Scala 3 library. None of
    scala-library's markers are present (scala/collection/, Predef,
    library.properties), and there's nothing renamed and nothing from org/apache/.
  - Image: built with --platform linux/arm64 and runs as aarch64 under user 10001.
    app.jar is root-owned with mode 444, and its directory is root-owned with
    mode 755.

  The details are in docs/agent-runs/phase-02/review-02-report.md and
  review-02-evidence-build.txt.

  Risks the reviewer noted:
  - Scala 3 on Spark 4 is unproven until the EMR smoke run.
  - An arm64 build on an amd64 continuous-integration runner needs emulation,
    otherwise it fails.
  - The constitutional changes are already active even though they're unratified.
  
  Decisions for you:
  1. MapReduce. Rule on whether MapReduce runs on emr-spark-8.0.0, and how the
     Hadoop job jar gets scala-library. The reviewer recommends settling both before
     hadoop-engineer writes any jobs. If hadoop jar isn't supported, the "Hadoop
     MapReduce on Amazon EMR" line in the project description also needs a ruling.
  2. Minor fixes. Say whether to send minors 1, 3 and 6 (and the citation in 2) to
     factory-engineer, and 4 to build-engineer, before you ratify.
  3. Ratification. Ratify work orders 04, 07 and 09 together with the build, approve
     the Scala 3.3.7 and munit 1.3.3 downgrades, then commit and start a fresh
     session.
