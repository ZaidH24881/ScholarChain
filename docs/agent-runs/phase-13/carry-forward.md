# Phase 13 carry-forward list (orchestrator, 2026-11-21)

The Phase 12 carry-forward list (`docs/agent-runs/phase-12/carry-forward.md`) stays in force for Phase 14, except for the items Phase 13 closed:
- B16-1, the pre-deploy git check (now `verify-release-tree.sh`);
- B16-3, the `/deploy` bootstrap variant;
- the storage-contract.md wording;
- the archive-evidence split;
- `run-experiment.sh` and `archive-evidence.sh`, now authored.

B16-2 (the CLAUDECODE quoting gap) stays a documented known limitation (limitation 18).

| Id | Owner | Target | Reason |
|---|---|---|---|
| P13-3-2: `sc_on_err` does not exit, so an unexpected error can end with the failed command's status (for example 128), outside the 0-4 set; the headers and `docs/agents.md:190` say "1" | infra-engineer; factory-engineer (`docs/agents.md`) | Phase 14 | Human ruling Q5. Fails safe: deploy-engineer treats any non-zero code as "do not prepare". |
| P13-3-3: the state paragraphs in the deploy, rollback, and cleanup headers leave out the backup after an interrupted apply | infra-engineer | Phase 14 | Q5. Documentation only; `docs/reproduce.md` covers it. |
| P13-3-4: the verify-release-tree header does not name the exit-2 and exit-4 cases | infra-engineer | Phase 14 | Q5. Cosmetic. |
| P13-2-7 residual: no upper bound after SIGTERM on apply and destroy | human | closed at gate | ACCEPTED (gate ruling 2): the one exception to the timeout rule, documented in docs/reproduce.md. |
| **Phase 14 first work order (gate ruling 4):** a `*.tfplan` read deny; `generated` ownership for `releases/deployments/**` and `releases/pipeline-runs/**`; a committed approval record for pipeline runs (bind `--approval-ref`) | factory-engineer, infra-engineer, human | Phase 14, first work order | No more constitutional changes in Phase 13. |
| Real-run logs outside the repository at `~/scholarchain-runs/<phase>/<utc>-<script>.txt`; collect-evidence.sh copies them into `evidence/` (gate ruling 5) | infra-engineer | Phase 14 | Needs a script change: the scripts do not write or collect there yet. |
| Real smoke test with a researcher present in the loaded data, taken from the gold pairs, not the "Ada Lovelace" placeholder (gate ruling 8) | deploy-engineer (prepares), human (runs) | Phase 14 | |
| A Phase 15 pipeline inputs configuration for the DBLP slice (gate ruling 8) | dataset-engineer, infra-engineer | Phase 15 | |
| Runtime verification of the signal, watchdog, ECR-digest, outputs-file, and label paths | human, deploy-engineer (verify) | Phase 14 first deploy | Checked by syntax and review only. |
| Pipeline dry-run placeholder WARN wraps, so `SC_COST_USD_PER_INSTANCE_HOUR` and `SC_COST_CAP_USD` print without the WARN prefix (`dryrun-run-bounded-pipeline.txt:23-25`) | infra-engineer | Phase 14 | Cosmetic (WO 19). |
| Dry-run coverage after the first refusal: deploy and rollback stopped at `git-tree`, so the later checks were not exercised | human, deploy-engineer | Phase 14 | Dry-run again from the clean committed tree before the first apply. |
| B16-4: `infra-engineer.md` law 6 wording | factory-engineer | Phase 14 | Unchanged from Phase 12. |
| Hook text-matching false positives met in Phase 13 (`refusals.md`: `.env` as a jq path, `$var`, parentheses, `\|` in rg patterns) | factory-engineer, human | optional | Known limitations 1 and 10. |
