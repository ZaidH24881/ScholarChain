Rulings on work order 40:

Option A, with constraints. entity-resolution-engineer reads er-adj-prompt-v1, the evidence actually sent, and a sample of cached replies, and diagnoses why the model abstains. It proposes er-adj-prompt-v2 with tests and no API calls. Any assessment of prompt changes uses calibration-split pairs only; test-split labels must not inform the prompt. Keep the untrusted-data protections and the strict schema; abstention must remain possible.
One iteration only: after v2, a dry run, then my security review, then one run I execute myself with the same settings and a new out-dir. Whatever v2 produces is scored once on the test split and reported with v1’s all-abstain result as a finding. No further prompt iterations in Phase 5.
Hold the phase-close factory batch until this is settled.
Report the diagnosis and the v2 diff before the dry run. Do not commit.
