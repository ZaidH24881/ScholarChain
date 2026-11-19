# Phase 10, work order 02: services HTTP library, Secrets Manager client, main class

Owner: `build-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `build.sbt`, `project/**` (ledger structure), `docker/**`.

Read `docs/agent-runs/phase-10/standing-instructions.md` and `docs/agent-runs/phase-10/rulings-01.md` (items 3, 4 and 5) first. Process rules (carried from Phases 6–9):
- Reading: Read, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple literal patterns). No pipes or redirects.
- Bash: only narrow sbt (`sbt -batch services/update`, `sbt -batch services/compile`, `sbt -batch verifyLedger`, `sbt -batch "show services/dependencyClasspath"`-style inspection, `sbt -batch fmt`, `sbt -batch scalafmtSbtCheck`), bare and in the foreground, timeout 600000, one at a time. Never the full `sbt check`, never `dockerLocal`.
- Bounded network access only for dependency resolution through sbt (and, if you need a release date, a single read-only lookup of the Maven Central directory listing, as in earlier phases).
- Edits: Write or Edit only.
- No process tools. 8 GB RAM.
- A refusal ends that line of work: report it verbatim and do not retry.
- Do not commit.

## Required

1. **HTTP library (ruling 4).** Prefer Cask (`com.lihaoyi::cask`). Choose the newest Cask release that is at least two weeks old and that satisfies every ledger rule: its `scala3-library_3` is no newer than `Versions.scala` (3.3.7), no classpath resolves `scala-library` newer than `scalaLibraryCeiling` (2.13.16), and uPickle unifies on the ledger value 4.4.3 with no binary incompatibility (check the evicted version and the release notes; uPickle 3.x vs 4.x is a break). If no Cask release qualifies, use the JDK `com.sun.net.httpserver.HttpServer` and add no dependency. No Akka, Pekko, http4s, ZIO-HTTP, or other heavy framework. Add the new ledger entry (with the usual dated provenance comment) and consume it in `services` only.
2. **Secrets Manager (ruling 5).** Add `software.amazon.awssdk:secretsmanager` at `Versions.awsSdk` to `services` only, with `awsSdkHttpExclusions`, so url-connection-client stays the only SDK HTTP implementation.
3. **Main class (ruling 3).** Set `Compile / mainClass` and `assembly / mainClass` for `services` to `scholarchain.services.Main` (the source is written by service-engineer in WO 03; until then the assembly is not built, which is fine). Keep the Dockerfile `ENTRYPOINT ["java", "-jar", ...]`; add `EXPOSE 8080` and a comment that the service role is chosen by `SCHOLARCHAIN_SERVICE_ROLE`. Do not add a `HEALTHCHECK` that needs curl (the base image may lack it); note this in the report instead.
4. Check that the assembly merge strategy still handles the new dependencies (undertow `META-INF/services`, module-info, etc.) and report any change.
5. Change nothing else.

## Done criteria

- `sbt -batch services/update`, `sbt -batch services/compile`, `sbt -batch verifyLedger`, and `sbt -batch scalafmtSbtCheck` pass after your last change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- The report gives: the library chosen and why (resolved versions of scala3-library, scala-library, upickle, undertow or none), new ledger entries, every changed file, and `COMMANDS RUN`, listing every tool call.
