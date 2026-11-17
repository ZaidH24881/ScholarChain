# Phase 5, work order 52: text-only corrections (final Phase 5 change)

- **Owner:** `factory-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-25
- **Territory:** `docs/agents.md`, `.claude/agents/dependency-updater.md`. Change `CLAUDE.md` only if it repeats one of the claims below.
- **Constitutional change:** yes. The human ratifies work orders 45 to 52 together.

**HARD RULE: TEXT ONLY.** Do not edit any file under `.claude/hooks/`, `.claude/settings.json`, or any other code. Do not change the ownership map, roster, or script-authority blocks.

## Read first

- `docs/agent-runs/phase-05/rulings-25.md`
- `docs/agent-runs/phase-05/work-order-51-report.md`

## Changes

1. **The "in every spelling" claim.** In `docs/agents.md`, the guard-dangerous row of the hooks table (around line 257) and limitation 10 (around line 285) say that the rg and grep program-running options are refused "in every spelling". Correct this to say they are refused **only when the guard resolves the command word to rg or grep**.
   - **Wrapper gaps.** State that these wrappers can hide the command word from both the search-option checks and the executable-location checks: `nice -n N`, `timeout -s SIG N`, `stdbuf`, `noglob`, `nocorrect`, `-`, `coproc`, `exec -a`, `command -p`, `time -p`, and `find -exec`.
   - **zsh gaps that remain open.** State these:
     - a glob qualifier inside a here-string read by a shell (the scan does not read here-string words as shell input);
     - wildcard command words inside anonymous functions `() { … }`;
     - wildcard command words inside `function name { … }` bodies;
     - wildcard command words after `repeat N`.
   - **Also correct** the limitation 10 sentence that says shell input following a shell is scanned. Say that here-strings are the exception.
2. **The `time -p` example.** Limitation 1 lists `time -p ls *.scala` as a false positive, but the guard allows that command. Remove it, or replace it with an example you can trace in the code. Do not run the guard to check: hook-test commands are allowed, but ad hoc probes of the guard are not needed.
3. **Limitation 10's uncited claims.**
   - The uncited claims are:
     - "Claude Code 2.1.325";
     - `whence -f grep` output and the list of routed options;
     - the ugrep 7.8.4 `--help` topics.
   - None of these is in `docs/agent-runs/`. Remove them, or restate them with no version or output details, for example: "the agent shell's `grep` is a function that runs a bundled ugrep; the option list was taken from its help text and was not archived".
   - Make the limitation 15 and limitation 10 version references consistent, or drop the version from both.
   - Do not run commands to gather new evidence.
4. **`dependency-updater.md` line 3.** The routing description says "followed by sbt check". Change it to match lines 22 and 30: narrow sbt tasks, with the orchestrator running the full `sbt check`.
   - Keep the description's other wording.
   - Make sure the validator's frontmatter and description checks still pass.
5. **Carry-overs into limitation 17** (or limitation 10, where that fits better). Record each of these as a known gap of the heuristic shell guard, and state that the file-tool fence is the primary control:
   - H3: the wrapper gaps above.
   - H4: unconfirmed ugrep option abbreviation, and the unknown effect of `--format-open`.
   - H5: the awk scan's cost grows roughly with the square of the input length, while the hook timeout is 20 s. Whether a timeout fails open is not measured.
   - The script-location rules are hidden by the same wrapper forms.
   - zsh expands aliases even in non-interactive shells, so a multi-line command that defines an `alias` and then uses it is not checked.
   - `git grep -O<pager>` is not checked.
   - The `markTestRun` marker text says "sbt check" even when `markTestRun` runs alone. Owner: `build-engineer`.

## Validation

- Run `bash .claude/hooks/validate-agent-files.sh` once, after the final edit. It must report 0 failures.
- Read its output with the Read tool. Do not search it with `rg` or `grep`.
- Do not run sbt.

## Standing instructions

- **Reading and searching.** Use Read, plain `find`/`ls`, and `rg -F -n`. Patterns may contain only letters, digits, and `: / - _ .`. No `^`, spaces, `;`, parentheses, quotes, or `=`.
- **No pipes or redirects.**
- **On any refusal,** stop and report `BLOCKED-ON` with the verbatim message.
- **Do not commit.**

## Report

- Every edit, quoted before and after.
- The verbatim validator summary.
- `COMMANDS RUN`.
- `STATUS: BLOCKED-ON`, with owner `human` (ratification).
