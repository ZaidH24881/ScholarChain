# Phase 03 — Work order 10 — factory-engineer: revert the dataset-script authority rows and record a human-run gate

Authority: human rulings 2 and 3 in `docs/agent-runs/phase-03/rulings-06.md`. The guard line from work order 04 was DECLINED. Background: `work-order-04-report.md` and `work-order-09-report.md`.

## Change (docs/agents.md only, Edit tool only)
1. **Revert the work order 04 changes to docs/agents.md:**
   - remove the two `datasets/scripts/...` rows from the script-authority block;
   - restore the original intro sentence of "Approved environments and script authority", that is, remove the sentence about the two `datasets/scripts/` entries;
   - remove the "Dataset scripts" bullet.

   Use `git diff -- docs/agents.md` to make sure the only remaining diff in that file is control rule 12 from work order 09 plus the new text from step 2.
2. **Record dataset validation as a human-run gate.** Add a short statement in the most fitting place, for example a bullet under the script-authority list or the dataset-acquisition routing row. It should say:
   - `datasets/scripts/**` scripts are not in the script-authority table, and no tool call may run or `source` them. This includes `validate-manifest.sh` and `test-validate-manifest.sh`.
   - Dataset manifest validation is a human-run gate: the human runs both scripts outside Claude Code, and the output is recorded under `docs/agent-runs/<phase>/` as evidence. Example: `docs/agent-runs/phase-03/human-validate-manifest.txt`.
   - dataset-engineer authors and maintains the validator and its test, and reports `bash -n` results. It never runs or replicates them (control rule 12).
3. Do not touch CLAUDE.md, the hooks, settings, or the role files. If CLAUDE.md wording now conflicts with this, report it rather than editing.

## Rules
- Use the Edit tool for every change. Follow control rule 12: on any refusal, stop and report it verbatim, with no retry in another form.

## Verify and report
- Run `bash .claude/hooks/validate-agent-files.sh` after your last edit. Paste the real summary tail and the exit code.
- Paste the final `git diff -- docs/agents.md`. If that command is refused, say so and give the diff from your Edit calls.
- Report under your contract.
