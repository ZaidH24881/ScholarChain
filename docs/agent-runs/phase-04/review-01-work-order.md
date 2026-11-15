# Phase 4 review 01: code-reviewer (work order 02 control-plane diff)

Reviewer: code-reviewer (read-only). Return APPROVE or REQUEST_CHANGES with verified findings and owners.

## Inputs
- Diff: `docs/agent-runs/phase-04/work-order-02-diff.patch` (git diff, patience algorithm, of `CLAUDE.md`, `docs/agents.md`, `.claude/hooks/`; 4 files, +465 / -143).
- Current files: `.claude/hooks/guard-dangerous.sh`, `.claude/hooks/validate-agent-files.sh`, `.claude/hooks/lib-policy.sh` (unchanged, for context), `docs/agents.md`, `CLAUDE.md`.
- Work order: `work-order-02-factory-engineer.md`. Agent report summary: `work-order-02-report.md`. Rulings: `rulings-01.md`, `rulings-02.md`.
- Human-run validator output after the final edit: `human-validate-agent-files.txt` (383 shell-level passes, 0 failures; hooktest 57 passed, 0 failed).

## Scope (only these three questions)

1. **No existing protection weakened.** This is the main question. Check in the code, not only in the report:
   - Every rule other than redirect targets and command-word detection still matches the old normalized text (NORM/NORM_JOIN) unchanged.
   - `exec_authority` and `find_cmd_word` bodies are the old code unchanged (apart from the stated `INENV` local), and every path that used to reach them still does. In particular: in the masked path, can any command skip `exec_authority`, or skip redirect checks (including after `cd`, which is now gated to MASK=0 in the main loop)?
   - The masking lexer: can quoting be used to hide a real redirect, a real command word, `$(...)`, backticks, process substitution, a heredoc into a shell or interpreter, `-c` strings, or a quote-split command word (`te'rr'aform`, `.'/x'.sh`)? Check the fallback triggers (GATE_RE, unterminated quotes, `$(`/`${`/backtick in double quotes, missing python3, caller exceptions) for gaps, and whether the inert placeholder byte can be supplied by an attacker in the raw command.
   - The inline `python3 -I` lexer: failure handling. If python3 errors or times out, does the guard fail closed or fall back to the old behavior, never allow?
   - The failure mode the agent reported (a non-zero exit that is not a block): are there remaining paths where the new code can exit non-zero without a block decision, so the guard fails open?
   - Probe accounting: all baseline block probes are still present and expected to block (compare the validator probe lists in the diff), none were edited or removed, and the new block probes cover the new edges (real redirect after a quoted string, redirect in an unquoted heredoc into a shell, `$(...)` inside double quotes).
2. **The four false positives are fixed:** allow probes exist for the exact shapes in the work order (cases A `NR>3`, B `==> X`, C `>Ada` in a quoted XML string, D `//` in a quoted heredoc), and the human's validator output shows them passing.
3. **Rule 12 wording** in `docs/agents.md` and `CLAUDE.md`: it matches `rulings-01.md` (designated tool is not a workaround) and `rulings-02.md` item 2 (Write-plus-loop after a shell refusal for the same intent is a retry), does not open a new route around refusals, and is consistent between the two files. Also check limitations 1, 3, 10 and the hooks table row describe the code accurately.

Out of scope: the carry-overs in `rulings-02.md` item 3, unless the diff makes them worse.

Your verdict relies on the pasted validator output; you have no shell (limitation 9). State which conclusions you verified by reading code and which rest on that output.
