# Work order 39: rag-engineer, synthesis output cap 4096 for dev (ruling F5, items 1-3)

Authority: docs/agent-runs/phase-14/human-rulings.md, "Ruling F5". Read it; it is binding.

## Facts
- Stage D query: HTTP 200, ABSTAINED, abstention.code OUTPUT_LIMIT_REACHED (stop reason max_tokens), 7 evidence items, latency 8522 ms, auditErrors 0.
- Config today: modules/rag/src/main/resources/scholarchain-rag.conf sets planner-max-tokens 600 and synthesis-max-tokens 1500 (lines 204-205), with a context token-budget of 6000 (line 145).
- Phase 9 run 4 needed synthesis-max-tokens 4096; a "4096 default" carry-forward exists. Find it in docs/agent-runs/phase-09/ and later carry-forward files and cite it.
- The serving image bakes the packaged rag config. The task definition currently sets no rag override env (Terraform main.tf:211-252, infra-owned).

## Tasks
1. **Make the dev synthesis output cap 4096 by the minimal correct route.** Choose between:
   - (a) the packaged default in scholarchain-rag.conf, which you own;
   - (b) an env-bound override set in the task definition, which needs infra-engineer.

   Justify the choice: what else reads the default (eval harness, gold runs, cost estimates); whether an env binding already exists; and that a code change keeps the image and config truthful. If (b), name the exact env var and value for infra-engineer and do not edit infra.

   Check the planner cap (600) for the same risk: the planner's output size for the gold questions, and any Phase 9 evidence. Change it only with evidence, and say which.

   Thinking stays disabled for synthesis. Confirm where that is set and that it is unchanged.
2. **Timeout and spend budget**, with numbers and file:line for each:
   - The LLM request timeout (`runtime.llm.request-timeout-ms` 30000), plus retrieval, plus storage call timeouts, must fit the server and workflow bounds of "ruling 10". Find that ruling and its fit check, which includes Main.scala:313-319, the `15000 x 3 = 45000` bound. Show the sum with 4096 output tokens, and the expected haiku generation time for 4096 tokens if the repository records a tokens-per-second figure; otherwise say it is unmeasured.
   - A sync query that runs past API Gateway's 30 s HTTP-integration limit must degrade to the documented 504 DEADLINE_EXCEEDED, then job-result polling. Cite where that is documented and implemented (service side and smoke-test.sh), and confirm smoke-test.sh handles it. modules/services is read-only for you: if something there is wrong, report it for service-engineer.
   - Recompute the per-query spend-cap check (process spend cap, Main.scala:251, and the per-query cap in config) with 4096 synthesis tokens plus the planner and verification calls, at the configured prices. State whether 4096 fits the cap unchanged. Do not raise the cap.
   - If the budget needs a change, propose it with numbers. Do not make changes outside modules/rag or prompts.
3. **Tests in modules/rag/src/test:**
   - a unit test pinning the dev synthesis cap at 4096 (from the loaded packaged config);
   - a test that a synthesis response with stop reason max_tokens still abstains with OUTPUT_LIMIT_REACHED, so the safety is unchanged. If such a test already exists, cite it and make sure it still passes.

   Run `sbt rag/test` only, one sbt at a time, then `sbt rag/scalafmtCheckAll`. The orchestrator runs the full `sbt check`, so report BLOCKED-ON orchestrator for it.
4. Do not touch infra, scripts, services or the Dockerfile. Do not run package.sh or any AWS command, and do not commit. Use single-pattern `rg -F` and Read. A refusal ends that line of work.
5. Report:
   - STATUS;
   - the route chosen and why;
   - the diff;
   - the planner decision;
   - the timeout and spend numbers;
   - the 504 path citations;
   - test names and results;
   - anything for infra-engineer or service-engineer.
