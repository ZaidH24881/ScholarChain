# Work order 47: service-engineer, update the frozen API examples for the synthesis prompt v4 (ruling F7)

Authority: docs/agent-runs/phase-14/human-rulings.md, "Ruling F7". rag-engineer (work order 46) moved the packaged synthesis prompt from answer-synthesis-v3 to answer-synthesis-v4. ApiExamplesSuite compares the frozen examples with live output built from the packaged rag config, so they must change.

## Tasks (modules/services/src/test/resources/api-examples/ only)
1. Update only these values:
   - explain-response.json: `"synthesisPrompt": "answer-synthesis-v4"` and `"synthesisPromptHash": "sha256:edbf65a12d47a5dd6454d51fc0825ee73c649c58cc76d128e7a4be955d6cd39f"`;
   - query-response-sync.json and job-result-response.json: `"policyVersion": "answer-synthesis-v4"`, in every place it occurs (rag-engineer reports 2 each).

   Verify the hash yourself: `shasum -a 256 prompts/runtime/answer-synthesis-v4.md`. Check the examples for any other field that depends on the prompt and update it the same way. Change no other value.
2. Check whether any API documentation in modules/services, or any test constant there, names answer-synthesis-v3 as the current prompt, and report it. Docs outside modules/services belong to documentation-engineer; report only.
3. Run `sbt -batch "services/testOnly *ApiExamplesSuite"` and then `sbt -batch services/test`, one sbt at a time, with no piping. Report the exact result lines. Report BLOCKED-ON orchestrator for the full check.
4. Do not edit anything else, and do not commit. A refusal ends that line of work.
