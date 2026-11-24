# Work order 29: experiment-engineer, derive.py P15-4-1 to P15-4-4. PREPARED, NOT STARTED

Start with work order 27. Time-box 30 minutes. experiments/scripts/derive.py and experiments/README.md only; execute nothing.

1. P15-4-1: export scheduled_end_utc per phase (append without shifting the existing column slices).
2. P15-4-2: an answered request with null latency is excluded from the latency plots and counted as such; line 443 must not raise on it.
3. P15-4-3: self-test cases for both, and for the two P15-3-8 summary checks.
4. P15-4-4: blank line before "## Running" in the README.
5. Read the real D raw directory (Read tool, named files; not the 50 MB requests file in full) and list any shape that derive.py would misread. Change no raw file. Report what the raw data contains, without interpreting results.
