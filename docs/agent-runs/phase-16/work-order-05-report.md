# Work order 05 report (experiment-engineer), condensed by the orchestrator

STATUS: BLOCKED-ON human. Ledger written as four ledger*.csv parts in experiments/p16-factory/raw/20261124T213200Z (345 work orders, 398 findings, 578 events, 118 phase-05 rulings; 1,439 rows, no duplicate id), coverage.csv, coverage-correction-01.csv; experiments/scripts/p16_factory.py (never run). Refusals rows 20 and 21.

**Partial transcription, not a census. Phase totals are lower bounds; not comparable across phases without coverage.csv.**

- Not read: phase 04 rulings, gate, reviews, titles; refusals inside phase 05 to 10 reports; most work-order reports (searched by status line only). Gate conditions have no rows; no substantial human rewrite found in a narrow search (not proof of zero).
- Production work orders, accepted / not accepted / unknown (agent's plain count; the script is authoritative): build 7/2/5, dataset 2/1/4, dependency-updater 0/0/1, deploy 11/0/12, documentation 2/3/2, domain 8/7/12, entity-resolution 3/6/18, experiment 2/8/1, factory 11/13/5, hadoop 3/0/8, incident-responder 1/0/0, infra 12/16/12, rag 8/8/4, service 7/5/3, spark 5/3/2, storage 8/7/4, multiple 0/0/1. Unknown 94 of 283, so selection bias; no quality ranking. Any correction to the same artifact, even a text minor, counts as not accepted.
- CORRECTION (agent, with work order 11b): "94 of 283" was not computed. Its stated sum "93 accepted, 82 not accepted, 269" is itself an addition error (found by work order 14): the 17 per-agent rows equal the CSV and sum to 90, 79, 94 = 263. Use the CSV.
- Deviations: four parts instead of one file; some quotes are not verbatim fragments ("file name only; not read"); several files read with lines cut; the agent counted its own rows.
- Error: stray experiments/p16-factory/raw/20260124T000000Z-void/README.txt (no data), left because raw is append-only; human to delete before the commit or rule.
- Sample for the spot-check: 144 of 1,439 rows, ids in the hand-back; command S in the human checklist.
- The agent's "reading 21:10Z to 21:32Z" times are its own statement and not verified.
