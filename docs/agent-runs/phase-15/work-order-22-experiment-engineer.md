# Work order 22: experiment-engineer, derive.py repairs P15-2-1 and P15-2-2

Read common-rules.md, review-report.md (round 2), work-order-08-report.md, scripts/lib/pipeline-record.sh, modules/rag/.../benchmark/RetrievalModes.scala. Time-box 30 minutes. Edit ONLY experiments/scripts/derive.py (a full check is running; touch nothing else). Execute nothing.

1. P15-2-1: parse `RETRIEVAL {json}`, `RETRIEVAL_MODES` and `RETRIEVAL_RESULT` lines of `.txt` files in experiments/e-retrieval-modes/raw/<run>/; keep failed and unsupported rows; show `unitsBeyondSelf` next to raw overlap; label the backend. An E directory without a runner record is expected: say "tool output, no runner record", not an error.
2. P15-2-2: pipeline-runs.csv and tables.md show cluster_state, cluster_may_be_running and record_incomplete, prominently when true or "unknown".
3. Self-test cases for both (they must fail without the change).
