# Work order 40 report: experiment-engineer (saved by the orchestrator; condensed)

STATUS: BLOCKED-ON (human self-test, review). Modified experiments/scripts/derive.py and experiments/README.md. Nothing executed; no refusal.

The agent started before work-order-37-report.md was saved (orchestrator sequencing error), so it worked from WO 40's own text and the raw shapes; the reviewer compares with WO 37 F1, F2 and the docstring.
F1: rows gain t_end (from ts_end; None when absent, unreadable or before start); a poll is "before" only if its end (or start when no usable end) is in an earlier second than the activity; effect_s uses poll end; a negative lag is clamped to 0.0 and effect_note gives the raw value; no usable end uses the start and says so. F2: the 60 s slack applies only when the service has no earlier activity in the window. effect_note is the last column of scaling-events.csv. F3 and F5 labels only. README line 16.
Lines (current): 500-508, 523, 597-606, 645-646, 660-663, 669-678, 685, 1492-1493, 1561-1563, self-test 1783-1824 and 1936-1937.
Self-test cases: own-in, own-out, span, end, no-end, no-end-own, end-before-start, two. The old code fails each (by reading). Other users of the poll rows: none shifts.
Risks: real scale-ins should show an effect near 1 s, limited by poll resolution; a small positive lag for another reason is not flagged; clock offset unmeasured.
Human: `python3 -B experiments/scripts/derive.py --self-test` must print `derive: self-test passed`, exit 0.
