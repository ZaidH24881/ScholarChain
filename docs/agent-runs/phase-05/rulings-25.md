# Phase 5, rulings-25 (human, 2026-11-17; recorded by the orchestrator)

These are the human's rulings on the work order 51 review. **This is the final Phase 5 change. No further guard code is to be written in this phase.**

1. **H1 accepted.** The new deliberate false positives listed in limitation 1 are accepted.
2. **H2 confirmed.**
   - When an agent reports `BLOCKED-ON` after a source change, the agent's stop hook does not run its sbt check. The orchestrator's full check (control rule 11) is the gate.
   - Control rule 9's "rerun the blocked agent" does not apply when the only thing blocking the agent is the orchestrator's full check.
3. **Carried over, not fixed in this phase:** H3, H4, H5, and the reviewer's out-of-scope notes:
   - wrapper forms in the script-location rules;
   - zsh alias expansion;
   - `git grep -O`;
   - the `markTestRun` marker text.

   These are documented in limitations 10 and 17 as known gaps of the heuristic shell guard. The file-tool fence remains the primary control.
4. **Work order 52 (`factory-engineer`) is a text-only change, with no hook code.** It must:
   - correct the "in every spelling" claim in `docs/agents.md` so that it states the wrapper and here-string gaps;
   - fix the wrong `time -p` example in limitation 1;
   - make limitation 10 cite only archived evidence, or remove the uncited claims;
   - fix line 3 of `dependency-updater.md`;
   - run the validator and the hook tests.

   No code review is needed for a text-only change.
5. **Then:**
   - update `phase-05-status.md` with the final state, the carry-overs, and the list of files to commit;
   - stop for the human to ratify work orders 45 to 52.

   Do not commit.
