# Phase 5, work order 48: phase-close control-plane batch

- **Owner:** `factory-engineer`
- **Issued by:** orchestrator, 2026-11-17
- **Authority:**
  - rulings-04 item 4 (batch defined and approved)
  - rulings-11 item 2 (the `(` false positive belongs in the batch)
  - rulings-16 item 6 (batch approved as listed)
  - rulings-19 item 3 and rulings-22 item 3 (start after er-v3 passes the full check)
- **Territory:** the control plane: `CLAUDE.md`, `docs/agents.md`, `.claude/agents/*`, `.claude/hooks/*`, `.claude/settings.json`.
- **Status of this change:** this is a **constitutional change**. Prepare the diffs and run the validator. Then stop for human ratification. The change takes effect only after ratification and a fresh session.

**Warning (known limitation 8):** hook and settings changes take effect live in the running session as soon as they are written. Keep every edit correct at each step, and do not leave the guard in a broken intermediate state.

## Background: read these first

- `CLAUDE.md` and `docs/agents.md` (known limitations 1, 3, 8, 10, 13, 14)
- `docs/agent-runs/phase-04/human-gate.md`, `docs/agent-runs/phase-04/rulings-03.md`, `docs/agent-runs/phase-04/review-01-report.md`. Read these to see why the Phase 4 guard-loosening attempt was reverted: it produced two critical bypasses. Avoid the same failure modes.
- `docs/agent-runs/phase-05/rulings-04.md`, `rulings-13.md`, and `sbt-concurrency-incident-2026-11-17.md`
- The incident records for the `(` false positive:
  - `docs/agent-runs/phase-05/work-order-10-report.md`
  - `docs/agent-runs/phase-05/work-order-15-report.md`
  - `docs/agent-runs/phase-05/work-order-17-report.md`
  - `docs/agent-runs/phase-05/work-order-27-report.md`
  - `docs/agent-runs/phase-05/work-order-37-report.md`
  - `docs/agent-runs/phase-05/work-order-38-report.md`
- The work order 06 report (`docs/agent-runs/phase-05/work-order-06-report.md`), on the stop hook starting a second sbt.

## Items, all four approved

### 1. SubagentStop and Stop concurrency fix (`verify-tests-ran.sh`)

**Problem.** When an agent ends a turn while its source edits are stale, the hook starts `sbt check` even if another sbt process is already running. This happened in work order 06 and again on 2026-11-17, leaving two concurrent sbt processes.

**Required.** The hook must never start sbt while another sbt process is already running.

- If one is running, the hook refuses the stop with a clear message. The message says that an sbt run is in progress, and that the agent must wait for it or report `BLOCKED-ON`/`FAILED`.
- The `BLOCKED-ON`/`FAILED` escape stays as it is.
- Detect a running sbt in a bounded, portable way that works on macOS (bash 3.2). Document the method and its limits, for example a process-list check or the sbt server lock.

**Tests.** Add hook tests in `.claude/hooks/tests/` for:

- sbt already running, so the stop is refused and no sbt is started;
- no sbt running, so behaviour is unchanged;
- the escape still works.

### 2. Role-file tool lists match the tools agents actually have

**Observation.** In this phase, Grep and Glob were not available to the orchestrator or to several agents (`entity-resolution-engineer`, `domain-engineer`), although their role files list them. `code-reviewer` did have Grep and Glob.

**Required.**

- Investigate the cause with read-only checks. Examples: how `tools:` in `.claude/agents/*.md` maps to available tools, and whether settings or permissions remove them.
- Then do either of the following:
  - make the role-file tool lists accurate; or
  - restore the tools if a configuration error removed them.
- Do not add new tools to any role. Update `validate-agent-files.sh` checks if needed.

**Report.** State the root cause and evidence. If the cause is outside the repository (the harness), say so, and document the actual availability as a known limitation.

### 3. Describe `sbt check` accurately in `CLAUDE.md` and `docs/agents.md`

This was accepted in rulings-04 item 2.

The `check` alias is now:

```
;scalafmtCheckAll ;scalafmtSbtCheck ;verifyLedger ;verifyJdkGuard ;Test/compile ;markTestRun
```

Read the alias in `build.sbt` and describe what it runs, including `verifyJdkGuard` (JDK 17 only).

Also record the Phase 5 standing practice:

- agents run narrow sbt tasks only;
- the orchestrator runs the full check alone;
- one sbt process runs at a time.

Record this as a description of practice, not as new hook enforcement.

### 4. The guard's `(` false positive (`guard-dangerous.sh`)

**Problem.** A read-only search such as `rg -F -n "LabeledPair(" <path>` is refused. The guard reads the `(` inside the quoted pattern as a subshell or command boundary and treats the following path as an executable, giving "Executing '<path>' is denied: it is not an approved script location". This false positive ended agent runs in work orders 10, 15, 17, 27, 37, and 38.

**Required.** A narrow fix: a `(` that is **inside a quoted argument** of a read-only search command (`rg`, `grep`) must not start a new command word.

**Security constraints. This is the most important part, given the Phase 4 revert.**

- Do **not** weaken any other check.
- Real subshells and command substitutions must still be caught, and so must every bypass found in `review-01-report.md` (Phase 4):
  - `$( … )`
  - backticks
  - `( … )` outside quotes
  - here-strings
  - process substitution
  - nested quotes
- Quote handling must cover single quotes, double quotes, escaped quotes, and the Unicode quote-like characters already normalised.
- If the parser cannot be made safe with confidence, **do not change the guard**. Instead, document the false positive more precisely as a known limitation (limitation 1), and report why you did not change it.

**Tests (adversarial).** Add hook tests for:

- the false-positive cases that must now pass: `rg -F -n "X(" path` and `rg -F -n 'X(' path`;
- the bypasses that must still be refused:
  - `rg x "$(./script)"`
  - `rg x "a" ; (./script)`
  - `rg "x(" path && ./script`
  - `bash -c "rg 'x(' p; ./s"`
  - the Phase 4 bypass shapes
  - any other bypass you can construct

Run every existing probe.

## Validation

- Run `bash .claude/hooks/validate-agent-files.sh` after the final edit. It must report 0 failures, with all hook tests passing. Report the counts.
- Do not run sbt. No sbt is needed for this work order, and the one-sbt rule applies.

## Standing instructions

- **Reading and searching.** Use Read, plus plain `find`/`ls` and `rg -F -n`. A `rg` pattern may contain only letters, digits, and `: / - _ .`. Never put parentheses or spaces in a pattern; the current guard still has the false positive.
- **Commands.** Use only the designated tools and the validator or hook-test commands. No pipes or redirects in your own commands.
- **Refusals.** On any refusal, stop and report `BLOCKED-ON` with the verbatim refusal. Do not retry (control rule 12).
- **No commits.** Do not ratify your own work.

## Report

Include:

- the complete diff for each file;
- for item 2, the root cause;
- for item 4, the decision (fix or document) and its security reasoning;
- validator output: pass and fail counts, and hook-test counts;
- `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: human (constitutional ratification; fresh session)`, after the orchestrator's code-reviewer pass;
- `COMMANDS RUN`, listing every tool call.
