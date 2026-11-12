# Phase 03 — Work order 02 — build-engineer: configuration library for core

Context: Phase 3 requires a configuration loader in `modules/core` that reads environment variables plus versioned HOCON or YAML files (`docs/agent-runs/phase-03/prompt.md`). `core` currently depends only on uPickle, so no parser exists. `domain-engineer` will write the loader after this work order.

## Change (your files only: `project/Versions.scala` structure, `build.sbt`)

1. Add Typesafe Config (`com.typesafe:config`, a Java library for HOCON with no Scala dependency) to the ledger as a new named entry, and add it to the `core` project as a Compile dependency. Choose the newest stable release that is at least two weeks old, and verify it against Maven Central with a bounded, read-only `curl` of the `maven-metadata.xml` or search API. Cite the URL.
2. Confirm it introduces no transitive dependency that breaks the rules: no dynamic versions, and no scala-library newer than `Versions.scalaLibraryCeiling`. It must also not violate the `core` rule in CLAUDE.md (no AWS SDK, Hadoop, Spark, or HTTP server dependency).
3. Do not change anything else: the module graph, scopes, aliases, `markTestRun`, packaging.

If you judge that a different library is clearly better (for example, a YAML parser), do not substitute it. Report `BLOCKED-ON` with `BLOCKED-ON OWNER: human`.

## Verify and report

- Run `sbt -batch check` without a pipe, then `echo "EXIT=$?"` (the shell is zsh). Paste the real tail.
- Run `sbt -batch "core/dependencyTree"` if available, or `core/update` plus `show core/libraryDependencies`, and paste the resolved version.
- Your report contract applies. Include the ledger diff.
