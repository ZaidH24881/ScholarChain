# Phase 4 work order 06: domain-engineer (fresh rerun of work order 05)

Owner: domain-engineer. Paths: `modules/core/**` only.

Work order 05 stopped as `BLOCKED-ON` (`work-order-05-report.md`). Its agent wanted to search for cross-module uses, and the permission classifier refused that search. The human has since run the search personally. The output is in `docs/agent-runs/phase-04/human-usage-search.txt`. This rerun uses that file as its usage reference. **Do no searching of your own for cross-module usage.** That means no shell grep or find, and no Grep or Glob tool calls for this purpose. Use `Read` on the specific files you are changing.

The human search found every use of `HadoopConfig`, `loadHadoop`, `ScholarChainConfig`, `checkExcerpt`, `IdentifierLinkId`, and `RejectId`, and all of them are under `modules/core`. No module outside core, and nothing under `tests/**`, references them. `sbt check` compiles every module and test, so it is the final backstop.

## Tasks

Carry out every task in `docs/agent-runs/phase-04/work-order-05-domain-engineer.md` (tasks 1 to 10, its rules, and its report requirements). The governing rulings are `docs/agent-runs/phase-04/rulings-04.md`, which is the same text as the human's `contract-repair-prompt.md`. The review findings are in `docs/agent-runs/phase-04/review-02-report.md`.

Work order 05's agent proposed the plan below. You may follow it or improve on it:
- **Ruling 3:** remove `hadoop` from `ScholarChainConfig` or make it optional, so the general loader never requires the section. `loadHadoop` becomes the only hadoop entry point. Prove this with a test-only defaults resource that has no `hadoop` section.
- **Finding 10:** add a `MalformedValue` code to `ValidationCode` (an additive enum case).
- **Finding 2:** add `rejectValidator(maxExcerptChars)`, with the limit taken from `HadoopConfig.rejects.maxExcerptChars`.
- **Finding 3:** add `IdentifierLinkId.derive(..., sourceRecordId, derivation)`.
- **Finding 4:** make `RejectId` always hash `inputPath` and the optional offset.
- **Finding 5:** add `StableHash.contentHash(bytes: Array[Byte])`.

## Rules (from work order 05, restated)

- All checks run inside Scala tests through sbt. Do not use inline python or awk. Do not use filtered shell pipelines (`|`).
- If a hook, permission rule, or the classifier refuses any call, stop and report `BLOCKED-ON` with the verbatim refusal (control rule 12).
- Run `sbt check` after the last change and paste the result lines. Do not commit.

## Report

Use your role file's report contract, plus the following:
- The new IdentifierLink ID.
- For every frozen ID or hash that changed: its value and its complete, unabbreviated inputs, in argument order.
- The names of the frozen IDs that did not change.
- What changed for each finding and for ruling 3.
