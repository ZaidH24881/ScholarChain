Use the factory-engineer agent to add two project rules to CLAUDE.md, citing docs/agent-runs/phase-02/:

Spark code uses only Java and DataFrame APIs (no spark.implicits, Scala UDFs, Scala RDD API, case-class encoders, or GraphX), because EMR 7.14 runs Spark on Scala 2.12 while the build compiles against the Scala 2.13 artifacts. An EMR smoke run of a sample job is required as early as infrastructure allows.
Service container images target linux/arm64, and ECS Fargate task definitions must request the ARM64 runtime platform, to match local builds.
Edit tool only. Run the validator and show the diff. Do not commit.
