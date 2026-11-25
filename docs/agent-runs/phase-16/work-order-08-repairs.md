# Work order 08 (experiment-engineer): repair round 1

Source: docs/agent-runs/phase-16/review-report.md. Common rules. Edit only the named file. Run nothing. The repairs must be rules fixed before any answer exists; recorded Phase 9 answers may be used only as wording examples for the recheck, never to improve a score. Keep every finding's failure as a new self-test case.

- 08a, p16_freeze.py: B1 (row_count must accept JSON Lines: try JSON, then one object per line, else report size by lines; a file that is neither is a refusal, exit 4, never a traceback); M2 (plan the two phase-14 files and any other file the final p16_answers.py reads: read its whole text with Read, constants and argument defaults, and list them); m6: before `--force-rebuild`, refuse if any experiments/p16-*/raw run.json or run-a/run-b exists, unless `--allow-after-raw` is given and the reason is recorded in the manifest.
- 08b, p16_answers.py: M1 (a, b, c); M3 (exclude MISSING_EVIDENCE claims from support, conflicting and kept denominators, consistently with the agreement metric, and print their count); m1 (state as "not measurable", and report audit truncation beyond 30 claims); m2 (a missing plan counts as a miss, with the excluded count shown); m3 (a gold value may be satisfied by any mention; numbers inside names, titles and identifiers are ignored); m5 (at most one answer per question in the rating sheet; the key goes to a separate directory experiments/p16-answers/rating-key/).
- 08c, p16_er.py: m6 (derive refuses, exit 4, if the manifest sha256 differs from the raw run.json value).

Report per file: lines changed, the new self-test cases, and whether any definition changed (list each).
