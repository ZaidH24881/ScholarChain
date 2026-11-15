# Phase 4 review 01: code-reviewer report (summary recorded by orchestrator)

VERDICT: REQUEST_CHANGES. Scope question 1 (no existing protection weakened) fails. All findings are owned by factory-engineer. None was confirmed by execution: they come from hand-tracing the code (the reviewer has no shell, limitation 9), and none is covered by an existing probe.

## Findings
1. **Critical: the here-string is misread as a heredoc** (`guard-dangerous.sh:238`, `264-265`). With `cat <<<'EOF'`, a newline, a command line, a newline, then `EOF`, the lexer skips only the first `<` and treats `<<'EOF'` as a quoted heredoc. It drops the following line as heredoc body. Masking stays on, so neither the redirect check nor `exec_authority` sees that line, which bash runs as a real command. The result is an arbitrary write (for example to CLAUDE.md) or an arbitrary execution, for any writer. The old guard blocked this.
2. **Critical: a non-literal shell name evades the gate** (`guard-dangerous.sh:291-292`, GATE_RE). A command word such as `/bin/z?h -c '...'`, `/bin/ba[s]h`, or `/bin/${SHELL##*/}` has no literal shell name, so masking stays on and the redirect inside the `-c` string is masked away. The word also passes the `/bin/*` allowlist. Any command word that is not literal must force MASK=0. The old guard blocked this.
3. **Major: awk print-redirect detection is incomplete** (`:133`, AWKP `[^;}\n]*`). In `awk 'BEGIN{print "a;b" > "CLAUDE.md"}'` the program is masked and the write is allowed. Limitation 3's claim that awk `print > file` is still checked is false for this shape. The old guard blocked this.
4. **Major: other routes from quoted code to a shell** (`:132` KEY, `:291` GATE_RE). Examples: perl `open(F,"|...")`, php `passthru`, `make --eval`, `pwsh -Command`. The old guard caught them. The new limitation 3 text documents the loss, which contradicts work order 02 item 2.
5. **Minor:** the quotes in `'#'` inside the single-quoted `MASK_PY` (`:216`) close and reopen the bash string. This is harmless today but a hazard for later edits.
6. **Minor: rule 12 wording.** It is consistent and opens no new route. However, it does not state the rulings-02 item 2 boundary: a designated tool used as one step of a retry is still a retry. Limitation 1 also calls Grep a "designated route" while rule 12 lists only Read, Write, and Edit.

## Verified correct by the reviewer
- Every rule outside the redirect and command-word checks still matches NORM/NORM_JOIN.
- `exec_authority` and `find_cmd_word` are unchanged apart from the `local` declarations.
- With MASK=0 the old behavior is intact.
- deploy-engineer and incident-responder always get MASK=0.
- A python3 failure or a missing python3 falls back to MASK=0.
- An attacker-supplied `\003` byte only adds blocks.
- No baseline probe was removed or edited, and the required new block probes are present.
- Allow probes for cases A to D exist. That they pass rests on the human's validator output.

## Reviewer risks
- The python3 lexer call has no timeout.
- Hand-written lexing will keep finding gaps. A safer design is to allow only when both the masked and the unmasked views find nothing, or to drop masking on any construct the lexer does not fully understand.

## Orchestrator note
Hooks load live (limitation 8). The modified `guard-dangerous.sh` is already the guard enforcing this session, so findings 1 to 4, if correct, are open in the running session now. The orchestrator has not tested them.
