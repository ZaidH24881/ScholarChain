# Work order 18 report (documentation-engineer), saved by the orchestrator

STATUS: COMPLETE. Files modified (both owned by documentation-engineer): README.md and docs/deliverables.md. No refusals. No source or build file changed.

## Edits
- **README:390 (Repository row).** The value is now https://github.com/ZaidH24881/ScholarChain (private), with the A7 visibility check kept.
- **README:391 (Final tag and commit row).** It now reads: tag `phase-17`; the commit is the one the tag points to, `git rev-parse phase-17^{commit}`; the `git log` check must show only the manifest commit.
- **README:392 (Release manifest row).** The check now reads `git log --oneline <commit>..phase-17`, where `<commit>` is the manifest's `commit` value.
- **README:297-298 (section 7, step 1).** The clone step now uses the repository URL and `git checkout phase-17`.
- **deliverables:133.** The URL is filled in, citing human-rulings.md "WO 18 values". The row stays "PENDING (after C2; see README section 9)" (agent assumption).
- **Unchanged as ruled:** deliverables :134 and :138 (forward references), :84 (PARTIAL) and the November caveat.

## Searches after the edits
`FINAL-TAG`, `FINAL-COMMIT-SHA`, `human fills in` and `repository URL` were each searched in the six documentation files. There are no matches.

## New links
One: deliverables:133 links to agent-runs/phase-17/human-rulings.md. The agent read the target.

## Orchestrator spot-checks (passed)
- README:390-392 and :297-298 read as reported.
- git status shows only owned docs plus files under docs/agent-runs/phase-17/.

## Open item (for the gate; no change, because the file is hashed after C2)
deliverables:133 shows the URL and is still marked PENDING (after C2). This is accurate in substance: grader access and the tag on the remote come after C2.
