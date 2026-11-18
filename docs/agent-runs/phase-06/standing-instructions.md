Standing instructions for Phase 6 (verbatim from the human, 2026-11-17):

Agents use Read, Grep, and Glob (or plain single read-only commands with no pipes) for reading; Bash only for narrow sbt tasks in the foreground; the orchestrator runs the full sbt check, one sbt at a time. Stop on any refusal; the standing re-issue rule for banned characters in read-only search patterns applies.
Spark: Scala 3 with DataFrame and Java APIs only (CLAUDE.md runtime invariants). No GraphX, no spark.implicits, no Scala UDFs, no new graph libraries. Implement components, communities (label propagation), BFS paths, and k-core as iterative DataFrame algorithms with checkpointing, and never collect the graph to the driver.
Bridge measure: cross-community degree and participation coefficient, computed exactly from community membership; document the definitions and limitations. Approximate betweenness is optional and not required.
Inputs: the local slice run's Hadoop outputs and er-v3 entity-resolution decisions with adjudication v2. Unresolved mentions stay separate; report how many.
Tests: tiny hand-checkable fixtures, local[2], one shared Spark session per suite; keep the full sbt check near its current runtime. Spark-on-Java-17 test JVM flags go to build-engineer.
EMR: the bounded EMR Spark run is deferred to the infrastructure/deploy phase, with the deferred Hadoop smoke run (no AWS account or Terraform yet). Prepare the job entry point and a run-manifest-driven local run instead.
Scope: one code-review round; afterwards only true majors get a repair. Everything else is a carry-over.
Do not commit.
