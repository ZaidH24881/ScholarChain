# Work order 18: documentation-engineer, README section 9 submission values

Owner: documentation-engineer. Edit only files you own.

Rules:
- Use Read and Edit only.
- Search only with plain `rg -F -n "literal" path` on literal paths. No pattern may contain backticks, `$`, `(`, `)`, `<`, `>`, `|`, `\`, `^` or `{`.
- No loops, pipes, inline python, link checks, sbt, scripts, AWS or git.
- After any refusal, stop that line of work and report it verbatim. Do not retry it in another form.

This is the last edit to files that the manifest hashes, before C2.

## Human ruling (docs/agent-runs/phase-17/human-rulings.md, "WO 18 values")
- Final tag name: **phase-17**.
- Repository: **https://github.com/ZaidH24881/ScholarChain** (private).
- Replace FINAL-COMMIT-SHA with a pointer, not a SHA. The final commit cannot be known before it is made.
- Keep deliverables.md:84 PARTIAL. Leave the November-only caveat as it is.

## Edits
1. README.md section 9.
   - **Repository row (about :390):** the value becomes "https://github.com/ZaidH24881/ScholarChain (private)". Keep the visibility check `gh repo view --json visibility` (A7).
   - **Final tag and commit row (about :391):** the value becomes:
     > tag `phase-17`; the commit is the one the tag points to: `git rev-parse phase-17^{commit}`. The `git log` check in the release-manifest row must show only the manifest commit.

     You may copy this text exactly. It goes into the Edit tool, not a shell.
   - **Release manifest row (about :392):** replace `FINAL-TAG` in the check with `phase-17`. Keep `<commit>` as the manifest's `commit` value. That value is not known until C2, so describe it as "the manifest's `commit` value".
2. Find every other use of the placeholders in your owned files and handle it the same way:
   - search with `rg -F -n` for each of `FINAL-TAG`, `FINAL-COMMIT-SHA` and `human fills in`, one search each;
   - search README.md, reports/final-report.md, docs/deliverables.md, docs/demo-script.md, docs/runbook.md and docs/reproduce.md;
   - put in the tag name and the repository URL;
   - wherever a commit SHA would be needed, use the pointer;
   - leave alone anything that can only be known after the tag, the push or the gate (the deliverables forward references to human-gate.md and README section 9 stay PENDING (after C2)).
3. Change nothing else.

## Report
- STATUS.
- Each edit as file:line, old text and new text.
- The results of the three placeholder searches after the edits. Expected: none, or only forward references, each explained.
- New links.
- COMMANDS RUN and REFUSALS.
