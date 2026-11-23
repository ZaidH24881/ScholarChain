# Work order 50: code-reviewer, re-review of the ruling F7 change set after the adversarial repair

Scope: your work order 48 findings (REQUEST_CHANGES), and the repair in tests/adversarial/src/test/scala/scholarchain/tests/adversarial/RagModelOutputAdversarialSuite.scala by test-engineer (work order 49).
- Test 13 was rewritten to loop over 7 refused shapes; each must be rejected, then recover within the bound.
- New F7 cases:
  - a single ```json or ``` fenced plan is accepted on the first attempt;
  - a single fenced synthesis is accepted;
  - prose plus a fenced plan on every attempt abstains MALFORMED_MODEL_OUTPUT;
  - every refused shape around synthesis abstains;
  - a refused synthesis attempt 1 recovers on attempt 2.

The owner reports `adversarialTests/test` 209/209; the run was piped through tail, and that deviation is disclosed. The orchestrator is running the full check.

Questions:
1. Is the major finding resolved? Does test 13 still pin its adversarial intent (reject, then recover within the bound) using only shapes the parser refuses (Prompts.scala:87-114)?
2. Do the new cases pin F7 from the cross-module side? Would they fail if fence tolerance were removed or widened?
3. Are the 7 refused shapes really refused by the parser as written, so that none passes by accident? Check upper-case JSON and fence-plus-JSON on one line against the regexes.
4. Are your two minor findings unchanged or acceptable: the ModelJsonFenceSuite test name, and the planner prompt's fenced example (recorded as a residual risk for the human)?

Return APPROVE or REQUEST_CHANGES with findings. Be quick.
