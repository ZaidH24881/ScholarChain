# Phase 5 rulings 03 (human, after work orders 03 and 04; recorded by orchestrator)

1. **Code review.** Send work orders 02 and 03 to `code-reviewer` now. It runs no sbt, so it may run in parallel with other work.
2. **Work order 04 decisions.**

   | Item | Decision |
   |---|---|
   | P1a (`hadoop-engineer`) | Approved |
   | P1b (`test-engineer`) | Approved |
   | P3 (`build-engineer`) | Approved |
   | P2, P4 | Held until measured |
   | P5 to P7 | Rejected |

   - Send P1a, P1b, and P3 as three separate work orders. Each runs only narrow sbt tasks, and only one sbt runs at a time.
   - After they land, the orchestrator runs one full `sbt check` and reports the measured wall time. If it is under 5 minutes, P2 and P4 are dropped.
3. **JDK guard.** `build-engineer` also adds a JDK guard: the build fails fast, with a clear message, when sbt runs on any JDK other than 17.
4. Do not commit.
