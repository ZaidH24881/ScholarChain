# Phase 5, work order 48: phase-close control-plane batch (orchestrator record)

- **Agent:** `factory-engineer`
- **Status:** `BLOCKED-ON`. The run ended on a guard refusal of the agent's own last command. That command was a search of the validator output whose pattern contained `^`, spaces, and a quoted `;`, which breaks the standing pattern rule. Every edit had already been made.
- **Refusal (verbatim, truncated):** `Blocked: Executing '/users/.../tool-results/bsw5mbz7q.txt' is denied: it is outside the approved script locations.`
  - This is the quoted-`;` false positive (limitation 1).
  - The agent stopped as rule 12 requires.

## What the orchestrator did afterwards

The orchestrator did not retry the refused search. It captured the evidence through its own gates:

- `git diff` of the seven changed control-plane files, saved to `work-order-48-diff.patch` (608 lines, compared with HEAD `59ec7df`).
- A fresh full run of `bash .claude/hooks/validate-agent-files.sh`, saved to `work-order-48-validator.txt`. The run exited 0. Last lines (verbatim):
  ```
  == hooktest summary: 158 passed, 0 failed
  PASS  hook test passed: .claude/hooks/tests/hooktest.sh
  == summary: 345 shell-level passes, 0 shell-level failures (structural results above)
  ```

## Items

### Item 1: one sbt at a time

`verify-tests-ran.sh` now does the following:

- **Lock.** It takes a `mkdir` lock in the temporary directory. A lock whose PID is dead is replaced once.
- **Process-list check.** It runs `ps -A -ww` and looks for:
  - an sbt launcher JVM;
  - `sbt` or `sbtn` as argv[0] or argv[1].
- **Refusal.** It refuses the stop when the lock is held, when sbt is already running, or when `ps` cannot be read.
- **Escape.** The `BLOCKED-ON`/`FAILED` escape is unchanged.
- **New limitation 16:**
  - Detection covers the whole machine, so an IDE's sbt server also blocks the stop.
  - A lock left without a PID has to be removed by hand.

### Item 2: role-file tool lists

The root cause is in the harness, not the repository:

- Claude Code 2.1.326 sets `EMBEDDED_SEARCH_TOOLS`.
- With that flag, an agent that has Bash gets `rg`, `grep`, and `find` as shell functions instead of the Grep and Glob tools.
- `code-reviewer` has no Bash, so it keeps Grep and Glob.

The `tools:` lines are unchanged, and the behaviour is documented as new limitation 15.

### Item 3: `sbt check` description

- `CLAUDE.md`, "Definition of done", now lists every alias step, including `verifyJdkGuard`, and the one-sbt standing practice. The practice is labelled as a practice, not as hook enforcement.
- `docs/agents.md` control rule 6 has a matching summary.

### Item 4: the `(` false positive

This is fixed narrowly through a fast path, `plain_search_parens`. It applies only when all of these hold:

- the command is printable ASCII and at most 4096 bytes;
- it starts with the literal word `rg` or `grep`;
- unquoted text is limited to a restricted character set;
- quoted text contains none of `` ` ``, `$`, `\`, or `!`;
- every quote is closed.

Any other command shape uses the old splitting. Every other check still runs on the full normalized command.

## Changes beyond the brief (open for human decision)

These are stricter controls that close defects in the ratified guard:

1. **Fail-open crash.**
   - Before: an argument-less segment such as `sed ; bash x.sh` crashed the guard under `set -u` on bash 3.2. The crash exited 1, which the harness treats as allow.
   - Now: both PreToolUse guards have an EXIT trap that turns any exit other than 0 or 2 into a deny.
2. **Newline as a command separator.**
   - Before: a newline was not treated as a separator, so `true⏎rm -rf /` was allowed.
   - Now: each line is also checked as its own segment.
   - Cost: here-document bodies now give more false positives.
3. **Non-literal system-binary paths** (`/bin/ba[s]h`, `/usr/bin/e?v`): now denied.
4. **`rg` options that run programs:** `rg --pre` and `rg --hostname-bin` are now denied, and `RIPGREP_CONFIG_PATH` is added to the code-loading variables.

**Relaxation by side effect.** `rg "terraform apply(" path` used to be refused, but only by accident, through the path that follows the `(`. It now passes. Commands that would actually run Terraform are still refused. This is documented under limitation 1.

## Agent's open decisions for the human

- Ratify items 1 and 4.
- Accept or reject the extra strengthenings above.
- Item 2: keep the `tools:` lines as they are, or strip Grep and Glob from roles that have Bash.
- Role files still tell agents to "run `sbt check`", which conflicts with the standing practice. Changing that needs a ruling.
- The agent's `rg` pattern deviations, listed below.

## Agent deviations

The agent used several `rg` patterns outside the allowed character set:

- `^tools:`
- `[A-Z_]{0,30}`
- two patterns containing spaces
- the final refused search

Only the final search was refused.

## Validation run by the agent

The agent ran the hook tests directly once: 158 passed, 0 failed. After each later edit, the PostToolUse validator ran in hook mode and exited 0.
