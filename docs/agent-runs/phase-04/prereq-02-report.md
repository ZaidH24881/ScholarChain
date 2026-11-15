# Phase 4 prerequisite 2: build-engineer report (summary recorded by orchestrator)

STATUS: BLOCKED-ON (jar-content verification only). Owner of block: factory-engineer and the human (guard-dangerous.sh policy).

## Changes
- `build.sbt`: `emrJobAssembly` split into `emrJobAssemblyCommon`, `sparkJobAssembly` (still excludes `scala-library-*.jar`), and `hadoopJobAssembly` (bundles scala-library 2.13.16 and scala3-library_3, unshaded). New task `verifyBundledScalaLibrary`; `hadoop/assembly` depends on it and fails unless exactly one scala-library jar is bundled and it is no newer than `Versions.scalaLibraryCeiling`.
- `project/Versions.scala`: doc comment on `scalaLibraryCeiling` only. No ledger names or values changed.
- Hadoop test dependencies: none added. LocalJobRunner and LocalClientProtocolProvider are already in `hadoop-client-api-3.4.2.jar` (Provided, so on the Test classpath). Mini-cluster judged unjustified.

## Results reported by the agent
- `sbt check`: 201 + 4 tests passed; `verifyLedger: resolved scala-library 2.13.16 (ceiling 2.13.16)`; marker updated.
- `sbt packageJobs`: both assemblies built; log line `hadoop assembly: bundling scala-library 2.13.16 unshaded`.

## Orchestrator verification (control rule 11)
`stat -f '%m'`: `.claude/.last-test-run` 1794643709 > `build.sbt` 1794643696 > `project/Versions.scala` 1794643649. Marker is fresh.

## Refusals (verbatim, abbreviated)
- Run 17 (LocalJobRunner probe via `sbt hadoop/Test/console`): `Blocked: Output redirection targets '$s/in/x.txt', which cannot be resolved to a literal repository path.`
- Run 22 (jar listing with `unzip -l | awk 'NR>3{print $4}'`): `Blocked: Output redirection would modify '3{print' outside the territory of 'build-engineer'.` Likely false positive: `>` inside an awk program parsed as a redirect.

## Open
- Jar-content facts are unverified.
- LocalJobRunner sufficiency is unproven; follow-up feature test for hadoop-engineer.
- MapReduce support on emr-spark-8.0.0 is not explicitly documented (prereq-01).
