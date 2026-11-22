# Work order 19 report (documentation-engineer), as returned (condensed)

STATUS: COMPLETE. Modified `docs/reproduce.md` only. It ran only `ls` and `find`; no refusals. Every new link was checked and exists. No script is newer than the dry-run files, so the dry runs exercised the post-WO-18 scripts.

Changes:
- **New section 10.1:** an observed dry-run table (7 rows: exit code, final STEP or RESULT line, link).
- **New section 10.2:** plan-03 and plan-04 side by side:
  - add=173 change=0 destroy=0 in both;
  - plan_file_sha256 c8c9b64b…a05 and c71ac072…01d;
  - equal plan_normalized_digest 6d28bd9a…fc1;
  - 189 entries each; `source_git_clean=false`.
- **WO 18 behaviour:** the outputs file is retired on a failed or interrupted apply. On an interrupt where Terraform still exits 0, the script exits 1 with the exact WARN and gives the recovery steps. The guidance is "do not press Ctrl-C again" everywhere.
- **Ruling 2:** the missing upper bound after SIGTERM is stated as "the one exception" to P13-R10, in sections 4 and 7.
- **Ruling 5:** the `~/scholarchain-runs/<phase>/<utc>-<script>.txt` rule. The scripts do not write there yet (Phase 14), so every real-run command tees there by hand.
- **Ruling 6:** a run table; run 4 is the one committed, and runs 1 to 3 are deleted.
- **Ruling 8:** the real smoke test uses a researcher from the gold pairs; the Phase 15 pipeline needs a DBLP-slice inputs configuration.

Disagreements and risks reported:
1. The deploy dry run stopped at the first refusal (`git-tree`). The checks after it (plan checksum, approval record, release tree, package and image) were not reached in the dry run.
2. The archive-evidence dry run verified run 3, not run 4.
3. The account ID appears in committed Phase 13 evidence: the plan summaries, `dryrun-cleanup.txt`, and the commands in the phase-close report. The page's claim that it is never committed was corrected.
4. Cosmetic: the pipeline dry-run placeholder WARN wraps across lines, so two variable names print without the WARN prefix.
5. The cleanup dry-run destroy line leaves out the interrupted case (the same as carried P13-3-3).
6. Ruling 5 needs a script change (Phase 14).
