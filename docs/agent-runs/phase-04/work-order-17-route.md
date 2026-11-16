# Phase 4 repair round (work orders 17 to 22): common route (rulings-10 item 9)

Every work order in this round includes these rules.

- **Reading and searching:** Read, Grep, and Glob tools only. If Grep or Glob is unavailable, use Read with explicit paths. Never use shell grep, sed, awk, find, cat, head, tail, ls, xargs, or pipelines.
- **Editing:** Write and Edit only. To put an invisible or special character in source, use a Scala escape (`​`) or a code-point helper, never the literal character, and confirm with Read.
- **Bash:** only for sbt, in the foreground, Bash timeout 600000 ms. Never pipe, redirect, or background sbt; never wait on a background process. Subagent commands are moved to the background after about 180 s, so run narrow tasks (one project or one suite per command). If a command is moved to the background anyway, do not wait on it or read its output file; record it as "not observed" and stop sbt work. **Do not run the full `sbt check`**; the orchestrator runs it under control rule 11.
- **One sbt at a time:** other agents in this round run sbt one after another; do not start sbt in the background.
- **Refusals:** on any refusal by a hook, permission rule, or classifier, stop immediately and report `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner. Do not retry in any form.
- Feature tests for every behavior change, failing without it. Do not commit.
- Report `STATUS: COMPLETE` only for narrow tasks you saw pass, and say the full check is left to the orchestrator.
