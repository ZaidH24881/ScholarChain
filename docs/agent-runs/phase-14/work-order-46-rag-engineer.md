# Work order 46: rag-engineer, accept exactly one surrounding fence and unfence the synthesis prompt (ruling F7)

Authority: docs/agent-runs/phase-14/human-rulings.md, "Ruling F7". Read it; it is binding. The capture summary is docs/agent-runs/phase-14/f6-capture-summary.txt. The capture itself is ~/scholarchain-runs/phase-14/raw-capture/capture.json: public model output, with the key absent (sk-ant count 0). You may read it with `Read`.

## Tasks
1. **Parser** (ModelJson.parse, Prompts.scala:79-85, used by both the planner and synthesis):
   - Accept exactly one surrounding markdown fence. The opening line is ```json or ``` (optionally followed by whitespace), then the content, then a closing ``` line, with optional whitespace or newlines around the whole block.
   - Accept nothing else outside the fence.
   - Still refuse with the same errors, leading to MALFORMED_MODEL_OUTPUT: text before or after the fence, two fences, a nested fence, an unclosed fence, another language tag (decide and state whether to refuse; refusing is the conservative choice), and a fence with no JSON object inside.
   - After unwrapping, the existing `{`...`}` check and all schema and claim checks apply unchanged.
2. **Prompt.**
   - Create a new version, for example `prompts/runtime/answer-synthesis-v4.md` or v3.1, following the repository's prompt-version naming. It is v3 with an explicit instruction: output only the raw JSON object, with no markdown and no code fences.
   - Remove the fenced schema example (answer-synthesis-v3.md:97-122) or render it unfenced, for example as an indented block.
   - Keep the output schema answer-synthesis-output-v2 unchanged.
   - Point the packaged config at the new prompt, and make sure the prompt version reaches provenance and the audit (the prompt ID or hash fields that already exist).
   - Keep v3 in the tree, and do not change the planner prompt unless its template invites fencing. Check it, and say so either way.
   - Check whether any prompt-allowlist, prompt-set validator, or manifest lists prompt files, and update it.
3. **Tests** (modules/rag/src/test):
   - Fixture: copy the captured synthesis raw text, the v3 synthesis call's `raw` text, into a test resource, plus the user text needed for verification if your test needs it. Show that the parser accepts it, and that the full synthesis path validates and verifies it against the same evidence, if your fixtures can supply that evidence; otherwise parse plus schema.
   - Negative tests, each ending in MALFORMED_MODEL_OUTPUT:
     - prose plus a fence;
     - a fence plus trailing prose;
     - two fenced blocks;
     - an unclosed fence;
     - a nested fence;
     - a fence containing no JSON object.
   - The existing malformed-output tests must stay unchanged and passing.
   - A test that the packaged config selects the new prompt and that the prompt text contains no ``` sequence.
   - Run `sbt -batch rag/test` and `sbt -batch rag/scalafmtCheckAll`, one sbt at a time, without piping. Report BLOCKED-ON orchestrator for the full check.
4. **RawCapture.** If RawCapture's diagnosis replays ModelJson.parse, it now uses the new parser too, which is expected; say so.
5. Give the exact optional confirmation run, a second local RawCapture run on the fixed code, which the human has approved:
   - use `sbt -J-Xmx3g -batch`;
   - new capture and audit paths;
   - `--max-calls 2`, with no fallback config (the planner plus one synthesis);
   - the expected ACCEPTED line.
6. Scope: modules/rag/** and prompts/** only. Make no change to services, infra or scripts, run no paid call and no AWS command, and do not commit. Use single-pattern `rg -F` and Read. A refusal ends that line of work.
7. Report:
   - STATUS;
   - the diff summary;
   - the prompt version and where provenance records it;
   - the test names and their results;
   - the confirmation-run commands;
   - any other consumers of the prompt name, such as BenchmarkMain or docs.
