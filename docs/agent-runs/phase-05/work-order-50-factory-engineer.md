# Phase 5, work order 50: deny-only guard follow-up and text fixes

- **Owner:** `factory-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-24, items 1 and 2
- **Territory:** `.claude/hooks/*`, `.claude/agents/*`, `CLAUDE.md`, and `docs/agents.md`
- **Ratification:** this is a constitutional change. Prepare it, validate it, and stop. The human ratifies work orders 45 to 50 together.

**Warning (limitation 8):** hook edits are live in this session. Every intermediate state must stay correct.

**HARD RULE: deny-only.** No rule, probe, test, or code path may become more permissive. Every existing block probe and block test must keep its rc=2 expectation unchanged. Add lines; do not remove or relax lines.

## Read first

- `docs/agent-runs/phase-05/rulings-24.md`
- `docs/agent-runs/phase-05/work-order-49-report.md` (findings 1, 2, 5, and 6, and items H6 and H7)
- `docs/agent-runs/phase-05/work-order-48-report.md`
- `docs/agent-runs/phase-05/work-order-48-diff.patch`
- Current state: `.claude/hooks/guard-dangerous.sh`, `.claude/hooks/validate-agent-files.sh`, `.claude/hooks/tests/hooktest.sh`
- `docs/agents.md`: control rule 6 and limitation 10

## Item A: guard denials (`guard-dangerous.sh`)

Refuse each of the following. Each refusal must apply in every segment, including segments from `-c` strings and newline segments, and to the word after a wrapper (`env`, `command`, `exec`, `nice`, `time`, and the others the guard already handles).

1. **Command words beginning with `=`** (zsh EQUALS expansion). Examples:
   - `=git push --force`
   - `=bash docs/agent-runs/x.sh`
   - `=rm -rf modules/core`
   - `=aws s3 rm s3://b --recursive`
   - `=sudo x`
   - `=rg --pre=./x x .`
   - `=ls`
2. **zsh glob qualifiers in unquoted words**: an unquoted `(` that directly follows word or glob text in the raw command. Examples:
   - `ls *(e:'bash x.sh':)`
   - `ls *(e{...})`
   - `ls *(+fn)`
   - `ls foo(.)`
   - `print -l **/*(.)`

   Do this before `split_segs` destroys the information.
   - Ordinary subshells must keep working as they do now: `( cmd )` at the start of a word, and after `;`, `&`, `|`, `(`, or whitespace.
   - Quoted parentheses inside the existing `plain_search_parens` fast path keep working as they do now.
   - Function definitions such as `f() {` are allowed today. If the rule would affect them, refuse them. Deny-only is acceptable, but document the change.
3. **Glob or wildcard characters in command words.** `*`, `?`, `[`, `]`, `{`, `}`, and `~` in non-leading positions, or whatever set you can justify, in any command word, including words after wrappers. Examples:
   - `ba?h x.sh`
   - `/bin/ba[s]h` (already refused for system paths; extend the refusal to every command word)
   - `b*sh x`
4. **Search-tool options that run programs.**
   - Keep `rg --pre` and `--hostname-bin` refused.
   - Add the option forms not yet covered, such as `--pre=x` and attached forms.
   - In the agent shell, `grep` is ugrep (limitation 15). Refuse its program-running and config-loading options: `--filter`, `--pager`, `--view`, `--config`/`---` config files, and any other you find in ugrep's option list.
   - Refuse them in every form: separate argument, `=value`, and attached.
   - Apply this to `grep`, `ugrep`, `ug`, `egrep`, and `fgrep`.
   - If you cannot confirm ugrep's full option set from read-only evidence, refuse conservatively, and document exactly what is covered.

## Item B: probes and tests

In `validate-agent-files.sh` and `hooktest.sh`:

- Add **block probes** for every example above, including each `=cmd`, each qualifier form, wildcard command words, `rg --pre=x`, and `grep --filter=…`, `--pager`, and `--view`.
- Add **allow probes** showing that these ordinary commands are unaffected:
  - `ls -la modules`
  - `rg -F -n "X(" modules`
  - `grep -n foo file`
  - `sbt -batch check`
  - `git status`
  - `git diff -- file`
  - `find modules -name x`
  - `bash .claude/hooks/validate-agent-files.sh`
  - `echo a=b`
  - `ls *.scala` (glob in an argument, not in the command word)
  - `( ls )`
  - `cmd1 ; ( cmd2 )`

## Item C: text fixes (rulings-24 item 2)

1. **Role files** (`.claude/agents/*.md`, all roster agents that run sbt): every instruction to "run `sbt check`" becomes "run narrow sbt tasks (for example one module's tests and `scalafmtCheckAll`); the orchestrator runs the full `sbt check`, one sbt at a time".
   - Keep the report contract consistent with this: an agent that changed source reports `BLOCKED-ON` with owner orchestrator, for the full check, instead of `COMPLETE`.
   - Do **not** change any tool list or fence.
   - Make sure the validator's report-contract checks still pass. Adjust the validator only if a check enforced the old wording, and do so without weakening the check.
2. **Control rule 6** in `docs/agents.md`, and any similar sentence in `CLAUDE.md`: state that `sbt markTestRun` on its own also writes the marker after all aggregated tests pass, without the format, ledger, and JDK-guard steps.
3. **Limitation 10**, the ugrep claim about `--filter`, `--pager`, and `--view`: correct it to match the new denials and the evidence, or remove it.
4. **Documentation:**
   - Document the new denials in the guard-dangerous row of the hooks table and in limitation 1 or 10, as appropriate.
   - Record the carry-overs from rulings-24 item 4 as open limitations or notes:
     - the lock race;
     - crash-vs-deny distinguishability;
     - the missing crash trap in the Stop hook.

## Validation

- Run `bash .claude/hooks/validate-agent-files.sh` once, after the final edit. It must report 0 failures.
- Report the summary lines verbatim. To see them, read the output with the Read tool if it is saved to a file. **Do not** search it with `rg`/`grep` patterns.
- Do not run sbt.

## Standing instructions

- **Reading and searching:** Read, plain `find`/`ls`, and `rg -F -n` with patterns made only of letters, digits, and `: / - _ .`. No `^`, spaces, `;`, parentheses, quotes, or `=` in patterns. Use Read to inspect output.
- **No pipes or redirects.**
- **Refusals:** on any refusal, stop and report `BLOCKED-ON` with the verbatim message. Do not retry (rule 12).
- **No commit.** Do not self-ratify.

## Report

Include:

- the list of hunks per file, or the full diff if you can produce it with `git diff -- <files>` (no redirect);
- the deny-only argument for each change;
- the new probe counts (block and allow);
- the verbatim validator summary;
- `COMMANDS RUN`;
- `STATUS: BLOCKED-ON`, with owner: human (ratification).
