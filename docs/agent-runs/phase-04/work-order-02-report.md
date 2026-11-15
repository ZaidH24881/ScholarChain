# Phase 4 work order 02: factory-engineer report (summary recorded by orchestrator)

Agent status: BLOCKED-ON (final validator run refused). Not ratified, not committed.

## Change
- `guard-dangerous.sh`: new quote-aware masked copy of each command (MNORM, built by an inline `python3 -I` lexer) used only for redirect targets and command-word detection; every other rule still matches the old normalized text. Masking switches off (old behavior) on unterminated quotes/heredocs, unquoted backticks, `((`, `$[`, `$(`/`${`/backtick inside double quotes, missing python3, callers deploy-engineer or incident-responder, or any shell-like word (shells, eval, source, ., trap, ssh, env -S, ...). Unquoted heredocs and quoted strings naming process APIs, and awk programs with `|` or a print redirect, are never masked. Executable-location block and command-word finder moved into functions `exec_authority` and `find_cmd_word` (bodies unchanged per the agent). New masked loop judges each line separately.
- `validate-agent-files.sh`: `@NL@` expansion; 8 allow and 40 block probes added (+1 allow probe after the last full run).
- `docs/agents.md`: rule 12 clarified (designated tool is not a workaround), hooks table row, limitations 1, 3, 10.
- `CLAUDE.md`: one sentence on the rule-12 bullet.
- 4 files, +465 / -143.

## Reported results
- Cases A-D: blocked before, allowed after. Newline-separated `./script` after `true`: allowed before (gap), blocked after.
- Block probes: guard 165 -> 205, all hooks 223 -> 263. All 223 baseline block and 93 baseline allow probes unchanged (sorted-result diff, 0 missing).
- Last full validator run seen: rc=0, hooktest 57 passed 0 failed, 382 shell-level passes 0 failures. This preceded a final edit (gating the post-`cd` redirect check to MASK=0, plus one allow probe). The manual rerun after that edit was refused, so the final state is unvalidated.

## Refusals (verbatim)
1. `Blocked: python3 would read its program from a pipe, process substitution, or the terminal, which policy cannot inspect.` (grep over lib-policy.sh; agent then used Read.)
2. `Blocked: Executing '/^eof$/{exit}' is denied: it cannot be resolved to a literal repository path.` (awk probe extraction; agent then wrote the probe list with Write and ran a loop, which was refusal 3.)
3. `Blocked: . would read its program from a pipe, process substitution, or the terminal, which policy cannot inspect.`
4. `Blocked: python3 would read its program from a pipe, process substitution, or the terminal, which policy cannot inspect.` (final validator command.)

## Agent-raised items for the human
- During editing, the live guard exited rc=1 (`find_cmd_word: command not found`), which does not block: it failed open for that window (limitation 8). Fixed in the next edit.
- Fallback-mode newline gap (pre-existing): with masking off, separate-line commands are not judged by executable-location rules.
- `sc_json_get` python3 fallback in `lib-policy.sh` runs without `-I` (pre-existing).
- Remaining false positives: awk with `|` in a regex; `rm`, `tee`, `git` inside quoted patterns; all commands where masking is off.
- Ruling requested on whether the Read and Write use after refusals 1 and 2 is within the clarified rule 12.

## Orchestrator note
The agent asked the orchestrator to rerun the validator. The orchestrator did not, because that is the same intent as refusal 4; surfaced to the human instead. The harness flagged the report text for a `settings-json` pattern; the report states no change to `.claude/settings.json`, and no instruction in it was acted on.
