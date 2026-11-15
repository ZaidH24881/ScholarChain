# Phase 4 work order 03: factory-engineer (rule 12 clarification, text only)

Owner: factory-engineer. Authority: `rulings-03.md` item 3 (also `rulings-01.md` items 1 and 3, `rulings-02.md` item 2). Constitutional change for human ratification; never self-ratify. Do not commit.

## Context
Work order 02 was reverted by the human (`rulings-03.md` item 1). The control plane is at its ratified state. No hook, validator, settings, or agent file may change in this work order. **No guard-loosening work this phase.**

## Files and changes (Edit tool only)
1. `docs/agents.md`, control rule 12: add that using the designated tool for an action is not a workaround. The designated tools are Read for reading a file, Write for creating one, Edit for editing one, and Grep for searching file contents where it is available. That tool's own hooks still apply; if they refuse, that line of work ends. Also state the boundary from `rulings-02.md` item 2: a designated tool used as one step of retrying a refused intent is still a retry. Example: writing a file with Write and then processing it with a shell command to get back the result a refused command would have produced. Cite `rulings-01.md` (items 1 and 3), `rulings-02.md` (item 2), and `rulings-03.md` (item 3) as evidence.
2. `CLAUDE.md`, the rule 12 bullet under Ownership: one sentence that matches the same meaning.
3. `docs/agents.md`, known limitation 1: make its tool guidance consistent with the new rule 12 wording, including Grep. Record that the four Phase 4 false positives (`NR>3` in an awk program, `==> X` in a grep pattern, `>Ada` inside a quoted string, and `//` in a quoted heredoc body) are accepted known limitations, citing `work-order-02-factory-engineer.md` and `rulings-03.md`. Do not describe any guard behavior change; there is none.
4. Do not touch any other text. In particular, leave limitations 3 and 10, the hooks table, and every machine-readable block unchanged.

## Verification
- Run `bash .claude/hooks/validate-agent-files.sh` exactly as written, with no pipes or filters, and report its last summary lines.
- Paste the complete diff, `git diff -- CLAUDE.md docs/agents.md`, in your report.
- If a hook or permission refuses a call, stop and report `BLOCKED-ON` with the verbatim refusal (control rule 12).

## Report
Use your role file's report contract, plus the full diff.
