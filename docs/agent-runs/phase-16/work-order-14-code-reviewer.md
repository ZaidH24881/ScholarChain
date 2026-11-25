# Work order 14 (code-reviewer): evidence review of docs/evaluation-draft.md

Read-only. Read docs/evaluation-draft.md, docs/agent-runs/phase-16/work-order-13-documentation-engineer.md and its report, prompt.md (P16-R4, gate), human-rulings.md, review-report.md, and the sources it cites: experiments/results/p16-*.csv, raw run.json files, the phase-16 logs in /Users/zaidhaidry/scholarchain-runs/phase-16 if readable, experiments/results/summary.md.
1. Recheck the headline tables against the CSVs: every number in groups 1, 2, 3, 5 and 6 tables that a reader would quote (all counts, rates and CI ends), and the cited denominators. List each wrong or untraceable value with its correct value.
2. Claims without evidence, wording stronger than the data, missing threats (ER correction bias, DBLP dependence, dev reuse, consistency-check nature of the recompute, self-hits, single run, image-standin), and the author's own listed doubts.
3. The gap: CSV first-pass totals 90/79/94 (263) against the agent's 93/82/94 (269): find the cause in p16-factory-first-pass.csv and the ledger (read only).
4. Cited paths exist (Glob/Read); say which do not. Which claims rest on files outside Git.
5. The gate: measured facts separated from interpretation; negative results kept (0 of 5 smokes fully verified, E self-hits only, F outage, EMR 001, load 01, D partial, abstentions: those in groups 4 and 7 not required yet).
Report APPROVE or REQUEST_CHANGES with findings by severity and owner. Aim for 30 minutes.
