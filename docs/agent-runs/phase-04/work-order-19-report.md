# Phase 4 work order 19: build-engineer report (summary recorded by orchestrator)

STATUS: COMPLETE for narrow tasks (`hadoop/compile` success, `scalafmtSbtCheck` success after a format fix, `hadoop/assembly` success). Full `sbt check` left to the orchestrator. No refusals. No plugin or dependency added; `project/Versions.scala` untouched.

## Contract for hadoop-engineer (build.sbt section "Build identity")
- Manifest attributes on the hadoop and sparkAnalytics assemblies (`assembly / packageOptions`): `ScholarChain-Git-Commit: <40 lowercase hex> | unknown`, `ScholarChain-Git-Dirty: true | false`.
- Classpath resource `scholarchain-build.properties` at the hadoop module's classpath root (Compile resourceGenerators; also on Test, runMain, LocalJobRunner, and inside the jar), keys `git.commit`, `git.dirty`; no date comment; rewritten only on change.
- Computed with `git --no-optional-locks -C <repo> rev-parse --verify HEAD^{commit}` and `git status --porcelain --untracked-files=normal` (non-empty → dirty). No timestamps, host, or user. Fallback: `git.commit=unknown`, `git.dirty=true`, warning, build continues.
- `.gitignore`: `*.dev.conf` (keeps `*.example.conf` and `scripts/config/bounded-pipeline.inputs.conf` tracked).

## Observed
- Generated resource: `git.commit=f575642e3433a35f2c55009a134a76b98511a5e4`, `git.dirty=true` (HEAD f575642; tree has uncommitted changes).
- Orchestrator check of the jar manifest (`unzip -p modules/hadoop/target/scala-3.3.7/scholarchain-hadoop-assembly-0.1.0-SNAPSHOT.jar META-INF/MANIFEST.MF`): contains `ScholarChain-Git-Commit: f575642e3433a35f2c55009a134a76b98511a5e4` and `ScholarChain-Git-Dirty: true`, plus `Main-Class: scholarchain.hadoop.HadoopPipelineMain`.

## Risks
`sparkAnalytics/assembly` not run; SHA-256 object-name repositories record `unknown`; any untracked non-ignored file makes `git.dirty=true` until committed.
