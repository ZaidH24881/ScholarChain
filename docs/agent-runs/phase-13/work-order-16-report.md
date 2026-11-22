# Work order 16 report (documentation-engineer, repair round 2), as returned (condensed)

STATUS: COMPLETE. Modified: `docs/reproduce.md` only. Executed only `ls` and `find`; all 29 link targets exist.

Changes:
- **Section 8:** run 1 is marked superseded. Run 2 is recorded: exit 0, 148 collected files (146 remapped) plus index.json and SHA256SUMS, 1,023,184 bytes, the checksums, and the orchestrator's checks. Run 2's false FAIL markers are quoted and attributed to P13-2-1, fixed in WO 14. Run 3 has a placeholder.
- **ERR-trap text corrected:** `sc_on_err` prints EVIDENCE and FAIL but does not exit, so under `set -e` the exit status is the failed command's own status. This is a reading of the code, not an observed run.
- **P13-2-5:** the verify-release-tree row now includes exit 1, plus exit 2 for a malformed SHA and exit 4 for a commit not in the repository or more than 200 commits (all from the code).
- **P13-2-6:** the manifest path is `target/package/<sha12>/…`, where `<sha12>` is the first 12 characters of the plan's `source_git_sha`. `<plan-sha12>` is used only for approval records.
- **P13-2-7:** sections 4 and 7, steps 7, 12, and 13, and the exit-code rows. They describe SIGTERM-only apply with no upper bound, the repeating WARN, INT and TERM trapped and not forwarded, the backup, and exit 1. The operator procedure is stated, and the page notes the signal paths were checked by syntax only.
- **Outputs file:** "after every successful apply" (ruling cited); the `.stale-<utc>` rename.
- **P13-2-8:** the archive-evidence RETRY line goes to stderr.

Remaining disagreements (routed to round 3 by the orchestrator):
1. Script headers say an unexpected error exits 1, but `sc_on_err` does not exit; the status is the failed command's own. Owner: infra-engineer.
2. The state paragraphs in the deploy.sh and rollback.sh headers (`deploy.sh:85-88`, `rollback.sh:43-47`) do not mention the backup after an interrupted apply. Owner: infra-engineer.
3. The verify-release-tree.sh header leaves out the exit-2 (malformed SHA) and exit-4 (commit not in the repository, more than 200 commits) cases. Owner: infra-engineer.
4. The run 3 numbers and the choice of evidence directory to commit are still open. Owners: orchestrator and human.
