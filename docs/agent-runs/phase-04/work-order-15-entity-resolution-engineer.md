# Phase 4 work order 15: entity-resolution-engineer (TextFold: remove format characters)

Owner: entity-resolution-engineer. Territory: `modules/entity-resolution/**` only.

## Context
- Your previous work: `work-order-08-entity-resolution-engineer.md`, `work-order-08-report.md`.
- Failing adversarial test (owned by test-engineer; read it, never edit it): `tests/adversarial/.../UnicodeAdversarialSuite.scala`, "zero-width and bidirectional format characters inside a name token do not split the token" (line 119: invisible characters change the folded name).

## Human ruling (rulings-07 item 1, binding)
Zero-width and bidirectional formatting characters are removed by `TextFold`; they never split a token. Change `TextFold`, bump the key-set version, and add tests.

## Tasks
1. Remove Unicode format characters (general category Cf: zero-width space/joiner/non-joiner, word joiner, BOM, bidi embeddings, overrides, isolates and marks, soft hyphen, and the rest of Cf) in `TextFold` before tokenization, so they never split or appear in a token. Other non-letters keep their current behavior. Document the rule.
2. Bump every version constant whose output can change because of this: `ResearcherBlocking.KeySetVersion` and `WorkBlocking.KeySetVersion`, and the feature-set versions if folded text feeds any feature value. Say which you bumped and why.
3. Feature tests that fail without the change: each Cf class inside a token, at token edges, and between tokens next to a real space; idempotence; pinned new versions.
4. Do not edit `modules/hadoop` or `tests/**`. If tests there pin old version strings and fail only because of the bump, report them with file and line for routing; do not change them.

## Rules
- **Tool route (rulings-08 item 1):** use the Read, Grep, and Glob tools for all reading and searching, and Bash only for sbt commands, never piped into a filter. If the Grep tool is unavailable, use Read and Glob; never fall back to shell grep, sed, awk, or pipelines. This is the designated route from the start, not a retry.
- Edit files only with Write and Edit (no python, sed, or perl edits through the shell). Run checks only through `sbt`.
- On any refusal by a hook, permission rule, or classifier: stop immediately and report `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner. Do not retry in any form.
- **sbt route (rulings-09):** run sbt in the foreground with the Bash timeout set to 600000 ms; never pipe, redirect, or background sbt, and never wait on a background process. Run narrow tasks first (`sbt -batch entityResolution/test`, then `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.UnicodeAdversarialSuite"`), then `sbt -batch entityResolution/scalafmtCheck entityResolution/Test/scalafmtCheck`. Do **not** run the full `sbt -batch check`: subagent commands are moved to the background after 180 s and the full check takes about 627 s, so the orchestrator runs it under control rule 11. If any sbt command is moved to the background anyway, do not wait on it or read its output file; stop and report what you saw. Report `STATUS: COMPLETE` only for the narrow tasks you saw pass, and say the full check is left to the orchestrator.
- Report every sbt result as returned. Do not commit.

## Report
Your report contract, plus the old and new version constants and the exact list of removed characters or categories.
