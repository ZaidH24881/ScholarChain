# Phase 5 rulings 04 (human, after work order 08; recorded by orchestrator)

1. **Code review of 06 to 08.** Send work orders 06, 07, and 08 to `code-reviewer` now.
2. **`verifyJdkGuard` step accepted.** The `verifyJdkGuard` step in the `check` alias is accepted. At phase close, `factory-engineer` updates `CLAUDE.md` and `docs/agents.md` to describe what `sbt check` runs. This is part of the item 4 batch.
3. **Domain-engineer repair, now.** It covers:
   - the three minor findings from work order 05;
   - every integer setting that still accepts decimals (for example `config-version = 1.5`).

   The agent runs only narrow sbt tasks. The orchestrator then runs the full `sbt check`.
4. **Phase-close factory-engineer batch.** Record it now; do the work at phase close.
   - **(a)** The SubagentStop hook must not start sbt while another sbt is already running. It must refuse the stop, or wait for that run's result, instead of launching a second sbt.
   - **(b)** Role-file tool lists must match the tools agents actually have.
   - **(c)** The `sbt check` description from item 2.
5. **Data ready (DBLP).**
   - **Location and contents.** A bounded DBLP slice is at `~/scholarchain-data/dblp/snapshot_date=2026-11-01/`: 8 MiB, snapshot 2026-11-01, size verified. It contains 2,443 inproceedings, 1 article, and 8,993 incollection records (`docs/agent-runs/phase-05/human-dblp-slice-types.txt`).
   - **Pipeline run.** After the domain-engineer repair passes the full check, the orchestrator runs the local pipeline on this slice, with output under `target/`. It reports the researcher and work candidate counts, and notes whether any year or venue filter reduced them.
   - **Re-issue condition.** If there are at least 250 researcher pairs, the orchestrator re-issues work order 01 with the standing instructions. OpenAlex is still pending.
6. **Standing rules.** One sbt at a time. Do not commit.
