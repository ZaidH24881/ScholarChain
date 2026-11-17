# Phase 5, work order 14: review report record (orchestrator)

- **Agent:** `code-reviewer`
- **Status:** `COMPLETE`
- **Verdict:** **APPROVE** for work order 11. No critical or major findings.

## Minor finding (owner: domain-engineer; not routed, awaiting human)

- **Location:** `ConfigLoader.scala:330-339`, the `fitting` message at line 333.
- **Problem:** when a value overflows its type, the out-of-range message states the type's bounds, not the key's own rule. For example, `SCHOLARCHAIN_NEPTUNE_PORT=99999999999` gives "must be in [-2147483648, 2147483647]", but the port rule is [1, 65535].
- **Impact:** the value is still rejected. Only the wording is misleading.
- **Fixing it:** the new tests at `EntityResolutionConfigSuite.scala:230` and `StrictIntegerConfigSuite.scala:209` assert this exact text, so they would need updating.

## Verified by the reviewer

- **Strict integer reads.** Every integer key now goes through `wholeInt` or `wholeLong`. `Reader.int` and `Reader.long` are gone. A grep of `modules/**/src/main` found no truncating integer read. The only `getDouble` left is for the four real-valued thresholds. The inventory missed nothing.
- **Check order and ranges.**
  - Checks run in this order: format, then type range, then the key's own range.
  - Key range rules are unchanged.
  - Negative seeds load. Long overflow is reported as a range error.
  - Quoted integer strings are still accepted.
- **`config-version`.** The values `1.5`, `1.0` and `1e0` are rejected by all three loaders, and the supported-version check is still applied.
- **Earlier minor findings, repaired.**
  - A single `unitInterval` remains.
  - The `optStr` message no longer says "Missing required". A blank environment variable is still treated as unset. The behavior is documented.
  - The model-ID guard now walks the config's `entrySet`. A negative test shows it finds 4 of 4 keys, where the old check found 1. The old text guard is kept.
- **Compatibility and tests.**
  - No public signature changed. Callers outside core are unaffected.
  - The new tests would fail without the change.
  - The assertions are specific, and no existing test was weakened.
- **Ownership.** Only `modules/core/**` was changed. Nothing is hardcoded and no secrets are present.

## Reviewer risks

- **Stricter parsing for callers.** A config value written as `1.0`, `1e3` or `"1.5"` now fails to load instead of being truncated. Nothing has been deployed.
- **Library detail.** `wholeNumber` depends on how Typesafe Config keeps the literal text of a number. Re-check this on any upgrade of that library.
- **Cosmetic.** For a reducer job name that contains a dot, the error path is ambiguous.
- **Report count.** The report says ConfigLoaderSuite has 32 tests, but the file shows 30 `test(` blocks. This does not affect the totals, which come from the orchestrator's run.
