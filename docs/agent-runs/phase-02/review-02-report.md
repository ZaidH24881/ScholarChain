# Phase 02 — Review 02 — code-reviewer report (condensed record, 2026-11-12)

STATUS: COMPLETE · OWNER: code-reviewer · VERDICT: **APPROVE**. No major findings; 6 minor findings.

## Status of the review-01 findings

| Finding | Status |
|---|---|
| Major 1 (shading and the Spark rule) | RESOLVED. No ShadeRule remains; the job jars exclude only scala-library; Spark 4.0.2 and Scala 2.13 descriptors match; the rule is replaced. |
| Minor 1 (arm64 not enforced) | RESOLVED (`--platform linux/arm64`, build.sbt:361-369) |
| Minor 2 (quoted-status waiver) | RESOLVED as documented: limitation 14, accurate against verify-tests-ran.sh:114-118 |
| Minor 3 (16, not 17) | RESOLVED |
| Minor 4 (image hardening) | PARTIAL. The jar is root:root 0444 in a root 0755 directory; services still has no mainClass, which is service-engineer's work in a later phase |
| Minor 5 (shared AwsLive tag) | DEFERRED by the human (rulings-02 item 5) |
| Minor 6 (hadoop/entityResolution purity) | DEFERRED by the human (rulings-02 item 5) |

## New minor findings

1. **"Spark code builds against Scala 2.13" (`CLAUDE.md:72`) can be misread as Scala 2.13 source.** Suggested wording: "Spark code is Scala 3 and compiles against Spark's Scala 2.13 artifacts (`for3Use2_13`)". Owner: factory-engineer.
2. **The arm64 rule cites `docker-local-verification.md`, which predates the `--platform` pin**, and no orchestrator evidence of the pinned build existed. Owners: factory-engineer (citation) and orchestrator (evidence).
3. **The known-limitations heading says "Accepted … 2026-10-28"**, but limitations 13 and 14 are new and unratified. Owner: factory-engineer.
4. **The `Versions.scala:14-15` comment overstates `verifyLedger`.** It says resolved dynamic revisions are checked, but only declared ones are (pre-existing). Owner: build-engineer.
5. **No orchestrator evidence that the job jars exclude scala-library.** The filter itself is correct. Owner: orchestrator.
6. **The rewritten rule drops the Scala-specific Spark API list** (`spark.implicits`, Scala UDFs and so on). These fail at compile time under Scala 3, but agents will learn that by trial. Advisory. Owners: factory-engineer and the human.

## Gate re-check

Every item in prompt.md passes:
- no application logic;
- acyclic graph;
- single ledger;
- `check` and `markTestRun` ordering;
- scopes;
- the image;
- no secrets, endpoints or environment reads;
- `.gitignore`;
- hook floor not weakened.

## Correctness of the new work

- Scala 3.3.7 with bundled scala3-library_3 on Spark 4.0.2 / Scala 2.13.16 is sound in principle. ClosureCleaner and lambda serialization, and the `--add-opens` list, still need the EMR smoke run.
- The `assemblyExcludedJars` filter is correct.
- The ceiling check is sound.
- The Dockerfile is correct and keeps the FROM-mirror regex compatible.
- The CLAUDE.md rules match rulings-02.

## Risks noted (not findings)

- MapReduce on emr-spark-8.0.0: if `hadoop jar` is unsupported, the "Hadoop MapReduce on Amazon EMR" project identity needs a ruling, possibly a separate EMR release.
- The hadoop jar's scala-library at runtime is unverified for MR task JVMs. A missing library fails at runtime with NoClassDefFoundError. Settle this before hadoop-engineer writes the first job.
- Constitutional work orders 04, 07 and 09 are already live, unratified (limitation 8).
- `--platform linux/arm64` on an amd64 host without QEMU fails closed. CI needs emulation or an arm64 runner.

## Orchestrator evidence captured after the review (closes the evidence gaps in minors 2 and 5)

`sbt -batch packageJobs dockerLocal` exited 0 (`review-02-evidence-build.txt`): `dockerLocal: docker build --platform linux/arm64 ...`, `built local image scholarchain-services:local (not pushed)`.

Job jars: hadoop (hash 8c1430c0…) and spark (hash fa82ed61…). Each has 1292 entries:
- `scala/` 677, all from scala3-library_3 (for example `scala/deriving/` 8);
- `scala/collection/` 0, `scala/Predef.class` 0, `library.properties` 0;
- `scholarchain/shaded/` 0;
- `org/apache/` 0.

Image `sha256:3678ad2f…40f0`:
- arch arm64, OS linux, User 10001:10001;
- `/opt/scholarchain` root:root 755;
- `/opt/scholarchain/app.jar` root:root 444;
- `uname -m` → aarch64.
