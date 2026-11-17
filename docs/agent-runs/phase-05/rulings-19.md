# Phase 5 rulings 19 (human, after work order 40; recorded by orchestrator)

1. **Option A, with constraints.**
   - `entity-resolution-engineer` reads three things: `er-adj-prompt-v1`, the evidence actually sent to the model, and a sample of cached replies. From these it diagnoses why the model abstains.
   - It then proposes `er-adj-prompt-v2`, with tests and no API calls.
   - Any assessment of prompt changes uses calibration-split pairs only. Test-split labels must not inform the prompt.
   - Keep the untrusted-data protections and the strict schema. Abstention must remain possible.
2. **One iteration only.**
   - After v2, the sequence is:
     1. a dry run;
     2. the human's security review;
     3. one run that the human executes, with the same settings and a new output directory.
   - Whatever v2 produces is scored once on the test split.
   - That score is reported together with v1's all-abstain result, as a finding.
   - No further prompt iterations in Phase 5.
3. **Hold the factory batch.** The phase-close `factory-engineer` batch is held until this is settled.
4. **Report before the dry run.** Report the diagnosis and the v2 diff before the dry run. Do not commit.
