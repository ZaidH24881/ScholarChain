# Work order 22 report: experiment-engineer (saved by the orchestrator; condensed)

STATUS: BLOCKED-ON (nothing executed or parsed). Modified experiments/scripts/derive.py and experiments/schema/experiment-manifest.schema.json.
- P15-2-1: parses RETRIEVAL_MODES, RETRIEVAL {json}, RETRIEVAL_RESULT lines of .txt(.gz); all row statuses kept; raw overlap beside units_beyond_self; backend labelled; "tool output, no runner record". P15-2-2: attention, cluster_may_be_running, cluster_state, record_incomplete in pipeline-runs.csv and tables.md. Self-test cases for both.
- Schema: `"phases": true` declared in the allOf/0 then-branch; the top-level shape still constrains it; `required` unchanged.
- Risk: E has no runner record, so git_sha, manifest hash and times must be recorded by hand for E. About 250 new lines never run.
Human: `python3 -B experiments/scripts/derive.py --self-test`; py_compile; jq empty on the schema.
Deviations: compound reads before reading the rules. No refusals.
