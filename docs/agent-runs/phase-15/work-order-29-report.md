# Work order 29 report: experiment-engineer (items 1 to 4; saved by the orchestrator; condensed)

STATUS: BLOCKED-ON (nothing executed; item 5 waits for D's raw data). Modified experiments/scripts/derive.py and experiments/README.md.
P15-4-1: scheduled_end_utc appended. P15-4-2: null-latency answered requests excluded from latency plots and percentiles, counted in answered_no_latency, plot labels and missing.csv; query_rows no longer raises. P15-4-3: self-test cases (the second P15-3-8 check only on the Spark pass). P15-4-4: blank line.
Human: `python3 -B experiments/scripts/derive.py --self-test`. Two multi-pattern rg calls disclosed; no refusals.
