# Phase 4 work order 19: build-engineer (commit hash in the job jar; gitignore for local configs)

Owner: build-engineer. Territory: `build.sbt`, `project/**`, `.gitignore`. Follow `work-order-17-route.md` for every tool call.

## Rulings (rulings-10 items 2 and 4)
1. **Embed the git commit hash into the job jar manifest.** hadoop-engineer will include it in the run-ID derivation.
   - Manifest attribute on the hadoop assembly (and the spark assembly, for symmetry): `ScholarChain-Git-Commit: <40-hex>`, plus `ScholarChain-Git-Dirty: true|false`.
   - The same values must be readable at runtime when there is no jar (LocalJobRunner tests and `hadoop/Test/runMain`): generate a managed resource on the hadoop module's classpath, `scholarchain-build.properties` with keys `git.commit` and `git.dirty`. Document both names in build.sbt; hadoop-engineer codes against exactly these names.
   - Determinism: the values come only from the repository state at build time (no timestamps). Outside a git repository, or if git is unavailable, use `git.commit=unknown` and `git.dirty=true` rather than failing the build, and say so in a comment.
   - Prefer plain sbt settings (resourceGenerators, packageOptions / assembly manifest) over a new plugin. A new plugin or dependency needs its version in `project/Versions.scala`; if you believe one is needed, stop and report BLOCKED-ON with owner human.
2. **`.gitignore` entry for local `*.dev.conf` files** (infra-engineer is moving the default smoke config outside the repository; this is a second barrier). The pattern must not ignore `scripts/config/bounded-pipeline.inputs.conf` or any `*.example.conf`.

## Context
- The uncommitted `build.sbt` and `project/Versions.scala` changes from prerequisite 02 are yours; keep them.
- Review finding: `work-order-12-report.md` majors 2 and 4.

## Verification
Narrow sbt tasks only: `sbt -batch hadoop/compile`, `sbt -batch scalafmtSbtCheck`, and `sbt -batch hadoop/assembly` (if it is moved to the background, stop and report "not observed"). Do not run `packageJobs` or the full check. Read the generated `scholarchain-build.properties` under `modules/hadoop/target/` with the Read tool and report its contents.

## Report
Your report contract, plus the manifest attribute names, the resource name and keys, and the gitignore lines.
