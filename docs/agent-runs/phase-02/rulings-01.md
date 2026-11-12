# Phase 02 — Human rulings after work order 01 (transcribed by the orchestrator, 2026-11-11)

1. **Spark runtime.** Accept Spark Java/DataFrame-only code compiled against the Scala 2.13 Spark artifacts, running on EMR 7.14, per the spec's instruction to use Java or DataFrame APIs.
   - Project requirement: no Scala-specific Spark APIs — no `spark.implicits`, Scala UDFs, Scala RDD API, case-class encoders, or GraphX.
   - An EMR smoke run of a sample job happens as early as infrastructure allows.
   - Revisit only if that smoke run fails.
2. **Skeleton directories.** Route the empty-directory work to each owning agent: placeholder files only, no logic.
3. **First tests.** test-engineer adds one passing contract test and one `AwsLive`-tagged test, to prove `sbt check` runs tests and skips `AwsLive`.
4. **Verification.** Then rerun `sbt check` from a clean state, confirm the marker updates, and show the `.gitignore` contents.
5. Do not commit. Do not send to code-reviewer yet.

Note: ruling 1 is recorded here as a phase decision. Making it binding in `CLAUDE.md` is a constitutional change (factory-engineer, human ratification, fresh session) and has not been requested yet.
