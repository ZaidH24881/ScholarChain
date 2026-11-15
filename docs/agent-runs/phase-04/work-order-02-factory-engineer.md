# Phase 4 work order 02: factory-engineer (guard false positives and rule 12 clarification)

Owner: factory-engineer. Paths: `.claude/hooks/**`, `docs/agents.md`, and `CLAUDE.md` only if the rule 12 summary there needs the same clarification. Authority: `rulings-01.md` item 3. This is a constitutional change: prepare it for human ratification, never self-ratify.

## Problem

`guard-dangerous.sh` treats text inside quoted strings, grep/awk/sed patterns, and heredoc bodies as shell redirects or command words. Verbatim refusals this phase:

| # | Command shape | Refusal |
|---|---|---|
| A | `unzip -l <jar> \| awk 'NR>3{print $4}'` | `Blocked: Output redirection would modify '3{print' outside the territory of 'build-engineer'.` (`prereq-02-report.md`, run 22) |
| B | `sbt check 2>&1 \| grep -vE ... \| grep -E "...==> X..." \| head -60` | `Blocked: Output redirection would modify 'x' outside the territory of 'domain-engineer'.` (`work-order-01-report.md`, refusal 3) |
| C | `python3 -c '...'` whose string literal contains an XML excerpt with `>Ada` | `Blocked: Output redirection would modify 'ada' outside the territory of 'domain-engineer'.` (`work-order-01-report.md`, refusal 2) |
| D | `python3 - <<'EOF'` heredoc whose body contains a `//` Scala comment | `Blocked: Executing '//' is denied: it is outside the approved script locations.` (`work-order-01-report.md`, refusal 1) |

Related, also from this phase (fix only if it falls out of the same change; otherwise report it): `prereq-02-report.md` run 17, `Output redirection targets '$s/in/x.txt', which cannot be resolved to a literal repository path` (a genuine unresolvable redirect, probably correct to keep blocking).

## Required changes

1. Redirect and command-word detection must ignore `>`, `<`, `//`, and similar text inside single-quoted strings, double-quoted strings, and quoted heredoc bodies (`<<'EOF'`, `<<"EOF"`). Text in unquoted heredocs, which the shell expands, needs a reasoned decision; document it.
2. Do not weaken anything else. Every existing block probe must still block, in particular:
   - real redirects (`> file`, `>> file`, `2> file`, `&> file`, `>| file`, fd redirects) to unowned, other-owner, constitutional, or unresolvable targets;
   - redirects that follow a closing quote or are glued to a quoted word (`echo 'x'>file`, `echo "x">file`);
   - command substitution and process substitution inside double quotes (`"$(cmd)"`, `` "`cmd`" ``), which the shell does execute;
   - every executable-location, script-authority, interpreter, `-c`, heredoc-into-shell, git, Terraform, AWS, secret-read, and non-roster rule;
   - the quote and Unicode normalization defenses (limitation 11). If normalization currently strips quotes before matching, the fix must not reopen the bypasses that normalization closes, such as quote-splitting a command word (`te'rr'aform`). Explain how your design keeps those closed.
   - Known limitation 1 deliberately blocks commands that merely *mention* dangerous operations (`grep 'terraform apply'`). Keep it unless you can show the change is safe. Scope: these four cases and their class (redirect and command-word false positives inside quoted text), not a general relaxation.
3. Add an allow probe for each of cases A to D (use the exact command shapes above, with harmless targets). Add block probes for any new edge your change touches: a real redirect right after a quoted string, a redirect inside an unquoted heredoc into a shell, `$(...)` inside double quotes.
4. Clarify control rule 12 in `docs/agents.md`, and the matching bullet in `CLAUDE.md` if it needs it: using the designated tool for an action (for example the Edit tool for file edits, which limitation 1 already recommends) is not a workaround. Retrying a refused intent through another route remains forbidden. Update known limitations 1, 3 and 10 where they describe behavior that changes.
5. Use the Edit tool (or Write for new files) for every file change.

## Verification

- `bash .claude/hooks/validate-agent-files.sh` (probes and hook tests), with its result lines pasted.
- Report the before and after behavior for each of A to D, and the count of block probes before and after (it must not go down).
- If a hook or permission refuses a call, stop and report `BLOCKED-ON` with the verbatim refusal (control rule 12). Do not commit.

## Report

Your role file's report contract, plus the full list of changed lines grouped by file and the design note for item 2.
