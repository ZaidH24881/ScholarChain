# Phase 02 — Work order 08 — build-engineer: retarget to emr-spark-8.0.0 and address review 01

Rulings: `docs/agent-runs/phase-02/rulings-02.md`, items 1 and 2. Review: `docs/agent-runs/phase-02/review-01-report.md` (major 1; minor 1 and 4). Your previous report: `work-order-01-report.md`.

## Changes (your files only: build.sbt, project/**, docker/**)

1. **Runtime target.** The new target is `emr-spark-8.0.0` (Spark 4.0.2, Scala 2.13.16, Corretto 17). Verify these values against the public AWS EMR release guide; the aws-docs MCP server is down, so use bounded read-only `curl` of docs.aws.amazon.com as you did before. Update the ledger: `emrRelease`, `spark` 4.0.2, and `hadoop` to the version emr-spark-8.0.0 ships (cite the guide page). If the guide contradicts any value in the ruling, stop and report `BLOCKED-ON` with `BLOCKED-ON OWNER: human` and the evidence. Do not substitute values.
2. **No Scala shading or bundling in job jars.**
   - Remove the `scala.**` shade rule from the hadoop and sparkAnalytics assemblies.
   - Exclude the Scala standard library (scala-library, and scala3-library if possible) from the job jars, because the cluster provides it. Say exactly what is excluded and how; for example `assemblyPackageScala / assembleArtifact := false`, or Provided scoping.
   - State plainly whether Scala 3 job code can then run on a cluster that provides only Scala 2.13.16. Scala 3 code needs `scala3-library_3` at runtime, and the cluster does not ship it. If it cannot run, do not hide it: choose a defensible packaging (for example bundle `scala3-library_3` unshaded, but not scala-library) and explain why, or report `BLOCKED-ON` human.
3. **scala-library ceiling.** Make sure the scala-library version the build resolves, for compile and for packaged and test classpaths, is not newer than 2.13.16. Note that the Scala 3.3.x standard library depends on a specific scala-library 2.13.x, so check whether Scala 3.3.9 pulls a newer 2.13 library and resolve the conflict (Scala version choice, dependency override, or a documented `BLOCKED-ON`). Add a check to `verifyLedger` (or similar, run by `check`) that fails if the resolved scala-library is newer than the ledger's ceiling.
4. **Hadoop MapReduce support.** From the release guide, confirm whether Hadoop MapReduce jobs (YARN MapReduce, `hadoop jar`) are supported on emr-spark-8.0.0. Report what the guide says, with URL and quote. Do not change the hadoop module if it is unsupported; report it as a risk for a human ruling.
5. **Image.**
   - Pin `docker build --platform linux/arm64` in `dockerLocal`. Optionally add `--platform` to the Dockerfile `FROM` line, keeping the digest pin.
   - Make `/opt/scholarchain/app.jar` root-owned and read-only (for example `COPY --chown=root:root --chmod=0444`), with the runtime user still 10001 and still able to read it.
   - Docker is running. Run `sbt dockerLocal` and confirm the platform, user, and jar ownership and mode with read-only `docker image inspect` and `docker run --rm --entrypoint ...`. Do not push.
6. Keep everything else unchanged: the module graph, scopes, aliases, `markTestRun`, and no environment reads.

## Verify and report

- Run `sbt -batch check`, `sbt -batch packageJobs`, and `sbt -batch dockerLocal`, each without a pipe, followed by `echo "EXIT=$?"` (the shell is zsh). Paste the real tails.
- For each job jar, list its contents: confirm there are no `scala/` classes (or exactly which Scala runtime is bundled, if step 2 required one), no `scholarchain/shaded/`, and no `org/apache/`.
- Report:
  - the complete new ledger, with the old to new delta;
  - the MapReduce support finding;
  - the resolved scala-library version;
  - packaging choices;
  - the image verification;
  - the risks, especially any remaining Scala 3 runtime gap on the cluster.
- Your report contract applies.
