# Phase 8, work order 01 report (build-engineer), summarized by the orchestrator

STATUS: BLOCKED-ON (orchestrator, full sbt check pending)

- `build.sbt`: new `awsSdkBedrockRuntime` = `"software.amazon.awssdk" % "bedrockruntime" % Versions.awsSdk` with `awsSdkHttpExclusions`; `rag` now has `libraryDependencies ++= Seq(slf4j, awsSdkBedrockRuntime)`; header comment updated.
- `project/Versions.scala`: doc comment of `awsSdk` only; no value or entry changed.
- Resolved: `bedrockruntime-2.57.8.jar` on the rag runtime classpath. Only HTTP client: `url-connection-client-2.57.8` (no netty, apache, apache5). Also present: `eventstream`, `http-auth-aws-eventstream` (2.57.8), `reactive-streams-1.0.4`, SDK-shaded `third-party-jackson-core`.
- Passed, one at a time: `rag/update`, `export rag/Runtime/dependencyClasspath`, `rag/Test/compile`, `verifyLedger` (52 declarations pinned; scala-library 2.13.16 at ceiling), `scalafmtSbtCheck`. No refusals.
- Risk: services assembly grows by the bedrockruntime jar; streaming Bedrock operations need the excluded async client (sync InvokeModel for Titan is unaffected).
- 15 tool calls, listed in the agent's report.
