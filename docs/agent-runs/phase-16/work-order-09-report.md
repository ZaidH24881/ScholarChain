# Work order 09 report (experiment-engineer, fresh), condensed by the orchestrator

STATUS: BLOCKED-ON human (script runs). No refusal. Files: experiments/p16-factory/raw/20261124T220000Z/{ledger-g-phase04.csv (100 rows), ledger-g-refusals-05-10.csv (26 rows), coverage.csv, supplement-first-pass.csv (not read by the script)}. Own times 21:49Z to 21:53Z; the label is later than the work.

Plain counts (the script is authoritative): phase 04 manual interventions 60, reviewer findings 21, repair iterations 9 (7 counted), violations 6, rule 12 items 3, substantial human rewrite 1 unknown (a human `git checkout` revert to ratified text). Refusals recorded inside phase 05 to 10 reports: 26 rows (phase 05 3, 06 8, 07 2, 08 1, 09 11, 10 1).

Still missing: most phase-04 work-order reports and several reviews; code-reviewer, phase-close and status files of phases 05 to 10; gates of 06 and 07 were not opened (recorded totals there are higher than the rows). Lower bounds.

Orchestrator handling, unless the human rules otherwise: two separate count tables (p16_factory.py reads one directory; no change); the 8 supplement first-pass values stay out of the rates; unknown stays unknown.
