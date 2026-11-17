# Phase 5, work order 05: code review report record (orchestrator)

- **Agent:** `code-reviewer`
- **Status:** `COMPLETE`
- **Verdict:** **APPROVE** for work orders 02 and 03. No critical or major findings.

## Minor findings (owner: domain-engineer; not yet routed, awaiting human)

1. **Dead code.** `ConfigLoader.scala:525-526` keeps a local `unit(...)` helper in `ConfigValidation.errors` that nothing calls any more. The [0, 1] rule now exists in two copies, so the copies could drift. It compiles only because `-Wunused` is off.
2. **Misleading error messages.** Both inputs are still rejected; only the wording is wrong.
   - (a) `llm-max-calls = 99999999999` is reported as "must be a whole number". The real problem is the range.
   - (b) `adjudication-model-id = "CHANGE_ME"` with `llm-max-calls = 0` is reported as "Missing required configuration", but the key is optional in that state. (`ConfigLoader.scala:262-275, 294-297`)
3. **Weak test guard (pre-existing).** `ConfigLoaderSuite.scala:96-99` checks `startsWith("model-id")`, so it would not catch an uncommented `adjudication-model-id` or `embedding-model-id` inside a block. The gap is covered elsewhere for the adjudication ID (`EntityResolutionConfigSuite.scala:150-151`).

## Reviewer risks noted

- `wholeInt` depends on `Config.getString` returning the original literal text. The new tests pin this behavior. Re-check it on any Typesafe Config upgrade.
- **Pre-existing, outside scope:** older integer keys still use the truncating `getInt`, so `config-version = 1.5` loads as 1. This is a possible follow-up for domain-engineer.
- Runtime enforcement of `llm-max-calls` belongs to entity-resolution-engineer, in work order 01 when it is reissued.

## Process note

The reviewer had the Grep tool and used it without refusal. The implementing agents and the orchestrator did not have Grep. This tool-availability discrepancy is carried over for factory-engineer.
