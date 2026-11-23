# Work order 48: code-reviewer, review the ruling F7 diff

Scope:
- **rag-engineer (work order 46):**
  - modules/rag/src/main/scala/scholarchain/rag/runtime/Prompts.scala: ModelJson `unfenced`, plus named error constants;
  - prompts/runtime/answer-synthesis-v4.md: new;
  - modules/rag/src/main/resources/scholarchain-rag.conf: synthesis prompt set to v4;
  - Synthesis.scala: header comment only;
  - tests: ModelJsonFenceSuite.scala (new, 16 tests), fixture modules/rag/src/test/resources/fixtures/f6-capture-synthesis-v3.json (new), and edits to SynthesisPromptV3Suite, RuntimeStagesSuite and RawCaptureSuite.
- **service-engineer (work order 47, running in parallel):** only the prompt version and hash values in modules/services/src/test/resources/api-examples/*.json.

Context: docs/agent-runs/phase-14/human-rulings.md, "Ruling F7"; f6-capture-summary.txt.

Owner's evidence: `rag/test` 199/199; scalafmtCheckAll passes. The orchestrator runs the full check after work order 47.

Questions:
1. **Parser.** Does `unfenced` accept exactly one surrounding fence (```json or ```, optional whitespace, CRLF) and refuse everything F7 lists: text before or after, two fences, nested fences, unclosed fences, other tags, and a fence with no object? Is any non-JSON content now accepted that was refused before? Is an unfenced reply byte-for-byte unchanged in behaviour? Are the schema, typed-parse, claim-limit and verifier paths untouched?
2. **Prompt v4.** Is it v3 plus only the no-fence instruction and an unfenced schema illustration? Are all other rules, including v3's SEMANTIC_DESCRIPTION rule, identical? Diff it against v3. Is there no ``` anywhere? Does the first heading equal the file name, as the loader requires?
3. **Provenance.** Do PromptSet.versions, the audit and the explain output carry v4 and its hash? Is v3 kept unchanged (hash d1748be8...)?
4. **Tests.** Is the fixture the real captured text (public data, no key)? Would the tests fail if fence tolerance were removed, or widened, for example to accept prose plus a fence? Are the existing malformed-output tests unchanged?
5. **Scope.** Is the planner prompt unchanged? The owner left its fenced example and explains why. Are there consumers of the prompt name beyond the services examples?

Return APPROVE or REQUEST_CHANGES with findings (file:line, severity, owner).
