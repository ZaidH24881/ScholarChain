# Work order 05 report: domain-engineer (final report round 1, saved by the orchestrator)

STATUS: BLOCKED-ON (orchestrator, full check). Orchestrator verification: FAILED the format check (see the end); routed back.

FILES CREATED: `modules/core/src/main/scala/scholarchain/core/config/ServingConfig.scala` (`enum ServingBackend` image-standin | aws, `ImageStandinConfig(dataRoot, auditRoot)`, `ServingConfig(backend, imageStandin, promptsDir)`, `ServingConfigValidation`); `modules/core/src/test/scala/scholarchain/core/config/ServingConfigSuite.scala` (15 tests).
FILES MODIFIED: `ConfigLoader.scala` (4 `EnvBindings`, `ServingKeys`, `loadServing(env)` and `loadServing(env, defaultsResource)`, `loadRuntime` also validates serving; return type unchanged); `scholarchain-reference.conf` (`services.runtime { ... }` defaults and a header note).

Keys: `services.runtime.serving-backend` / `SCHOLARCHAIN_SERVING_BACKEND` / `image-standin`; `services.runtime.image-standin.data-root` / `SCHOLARCHAIN_DATA_ROOT` / `/opt/scholarchain/data`; `services.runtime.image-standin.audit-root` / `SCHOLARCHAIN_AUDIT_ROOT` / `/tmp/scholarchain/audit`; `services.runtime.prompts-dir` / `SCHOLARCHAIN_PROMPTS_DIR` / `prompts` (local). Rules: backend only image-standin or aws; env paths absolute; data and audit roots absolute, not `/`, normalized; audit root not equal to, inside, or above the data root. API: `ConfigLoader.loadServing(env): Either[Vector[ConfigError], ServingConfig]`.

TEST RESULTS: `sbt -batch core/test` passed 638/638 (second run, after fixing its own test expectation). config-version stays 1.

D11: `SCHOLARCHAIN_SYNTHESIS_MODEL_ID` already maps to `models.synthesis-model-id` (ConfigLoader.scala:70), loaded by services (Main.scala:138), set by Terraform (main.tf:237). rag's `scholarchain-rag.runtime.llm.model-id` defaults to `claude-haiku-5-5` (scholarchain-rag.conf:187) and rag's loader never reads env (rag RuntimeConfig.scala:161-174), so `runtimeConfig.core.models.synthesisModelId` must be passed into rag's `LlmSettings.modelId` (services composition or a rag override parameter). `effectiveModelId` prefers `bedrock.modelId` when provider = bedrock (rag RuntimeConfig.scala:66-68).
Image: needs `SCHOLARCHAIN_PROMPTS_DIR=/opt/scholarchain/prompts` (Dockerfile ENV or task-definition env).

Refusal (command 15): `rg -n` with `\(` over `modules`: "Blocked: Executing 'modules' is denied: it is not an approved script location." Not retried; design avoids changing existing record shapes. See refusals.md row 5.

## Orchestrator verification (2026-11-21 22:56)
`sbt -batch core/scalafmtCheckAll`: FAILED. Unformatted: `ServingConfigSuite.scala`, `ConfigLoader.scala`, `ServingConfig.scala` (the format-scala PostToolUse hook did not format them). Routed back to domain-engineer (round 2).

## Round 2 (domain-engineer, 2026-11-21 22:56-22:57)
Only `sbt -batch core/scalafmtAll` touched the three files; no other change. `sbt -batch core/scalafmtAll` exit 0 (reformatted 3); `sbt -batch core/scalafmtCheckAll` exit 0; `sbt -batch core/test` exit 0, Passed: Total 638, Failed 0. STATUS: BLOCKED-ON orchestrator (full check). Agent note: the format-scala PostToolUse hook did not format Write/Edit files in round 1 (control-plane gap for factory-engineer).
