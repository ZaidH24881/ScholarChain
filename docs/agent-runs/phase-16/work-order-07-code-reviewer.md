# Work order 07 (code-reviewer): Phase 16 scripts and freeze, before any run

Read-only. Read docs/agent-runs/phase-16/prompt.md, plan.md, human-rulings.md, common-rules.md, factory-metric-definitions.md, work orders 01b to 06 and their reports, then experiments/scripts/p16_freeze.py, p16_er.py, p16_graph.py, p16_retrieval.py, p16_perf.py, p16_answers.py (all never executed). Skip p16_factory.py if absent. No script has run and no test output exists.

Find only what would make a reported number wrong, a run fail, or the freeze unsound:
1. Syntax or obvious runtime errors; wrong constants, paths, column names against the real files (open them with Read).
2. Gate checks: are files hashed before results are computed; does any script use a label or question before the freeze check; is any label LLM-written or any LLM used as a judge; does the freeze list every input each script reads (including p16_answers.py past line 260, which the author of p16_freeze.py could not check)?
3. Metric definitions: precision, recall, F1, unresolved, coverage, per path, zero denominators, bootstrap resampling unit, Wilson use, percentile method, Recall@K self-hit handling, retrieval and answer denominators, the claim-to-value rule (false contradictions and false passes), blinding of the rating sheet, abstention scoring (false answers and false abstentions).
4. Circularity: is any "independent" recomputation derived from the exported values it is compared with?
5. Overwrite and append-only behaviour, determinism, secrets and network.
Report APPROVE or REQUEST_CHANGES with findings ranked by severity (blocker, major, minor), each with file, line, evidence and the failure it causes. Do not fix. Keep to verified findings; write no speculation. Aim for 30 minutes.
