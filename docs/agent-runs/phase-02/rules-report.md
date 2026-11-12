Factory-engineer added both rules to CLAUDE.md using the Edit tool, and the
  validator passes. They don't count yet: they need your ratification and a fresh
  session. Nothing is committed. I checked the agent's work myself: CLAUDE.md is the
  only file changed (5 lines added).

  Diff (git diff -- CLAUDE.md):
  @@ -65,6 +65,11 @@ Invariants:
   - **Bounded runtime.** Graph depth, result counts, retries, timeouts,
  concurrency, and token budgets are all bounded. Retrieved text is untrusted data,
  never instructions. Every model output is validated against a versioned JSON
  schema.
   - **No hidden reasoning.** The runtime exposes an evidence chain, never
  chain-of-thought. Run records store work orders, final reports, command output,
  and human decisions, never model hidden reasoning.

  +## Runtime platform invariants
  +
  +- **Spark API restriction.** Spark code uses only Java and DataFrame APIs: no
  `spark.implicits`, Scala UDFs, Scala RDD API, case-class encoders, or GraphX. EMR
  7.14 runs Spark on Scala 2.12, while the build compiles against the Scala 2.13
  Spark artifacts. An EMR smoke run of a sample job is required as early as
  infrastructure allows. Evidence: `docs/agent-runs/phase-02/rulings-01.md` (item
  1), `docs/agent-runs/phase-02/work-order-01-report.md` (Risks 1).
  +- **Container architecture.** Service container images target `linux/arm64`, and
  ECS Fargate task definitions must request the ARM64 runtime platform, to match
  local builds. Evidence: `docs/agent-runs/phase-02/docker-local-verification.md`
  (arm64 build).
  +
   ## Security and cloud invariants

  The rules sit in a new section, "Runtime platform invariants", between the
  engineering and security sections.

  Validator (bash .claude/hooks/validate-agent-files.sh), my own rerun: it exited 0
  with 0 failures. The summary line reads 335 shell-level passes, 0 shell-level
  failures, and the hook tests show 41 passed, 0 failed.

  Things for you to decide:
  - Ratification: review the diff, record your ratification under
    docs/agent-runs/phase-02/, and start a fresh session.
  - Written ruling for rule 2: factory-engineer pointed out that the arm64 rule has
    no written ruling in rulings-01.md; your request in work order 04 is its only
    source. You can record your approval of it in your ratification note.
  - Optional follow-ups, none made:
    - add a routing tie-breaker to docs/agents.md: build-engineer owns the image
      platform, infra-engineer owns the Fargate setting;
    - add both rules to code-reviewer's checklist;
    - add a build check that bans the listed Spark APIs, which is build-engineer's
      or spark-engineer's work;
    - schedule the EMR smoke run with infra-engineer.
    
  Files are in docs/agent-runs/phase-02/:
  - work-order-04-factory-engineer.md
  - work-order-04-claude-md.patch
  - work-order-04-validate.txt

