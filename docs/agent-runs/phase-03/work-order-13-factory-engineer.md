# Phase 03 — Work order 13 — factory-engineer: dataset-engineer role file says validation is human-run

Authority: `docs/agent-runs/phase-03/rulings-07.md` item 3. Review: `docs/agent-runs/phase-03/review-01-report.md`, minor 6. Background: `work-order-10-report.md`, open decision 1.

## Change (Edit tool only)
In `.claude/agents/dataset-engineer.md`, make the role file consistent with the docs/agents.md bullet "Dataset validation is a human-run gate" and with control rule 12.
- **Procedure step 4** currently reads: "Run the manifest validation, `bash -n` on every script, and `sbt check` when tests exist." It should say instead:
  - run `bash -n` on every script;
  - manifest validation (`validate-manifest.sh`, `test-validate-manifest.sh`) is human-run, and its output is recorded under `docs/agent-runs/<phase>/`;
  - the agent never runs or replicates those scripts (control rule 12);
  - run `sbt check` when source tests exist.
- Check the role file's other text for the same conflict, for example law 5 ("every manifest change ships with a validation test", which is still correct) and law 2 or the report contract. Fix only actual conflicts, minimally.
- Do not change the tools, the ownership, or any other file.

## Verify and report
- Run `bash .claude/hooks/validate-agent-files.sh` after your last edit. Paste the real summary tail and the exit code.
- Give the exact diff.
- Control rule 12: on any refusal, stop and report it.
- Use your report contract. This change is ratified at phase close together with rule 12.
