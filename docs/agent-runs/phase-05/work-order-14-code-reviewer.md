# Phase 5, work order 14: review of work order 11 (config minor repairs and strict integers for every key)

- **Owner:** `code-reviewer` (read-only; no writes, no Bash)
- **Issued by:** orchestrator, 2026-11-16
- **Human rulings (2026-11-16):**
  - The four minor findings on `prepare-dblp-slice.sh` (work order 13) are carry-overs.
  - This review is approved to run now.

## Scope

Files changed by `domain-engineer` in work order 11:

- `modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala`
- `modules/core/src/test/scala/scholarchain/core/config/ConfigLoaderSuite.scala`
- `modules/core/src/test/scala/scholarchain/core/config/EntityResolutionConfigSuite.scala`
- `modules/core/src/test/scala/scholarchain/core/config/StrictIntegerConfigSuite.scala` (new)

Formatting: the human ran `sbt -batch fmt` (`docs/agent-runs/phase-05/human-sbt-fmt.txt`), and the scalafmt output is part of this review.

Context documents (all under `docs/agent-runs/phase-05/`):

- `work-order-10-domain-engineer.md` (the required changes)
- `work-order-10-report.md` (the reader inventory)
- `work-order-11-domain-engineer.md`
- `work-order-11-report.md`
- `work-order-05-review-report.md` (the three findings being repaired)
- `rulings-04.md` (item 3)
- `rulings-05.md`
- `rulings-06.md`

## Test evidence (orchestrator-run, pasted per known limitation 9)

```
sbt -batch scalafmtCheckAll core/test:  [info] Passed: Total 391, Failed 0, Errors 0, Passed 391  /  [success]
sbt -batch check (foreground, sole sbt):
[info] Passed: Total 101, Failed 0, Errors 0, Passed 101   (entityResolution)
[info] Passed: Total 391, Failed 0, Errors 0, Passed 391   (core)
[info] Passed: Total 109, Failed 0, Errors 0, Passed 109   (hadoop)
[info] Passed: Total 47, Failed 0, Errors 0, Passed 47     (adversarialTests)
[info] Passed: Total 4, Failed 0, Errors 0, Passed 4       (contractTests)
[info] markTestRun: updated /Users/zaidhaidry/ScholarChain/.claude/.last-test-run
[success] Total time: 125 s (0:02:05.0), completed Nov 16, 2026, 1:53:51 AM
```

- `.claude/.last-test-run` is dated 01:53:51. That is newer than every file in scope; the newest file is `ConfigLoader.scala` at 01:50:58.
- Before this work order, core had 373 tests.

## Review focus

1. **Strictness is complete.** Every integer, long, and integer-map read in `ConfigLoader.scala` now goes through the strict helper.
   - Confirm that no `getInt`, `getLong`, `getNumber`, or `getDouble`-then-truncate path remains for integer keys.
   - Check whether the work order 10 inventory missed any reader.
2. **Range rules unchanged.** Each key keeps its existing range rules: ports, timeouts, limits, window years, reducers, and the random seed (including negative seeds).
   - Check the order of the range check and the format check.
   - Check the overflow messages.
   - Check that quoted integer strings in files are still accepted, consistent with `wholeInt`.
3. **`config-version`.** Values `1.5`, `1.0`, and `1e0` are rejected by all three loaders (`load`, `loadHadoop`, `loadEntityResolution`). Check that the supported-version check still runs on whole values.
4. **Repairs from work order 05.**
   - The dead `unit` helper is gone, and one `unitInterval` remains.
   - The out-of-range message (2a).
   - The `optStr` placeholder behavior (2b): a present blank or `CHANGE_ME` value is always rejected. Assess whether this is reasonable, and whether a blank environment variable is still treated as unset.
   - The model-ID guard parses the configuration with Typesafe Config `entrySet`, has a negative test, and keeps the old text guard.
5. **Compatibility.**
   - Public types are unchanged, so `modules/hadoop` and the other callers stay source-compatible.
   - Note any behavior change for existing callers, for example a config written as `1.0` that loaded before and is now rejected.
6. **Tests.**
   - Each new test fails without the change.
   - There are no Right-only or non-null-only assertions.
   - No existing test was weakened.
   - Test hygiene is respected.
7. **Ownership and invariants.**
   - Only `modules/core/**` was touched.
   - No hardcoded thresholds or model IDs, and no secrets.
   - `config-version` staying at 1 is acceptable.

Return `APPROVE` or `REQUEST_CHANGES` with verified findings. Give each finding a severity, a file:line reference, the triggering input, and the owning agent, in your role's report contract.
