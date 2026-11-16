# Phase 4 work order 13: test-engineer (repair: formatting and split-boundary fixture)

Owner: test-engineer. Territory: `tests/**` only.

## Context
- Your previous work order: `work-order-10-test-engineer.md`. Results recorded by the orchestrator: `work-order-10-report.md`. Rulings: `rulings-07.md`.
- `sbt check` fails at `adversarialTests / Test / scalafmtCheck`: all 8 files under `tests/adversarial/src/test/scala/scholarchain/tests/adversarial/` must be formatted.
- `DblpXmlAdversarialSuite` "records straddling split boundaries are read exactly once and never cut, under many small split sizes" fails at its own precondition (line 278): "fixture too small for the anchors". The boundary behavior was never exercised.

## Tasks
1. Format your files with sbt (for example `sbt adversarialTests/Test/scalafmt`). Do not change any assertion while formatting.
2. Fix the split-boundary fixture so the precondition holds and the real exactly-once, never-cut assertions run under every split size the test lists. Do not weaken the assertions or remove split sizes.
3. Do not touch the other four failing tests (phantom comment work, comment across a split, Crossref {A, B, B} outcome count, zero-width characters). They are being repaired by their owners and must stay failing until then.
4. Run `sbt adversarialTests/test` and report exact counts per suite. The expected state: the split-boundary test either passes or fails on a real boundary assertion (report which, with observed and expected), and the four tests above still fail.

## Rules
- Edit files only with Write and Edit. Run checks only through `sbt`. Read sbt's console output directly; do not parse JUnit XML reports through the shell.
- On any refusal by a hook, permission rule, or classifier: stop immediately and report `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner. Do not retry in any form.
- Do not run commands in the background. Do not commit.
- `sbt check` is expected to fail on the four owner-routed tests; report its result as seen, with `STATUS: FAILED` if that is the only reason, and say so.

## Report
Your report contract, with exact counts per suite.
