# Phase 5, work order 28: add the Anthropic Java SDK with its Bedrock backend to `entityResolution` (step b, part 2)

- **Owner:** `build-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-16
- **Authority:** rulings-11 item 3, rulings-12
- **Territory:** `build.sbt` and `project/**`. This includes the structure of `project/Versions.scala`: you add the new entries.

## Background

The entity-resolution adjudication client must work with two backends:

- the Anthropic API, through the official Anthropic Java SDK (`com.anthropic`);
- Amazon Bedrock, through the same SDK's Bedrock backend (`com.anthropic.bedrock.backends`, `BedrockMantleBackend`).

Using one SDK for both keeps the client surface identical. Scala uses the Java SDK. Work order 29 writes the client; this work order adds only the dependency.

## Versions (orchestrator-verified, 2026-11-16)

The GitHub MCP server rejected its token (`401 Bad credentials`), so the orchestrator read the public Maven Central directory listings instead:

- `https://repo1.maven.org/maven2/com/anthropic/anthropic-java/`
- `https://repo1.maven.org/maven2/com/anthropic/anthropic-java-bedrock/`

| Artifact | Version | Published | Notes |
|---|---|---|---|
| `com.anthropic:anthropic-java` | **3.4.0** | 2026-11-02 19:27 | Newest release at least 14 days old. The next release, 3.5.0, was published on 2026-11-04. |
| `com.anthropic:anthropic-java-bedrock` | **3.4.0** | 2026-11-02 19:27 | |

Pin both artifacts at exactly `3.4.0`. You do not need to check the versions yourself; cite this section as the source.

3.x is a new major line. 3.0.0 was published on 2026-10-21. No older SDK version exists in this repository, so nothing needs migrating.

## Required changes

1. **Pinned dependencies.**
   - Add `com.anthropic:anthropic-java` and its Bedrock backend artifact (the module that provides `com.anthropic.bedrock.backends`) to the `entityResolution` project as `Compile` dependencies.
   - Pin both at exactly `3.4.0` in the version ledger, under new names. The section "Versions (orchestrator-verified, 2026-11-16)" above is the source.
   - If `3.4.0` fails to resolve, stop and report. Do not pick another version.
2. **Keep them out of the Hadoop job jar.**
   - `hadoop` depends on `entityResolution`, but only for pure functions. Exclude the SDK and its transitive dependencies from the Hadoop job jar and from the Hadoop runtime classpath, or otherwise ensure they do not end up there.
   - Report the before and after size of the Hadoop job jar, or the dependency list.
   - Do not break `hadoop/test` or `packageJobs`.
3. **Ledger and conflicts.**
   - `verifyLedger` must still pass, and it must cover the new entries.
   - Check for transitive conflicts with the project's single JSON library and with Jackson or OkHttp versions already on any classpath. Report them.
   - Do not add a second JSON library for application use. If the SDK brings Jackson transitively, that is acceptable for the SDK's internal use; report it.
4. **No other changes.**
   - No code changes outside the build.
   - No test changes.
   - No network calls beyond resolving dependencies.

## Standing instructions

- **Reading and searching**
  - Use the Read tool, plus single read-only `ls`, `find`, or `rg -F` commands.
  - Patterns must never contain `(`, `)`, `>`, or `==>`.
  - One command per call: no `;`, `&&`, pipes, redirects, `cd`, or `sed`.
  - Do not read `modules/entity-resolution/gold/`.
- **sbt**
  - Allowed (bare, in the foreground, with timeout 600000):
    - `sbt -batch update`
    - `sbt -batch verifyLedger`
    - `sbt -batch entityResolution/test`
    - `sbt -batch hadoop/test`
    - `sbt -batch packageJobs`
    - `sbt -batch scalafmtCheckAll`
    - `sbt -batch scalafmtSbtCheck`
    - `sbt -batch "show ..."`
  - Not allowed: `sbt fmt`, and the full `sbt check`.
  - If sbt moves to the background, stop and report `BLOCKED-ON`.
- **Refusals:** on any refusal, stop and report `BLOCKED-ON` with the verbatim refusal. A transient "no verdict" error is not a refusal; you may retry once, unchanged.
- **Other limits:** no secrets, and do not commit.

## Done criteria

- The narrow tasks you ran pass.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (entity-resolution-engineer client work order, then full sbt check)`.
- Include:
  - the versions, release dates, and their source;
  - evidence that the SDK is excluded from the Hadoop jar;
  - any transitive conflicts.
- `COMMANDS RUN` lists every tool call.
