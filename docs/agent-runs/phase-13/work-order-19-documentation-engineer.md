# Work order 19: documentation-engineer (docs/reproduce.md, observed results and gate rulings)

Owner: documentation-engineer. Phase 13. Orchestrator, 2026-11-22. Common rules: `docs/agent-runs/phase-13/common-rules.md`.

Read first: `human-rulings.md` (the last section, "Dry-run and plan results, and the gate rulings", and its ruling 3 table) and `work-order-18-infra-engineer.md`. Then read the outputs: the seven `dryrun-*.txt` files, `plan-summary-03.txt`, `plan-summary-04.txt`, and `collect-evidence-04-output.txt`, all in `docs/agent-runs/phase-13/`. Read `scripts/lib/common.sh` (`sc_tf_apply` and `_sc_apply_on_signal`), and the headers of `deploy.sh`, `rollback.sh`, and `cleanup.sh`, for the WO 18 change. Update `docs/reproduce.md`:

1. **Observed dry-run results.** One table: script, the command as recorded, the exit code, the final STEP or RESULT line, and a link to the file.
   - deploy, rollback, and run-experiment: 4 (expected refusals: dirty tree, dirty tree, not-approved);
   - run-bounded-pipeline, archive-evidence, cleanup, and smoke-test: 0.
   
   Replace the "expected" wording with the observed result where it now exists.
2. **Plan reproducibility (P13-R4).** plan-03 and plan-04: add=173 change=0 destroy=0; `plan_file_sha256` c8c9b64b… and c71ac072… differ; `plan_normalized_digest` 6d28bd9a… is equal in both; the 189-line normalized lists are identical (orchestrator `cmp`); `source_git_clean=false` (an uncommitted tree; review only). Copy the full hashes from the summaries.
3. **WO 18 (P13-3-1, P13-3-5).**
   - A failed, timed-out, or interrupted apply or destroy retires the outputs file to `.stale-<utc>`.
   - Interrupt with Terraform exit 0: the script exits 1 with the exact WARN, and the post-apply steps do not run. The recovery: review the outputs, then a new no-change plan, approval, and run again (for cleanup: run it again).
   - The Ctrl-C guidance is "Do not press Ctrl-C again".
4. **Ruling 2.** State explicitly that the absence of an upper bound after SIGTERM on terraform apply and destroy is **the one exception** to the bounded-runtime and timeout rule (P13-R10), accepted by the human because protecting the local state outranks the timeout rule. Cite `human-rulings.md`.
5. **Ruling 5 (planned for Phase 14).** Real-run logs go outside the repository, to `~/scholarchain-runs/<phase>/<utc>-<script>.txt`, so the tree stays clean for the runners; collect-evidence.sh copies them into `evidence/` afterwards. State that the current scripts do not yet write there or collect from there (a Phase 14 carry-forward). Until then, the human tees to that path by hand.
6. **Evidence (ruling 6).** The final Phase 13 collect-evidence run is run 4, `evidence/20261122T005935Z-7fcb210ff858/`: 152 files, plus index.json and SHA256SUMS; take the checksums from `collect-evidence-04-output.txt`. Only that run is committed. Runs 1 to 3 are deleted before the commit. Note that the dry-run outputs are committed under `docs/agent-runs/phase-13/` and are not part of the collected set.
7. **Ruling 8.** In the smoke-test step: the real smoke test uses a researcher present in the loaded data (from the gold pairs), not the dry-run placeholder. The Phase 15 pipeline run needs its own inputs configuration for the DBLP slice.

Write only `docs/reproduce.md`. Execute only `ls` and `find`. Report the remaining disagreements.
