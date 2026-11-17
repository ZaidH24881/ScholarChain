# Phase 5, work order 07: P1b, Hadoop client completion poll interval in adversarial test configuration

Owner: `test-engineer`
Issued by: orchestrator, 2026-11-16
Territory: `tests/**` only. This work order touches `tests/adversarial`.

## Standing instructions (rulings-01 item 4, rulings-02 item 1)

- **Reading and searching:** use the Read tool, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple patterns). No pipes and no redirects. Do not search for patterns that contain `>` or `==>`.
- **sbt:** narrow tasks only, run bare in the foreground with timeout 600000.
  - Never use pipes or redirects, and never run sbt in the background.
  - Allowed examples: `sbt -batch adversarialTests/test`, `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.DblpXmlAdversarialSuite"`, `sbt -batch fmt`, `sbt -batch scalafmtCheckAll`.
  - **Do not run the full `sbt check`.**
- **Refusals:** on any refusal, stop and report `STATUS: BLOCKED-ON` with the verbatim refusal. Do not retry.
- Do not commit. Do not read credentials.

## Background

This is proposal P1b in `docs/agent-runs/phase-05/work-order-04-report.md`, approved in rulings-03 item 2.

The adversarial suites spend most of their time waiting in `Job.waitForCompletion(false)`, which sleeps for `mapreduce.client.completion.pollinterval` between checks (default 5000 ms). In `tests/adversarial/src/test/scala/scholarchain/tests/adversarial/AdversarialSupport.scala`, `Adv.localConf` does not set it.

Measured: the adversarial suites take 405.7 s in total, over 75 jobs spaced about 5.2 s apart. `CommonNameBlockingAdversarialSuite` submits its own job (line 123).

## Required change

1. In `Adv.localConf`, set `mapreduce.client.completion.pollinterval` to a small positive value, 50 to 100 ms. Hadoop ignores values below 1. Use a named constant with a comment explaining why.
2. Confirm that every adversarial job's configuration, including `CommonNameBlockingAdversarialSuite`, gets the setting from `Adv.localConf`. If a suite builds its own `Configuration`, route it through `Adv.localConf`.
3. **Do not change** any assertion, fixture, or production code. Remove, skip, or weaken nothing.
4. Add a small test that `Adv.localConf` sets the poll interval to the constant. Its assertion must be a real value check.

## Orchestrator addendum (after work order 06)

- **Do not run a "before" baseline.** The recorded baseline is 405.7 s, from `human-sbt-check-wo02-jdk17.txt` and work order 04.
- Run `adversarialTests/test` only after your change. If you edit first and leave a long sbt run in the background, you can end your turn while it is still running. The SubagentStop hook then starts a second sbt (see `docs/agent-runs/phase-05/work-order-06-report.md`, process incidents).
- If the harness moves any sbt run to the background, do not poll its output and do not end your turn. Report `STATUS: BLOCKED-ON` with the background task ID, and the orchestrator will collect the result.

## Done criteria

- `sbt -batch adversarialTests/test` passes after your last source change. Report its wall time (the sbt `Total time` line) against the 405.7 s baseline.
- Formatting passes.
- Report exact pass and fail counts with `STATUS: BLOCKED-ON`, `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`, not `COMPLETE`.
- `COMMANDS RUN` lists every tool call.
