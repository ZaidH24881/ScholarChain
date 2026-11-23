# Work order 40: code-reviewer, quick review of the ruling F5 diff only

Scope:
- modules/rag/src/main/resources/scholarchain-rag.conf: the llm block. synthesis-max-tokens goes from 1500 to 4096 and planner-max-tokens stays 600, with comments.
- modules/rag/src/test/scala/scholarchain/rag/RuntimeOutputCapSuite.scala: new, 4 tests.

Context:
- docs/agent-runs/phase-14/human-rulings.md, "Ruling F5";
- docs/agent-runs/phase-09/human-gate.md:36-37 and execute-04-analysis.md (the 4096 carry-over, and planner outputs of 125-143 tokens);
- modules/rag RuntimeConfig.scala:206-219 and 395 (load path; 4096 is the validation ceiling);
- Llm.scala:89-122 (thinking disabled), 332-346 (reservation) and 383-389 (max_tokens maps to Incomplete, then OUTPUT_LIMIT_REACHED);
- RuntimeLlmSuite.scala:162.

Owner's evidence:
- `sbt rag/test`: 170/170.
- `rag/scalafmtCheckAll` passes.
- Owner's numbers:
  - timeout fit 10000 + 30000 = 40000 ≤ 45000, unchanged;
  - estimated ≤ 23.3 s at 4096, above the 15 s synchronous deadline, so it takes the typed 504 DEADLINE_EXCEEDED plus job polling (QueryService.scala:243-277; smoke-test.sh:700-713, 12 × 5 s);
  - worst case per query $0.0441, against $0.50 per run and $2.00 per process.

The orchestrator is running the full check.

Questions:
1. Is the packaged default the minimal correct route, given that no env binding exists? Does anything else read the default and change behaviour (BenchmarkMain cost)?
2. Do the tests pin the cap from the real packaged config? Would test 1 fail on 1500? Do they prove thinking is off and that a max_tokens stop still abstains, unretried?
3. Is the spend arithmetic right against the configured prices and caps, and the timeout fit unchanged?
4. Is the 504 degradation path real as cited? Does a 4096-token answer at about 23 s hit the 15 s deadline? Note any risk to the Stage D smoke pass, for example the 75 s poll window against retry time (owner risk 1).
5. Is the change confined to F5?

Return APPROVE or REQUEST_CHANGES with findings (file:line, severity, owner). Be quick.
