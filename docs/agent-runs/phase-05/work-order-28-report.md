# Phase 5, work order 28: report record (orchestrator)

- **Agent:** `build-engineer`
- **Agent status:** `BLOCKED-ON` (owner: orchestrator). There were no refusals, and the agent did not touch `gold/`.

## Change

| File | Change |
|---|---|
| `project/Versions.scala` | Adds `anthropicJava = "3.4.0"`. |
| `build.sbt` | Adds `anthropicSdk` (`anthropic-java` and `anthropic-java-bedrock`, both 3.4.0) to `entityResolution` in Compile scope. |
| `build.sbt` | Adds `excludeDependencies ++= ExclusionRule(organization = "com.anthropic")` to `hadoop`. |

Transitive artifacts that resolved alongside: `anthropic-java-core`, `anthropic-java-client-okhttp`, and `anthropic-java-aws`, all 3.4.0.

## Narrow results (agent-reported)

| Check | Result |
|---|---|
| `update` | ok |
| `verifyLedger` | 46 declarations pinned |
| `entityResolution/test` | 202/202 |
| `hadoop/test` | 118/118 |
| `packageJobs` | ok |
| `scalafmtSbtCheck` | ok |
| `scalafmtCheckAll` | ok |

## Hadoop exclusion evidence

- `hadoop/Runtime/managedClasspath` is the same before and after the change: the same 9 jars.
- The hadoop Compile and Test classpaths contain no `com.anthropic`, Jackson, OkHttp, Kotlin, or AWS SDK jars.
- The Hadoop job jar did not change: 12,252,683 bytes, hash `99aa4e2d…`. The assembly step reported it as up to date.

## New transitive libraries in `entityResolution`

These need human security review (rulings-12):

- Jackson 2.19.4, plus victools jsonschema-generator
- OkHttp 4.12.0 and okio 3.6.0
- Kotlin stdlib 1.9.x
- slf4j-api 2.0.16 (not pinned in the ledger)
- AWS SDK v2 2.46.8, the first AWS SDK in the build
- OpenTelemetry API, swagger-annotations, and standardwebhooks

Application JSON still uses uPickle.

## Risks (need human rulings; not blocking work order 29)

1. **Latent Jackson split on the cross-module test classpaths.**
   - The SDK brings `jackson-databind` 2.19.4, which overrides Spark's 2.18.x. Spark's `jackson-module-scala_2.13` stays at 2.18.2.
   - The first cross-module test that starts a SparkSession will likely fail. No such test exists today.
   - Possible fixes, both owned by `build-engineer`:
     - exclude `com.anthropic` from the cross-module test projects, or
     - pin Jackson to 2.18 with `dependencyOverrides`.
2. **No build-time guard against `com.anthropic` on the hadoop classpath.** Nothing currently stops a later change from putting it back. A `verifyLedger` check is an option.
