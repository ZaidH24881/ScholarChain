# Phase 5, work order 09: review of work orders 06, 07, and 08 (test speed and the JDK guard)

Owner: `code-reviewer`. The reviewer is read-only: no writes and no Bash.
Issued by: orchestrator, 2026-11-16

## Scope

| Work order | Owner | Files |
|---|---|---|
| 06 | `hadoop-engineer` | `modules/hadoop/src/test/scala/scholarchain/hadoop/LocalRepo.scala`; `modules/hadoop/src/test/scala/scholarchain/hadoop/LocalRepoConfSuite.scala` (new) |
| 07 | `test-engineer` | `tests/adversarial/src/test/scala/scholarchain/tests/adversarial/AdversarialSupport.scala`; `tests/adversarial/src/test/scala/scholarchain/tests/adversarial/AdversarialLocalConfSuite.scala` (new) |
| 08 | `build-engineer` | `build.sbt`; `project/JdkGuard.scala` (new); `project/test-logging/logback-test.xml` (new) |

Context: the work orders and their report records under `docs/agent-runs/phase-05/`:

- `work-order-04-report.md`
- `work-order-06-hadoop-engineer.md`, `work-order-06-report.md`
- `work-order-07-test-engineer.md`, `work-order-07-report.md`
- `work-order-08-build-engineer.md`, `work-order-08-report.md`
- `rulings-03.md`, `rulings-04.md`

## Test evidence (orchestrator-run, pasted per known limitation 9)

Full `sbt -batch check`, run in the foreground as the only sbt process:

```
[info] verifyJdkGuard: accepts 17; rejects '11', '21', '1.8', '17.0.1', '', ' 17', '17 ', '170', null; running JDK 17 accepted
[info] Passed: Total 101, Failed 0, Errors 0, Passed 101   (entityResolution)
[info] Passed: Total 373, Failed 0, Errors 0, Passed 373   (core)
[info] Passed: Total 4, Failed 0, Errors 0, Passed 4       (contractTests)
[info] Passed: Total 47, Failed 0, Errors 0, Passed 47     (adversarialTests)
[info] Passed: Total 109, Failed 0, Errors 0, Passed 109   (hadoop)
[info] markTestRun: updated /Users/zaidhaidry/ScholarChain/.claude/.last-test-run
[success] Total time: 126 s (0:02:06.0), completed Nov 16, 2026, 1:35:00 AM
```

- `.claude/.last-test-run` is dated 01:34:59, newer than every file in scope. The newest file is `build.sbt` at 01:30:24.
- The output is 81.6 KB with no DEBUG lines. The previous run's output was about 57 MB.
- Before these work orders: 11 min 47 s wall time, hadoop 106 tests, adversarial 45 tests.

## Review focus

1. **Poll interval.**
   - Test-only scope: no file under `modules/hadoop/src/main` changed, and no EMR or production configuration changed.
   - Every job submitted in tests inherits the 50 ms interval.
   - `extra` overrides still take precedence in `Adv.localConf`.
   - Check whether the faster polling could hide a race or change job semantics or determinism.
2. **No test weakened.** No test was removed, skipped, re-tagged, or had its assertions changed; compare against the work orders. The new suites make real value checks and would fail without the change.
3. **`TestSourceHygieneSuite`.** The new test files comply with its rules.
4. **Logging.**
   - The logback configuration is build-owned, its path comes from `(ThisBuild / baseDirectory)`, no environment variable is read, and the SLF4J provider is unchanged.
   - Root at WARN must not hide anything a test depends on.
   - The flag also reaches hadoop forked tests, where logback is absent. Confirm that is harmless.
5. **JDK guard.**
   - The `onLoad` placement fails fast for every task without breaking meta-build loading.
   - The predicate is exact.
   - Forked JVMs inherit the checked JDK.
   - The message is clear and contains no secrets.
   - The `check` alias change (`verifyJdkGuard`) is consistent with `markTestRun` and with the definition of done. It was accepted in rulings-04 item 2; the constitutional text is updated at phase close.
   - The `build.sbt` header now says system properties are read. Confirm no environment variables are read.
6. **Ownership.**
   - Each file was written by its owner per the ownership map.
   - `project/Versions.scala` is untouched.
   - No new dependencies were added.

Return `APPROVE` or `REQUEST_CHANGES` with verified findings. Give each finding a severity, a file:line reference, and the owning agent, in your role's report contract.
