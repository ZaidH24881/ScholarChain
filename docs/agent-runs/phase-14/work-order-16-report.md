# Work order 16 report (infra-engineer): summary recorded by the orchestrator

STATUS: COMPLETE. The full report was delivered to the orchestrator session; this file records its substance.

- **Root cause:** confirmed by reproduction. `_sc_record_value` declared its own `local ... n v`, and every caller passes the out-parameter name `v`. Bash uses dynamic scoping, so `printf -v v` assigned the callee's own `v`, and the caller's `v` was never set.
  - In package.sh a global `v` exists (lines 188 and 369-383). Under bash 3.2, the caller's `local v` with no value is then unset, and `set -u` stops the script at common.sh:1025. That is the Stage B failure.
  - With no outer `v`, the caller gets an empty value instead, which produces a false mismatch refusal.
- **Affected callers** (all fixed by the one callee change):
  - `sc_verify_release_tree` (crashed at line 935);
  - `sc_record_source_sha` (returned an empty SHA);
  - `sc_check_load_approval`;
  - `check_pipeline_approval` (run-bounded-pipeline.sh);
  - `sc_validate_experiment_manifest` in full mode.
- **Fix:** the locals of `_sc_record_value` were renamed with the prefix `__sc_rv_`. The parsing semantics are unchanged.
- **Test:**
  - New sourced library `scripts/lib/test-records.sh`, run by `scripts/check.sh --records-selftest`, and a new check.sh gate 7b, `record-parsing`, run under `/bin/bash`.
  - Cases: 11, built on a throwaway git fixture. The load record is byte-identical to the committed one (sha256 a9deac99...c2ee).
  - Before the fix: passed=3 failed=8, with the exact Stage B error.
  - After the fix: passed=11 failed=0 on bash 3.2.57(1)-release.
- **Checks:**
  - `bash -n` exit 0 on all three files.
  - `shellcheck -x` exit 0 (ShellCheck 0.11.0).
  - `/bin/bash scripts/check.sh --skip-sbt` exit 0. All gates passed except sbt-check and test-report, which that flag skips. Hook tests 334/0.
- **Limits:**
  - The pipeline case calls `_sc_record_value` from a caller shaped like `check_pipeline_approval`. It does not call that function itself, because run-bounded-pipeline.sh is human-only and cannot be sourced.
  - The other `printf -v` out-parameter functions in common.sh were not audited for the same collision (refusal 21).
- **Refusals:** rows 20-25 in refusals.md; none retried.
- **Diff:** work-order-16-diff.txt (common.sh, check.sh), plus the new untracked scripts/lib/test-records.sh.
