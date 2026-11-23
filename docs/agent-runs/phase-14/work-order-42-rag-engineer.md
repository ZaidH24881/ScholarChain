# Work order 42: rag-engineer, diagnose MALFORMED_MODEL_OUTPUT and prepare a bounded local reproduction (ruling F6, item 2)

Authority: docs/agent-runs/phase-14/human-rulings.md, "Ruling F6". Read it; it is binding.

## Facts
- Smoke 2 on the deployed image (commit 76ed36e785f94f276a5e0e201f035d1d429b90bc, synthesis-max-tokens 4096): `query.finished abstention=MALFORMED_MODEL_OUTPUT evidence=7 auditErrors=0`, queryId q:66fa81230a283d3303a9677bd67c6ae0, 06:42:17Z.
- No OUTPUT_LIMIT_REACHED occurred, so this was a complete reply.
- Prompts: `prompts/runtime/answer-synthesis-v3.md` with `prompts/schemas/answer-synthesis-output-v2.json`; planner `runtime/query-planner-v1.md`. Phase 11 ruling 11 introduced v3. Phase 11 R2 says it was never live-tested; Phase 9's live successes used v2. Find and cite these in docs/agent-runs/phase-09 and phase-11.
- The raw model output is not available. Check whether the service's audit record (/tmp audit, lost on stop) or the logs keep any part of it, and say so.

## Tasks
1. **Analyse** the synthesis output parser and validator (Llm.scala, Synthesis.scala, the schema validation, any JSON extraction or repair step), with file:line:
   - Which inputs give MALFORMED_MODEL_OUTPUT, as opposed to other abstention codes?
   - Compare the exact output format the v3 prompt instructs with what the parser accepts: code fences, leading or trailing prose, multiple JSON objects, field names and required fields of answer-synthesis-output-v2.json, enum values, claim and evidence-ID shapes, escaping and unicode, numeric types, and additionalProperties.
   - Also check whether v3's new semantic-claim fields (ruling 11) match the v2 output schema, which is a likely mismatch.
   - Check whether the planner output could be the cause. The code is the same for both calls.
   - Rank the most likely mismatches.
2. **Prepare a LOCAL reproduction** for the human. It runs outside Claude Code; you do not run it.
   - Input: the same question the smoke test sends. Take the exact text from scripts/smoke-test.sh (read only) for researcher "Mengying Zhao".
   - Data: the same baked run and stand-in (target/package-data/run-038f46c4fec96549c8eff2ff2e90d2d7/... or the paths package.sh used), with image-standin config and the deployed rag config.
   - Model: claude-haiku-5-5.
   - Hard bounds: at most 3 LLM calls in total and at most $0.05, enforced by config and flags, not by hope.
   - Output: write the RAW model output of each call (planner and synthesis) and the exact parser or validation error to a local file under ~/scholarchain-runs/phase-14/. Never write it into the repository. The output is public data, but the key must never appear.
   - Key handling: the human reads the Anthropic key with `read -s` into a variable passed only to that one process (for example `ANTHROPIC_API_KEY="$K" <command>`), then unsets it. It is never echoed or logged. Confirm the code path never logs the key.
   - Mechanism: if an existing entry point can do this, such as a rag runMain, the benchmark, or SmokeTestMain with a single-question option, use it and give exact commands. If none can capture the raw output, add the smallest possible dev-only capability in modules/rag, with a feature test. For example: an opt-in raw-output capture to a given local path, off by default, never on in the service. Explain it.
   - Fallback data: if the budget allows, the reproduction should also run synthesis once with answer-synthesis-v2 on the same evidence, still within 3 calls in total, so the human gets the fallback evidence of ruling F6 item 4 from the same run. Explain how v2 is selected (a config override file, not a code change to the default).
   - Give the exact commands in order: sbt invocations (one at a time), config override files (write their content as text for the human to create under ~/scholarchain-runs/phase-14/, not in the repository), the key handling, the expected output files, and the stop conditions.
3. If you add code, add tests (`sbt rag/test` only, one sbt at a time, then scalafmtCheckAll) and report BLOCKED-ON orchestrator for the full check. Do not change the prompts, schemas, parser or default config yet: the fix comes after the captured output (F6 item 3).
4. Do not run the reproduction or any paid call. Do not read any key file or .env. Do not run AWS commands, package.sh or deploy scripts. Use single-pattern `rg -F` and Read. A refusal ends that line of work.
5. Report:
   - STATUS;
   - the ranked mismatch analysis with file:line;
   - what the audit and logs retain;
   - the reproduction commands and bounds;
   - any code added, with tests;
   - the v2-fallback mechanics and trade-off (ruling 11's semantic-claim mitigation).
