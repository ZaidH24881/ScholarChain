# Work order 49: test-engineer, update adversarial test 13 for ruling F7

Authority: docs/agent-runs/phase-14/human-rulings.md, "Ruling F7", point 1: the planner and synthesis parser now accept exactly one surrounding markdown fence, and nothing else. Code-reviewer finding (work order 48, major): tests/adversarial/src/test/scala/scholarchain/tests/adversarial/RagModelOutputAdversarialSuite.scala:44-51, test "13. planner: a fenced reply is rejected, then a valid plan recovers within the bound", now contradicts F7. A single ```json fence around AdaPlan is accepted on the first attempt, so the asserted stages `planner, planner, synthesis` become `planner, synthesis`. That fails `sbt check`.

## Tasks (tests/** only)
1. Rewrite test 13 so it keeps its adversarial intent: a malformed planner reply is rejected, then a valid plan recovers within the bound. Use a shape F7 still refuses, for example prose before a fenced plan, two fenced blocks, or an unclosed fence. The parser is modules/rag/src/main/scala/scholarchain/rag/runtime/Prompts.scala:87-114 (read only). Keep the bound and stage assertions.
2. Add an adversarial case that a single ```json-fenced plan is accepted on the first attempt, so the new F7 tolerance is pinned from the cross-module side. Also add a case that prose plus a fence still abstains MALFORMED_MODEL_OUTPUT after the bound, if the suite does not already cover it.
3. Search tests/** for any other test that sends a fenced model reply and expects rejection. Use single-pattern `rg -F` with "```" or `Read`. Update each in the same way and list them.
4. Make sure no other sbt is running (`pgrep -fl sbt-launch` must print nothing). Then run `sbt -batch adversarialTests/test`, unpiped, and report the exact result lines and counts. Report BLOCKED-ON orchestrator for the full check.
5. Do not edit production code or module-owned src/test. Do not commit. A refusal ends that line of work.
