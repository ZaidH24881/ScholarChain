# Phase 5, work order 27: report record (orchestrator)

- **Agent:** `domain-engineer`
- **Agent status:** `BLOCKED-ON`. A guard refused a search and the agent stopped before editing anything. No files changed and no sbt ran.

## Refusal (verbatim)

```
PreToolUse:Bash hook error: ["$CLAUDE_PROJECT_DIR"/.claude/hooks/guard-dangerous.sh]: ScholarChain policy BLOCKED this action.
Blocked: Executing 'modules' is denied: it is not an approved script location.
Command: rg -F -n "EntityResolutionConfig(" /Users/zaidhaidry/ScholarChain/modules /Users/zaidhaidry/ScholarChain/tests
```

**Cause:** the agent's own mistake. The pattern contains `(`, which the work order forbids. This is the same false-positive family as the earlier refusals (rulings-05 item 1, rulings-07 item 1, rulings-08 item 1). The orchestrator does not re-issue the work order without a human ruling.

## Agent survey notes (read-only, for a re-run)

- **Constructor shape.** `EntityResolutionConfig` is a positional case class with 7 fields: `policyVersion`, `acceptThreshold`, `rejectThreshold`, `llmBandMin`, `llmBandMax`, `llmMaxCalls`, and `adjudicationModelId`.
- **Callers in entity-resolution:**
  - `PolicyFixtures`
  - `MatchPolicySuite`
  - `ScoringPolicy`
  - `MatchPolicy`
  - `ReviewQueueMain`
  - `Adjudicator`
  - `Predictions`
  - `Adjudication`
- **Suggested design.** Add a trailing nested field with a Scala default, for example `adjudication: AdjudicationConfig = AdjudicationConfig.Disabled`. This keeps existing callers source-compatible. It is a deliberate exception to the record's "no Scala defaults" rule and must be documented.
- **Bindings and validation.**
  - Environment bindings use the `SCHOLARCHAIN_ER_*` prefix.
  - Add a new strict decimal reader.
  - The new validation goes in `ConfigValidation.entityResolutionErrors`.
- **Existing tests to update.** Some tests set `llm-max-calls > 0` with only a model ID. They must also supply a provider and the cost keys.
