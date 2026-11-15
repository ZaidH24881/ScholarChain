# Phase 4 review 03: code-reviewer re-review (scoped to the review 02 fixes)

Reviewer: code-reviewer, fresh context, read-only. Return the verdict to the orchestrator. Do not write files.

## Scope

Review only the fixes made by work order 06 for review 02 findings 1, 2, 3, 4, 5, 7, 9, and 10, and for rulings-04 item 3, the `hadoop` section being required only by `loadHadoop`. Do not re-review the parts of work orders 01 and 04 that review 02 found clean. Report a new defect only if a fix introduced it or the fix touches it.

Out of scope, as deferred carry-overs: finding 6 (policy version on every pipeline record) and finding 8 (`TRUNCATE`).

## Read

- Findings being fixed: `docs/agent-runs/phase-04/review-02-report.md`
- Human rulings: `docs/agent-runs/phase-04/rulings-04.md`
- Work orders: `work-order-05-domain-engineer.md` (tasks) and `work-order-06-domain-engineer.md` (rerun)
- Agent report summary: `work-order-06-report.md`
- Diffs:
  - `review-02-diff.patch`: the tracked-file diff before the fixes, against HEAD
  - `review-03-diff.patch`: the tracked-file diff after the fixes, against HEAD
  - `review-03-diffstat.txt`
  - Compare the two patches, or read the current files directly.
- Untracked files to read directly:
  - `modules/core/src/test/scala/scholarchain/core/HadoopContractSuite.scala`
  - `modules/core/src/test/resources/scholarchain-no-hadoop.conf`
  - `modules/core/src/test/resources/wire/identifier-link.json`
  - `modules/core/src/test/resources/wire/reject.json`
  - the other Phase 4 wire examples
- Test evidence (you have no shell): `docs/agent-runs/phase-04/review-03-evidence-check.txt`. This is the orchestrator's `sbt -batch check` run of 2026-11-15 04:33:27. It exited 0, with core 313 passed and contracts 4 passed.

## Questions

1. **Finding 1.** Does every MatchCandidate, IdentifierLink, and RejectRecord validator rule now have a failing-case test that would fail if the rule were removed? Name any rule still untested.
2. **Finding 2.** Is the excerpt bound enforced by the only RejectRecord validator, with its limit taken from configuration? Are the boundary and code-point tests sound? Does removing the unparameterized `given Validator[RejectRecord]` break any generic path, such as `Validation.validate` callers or wire tests?
3. **Findings 3 and 4.** Are the new `IdentifierLinkId` and `RejectId` formulas collision-free for the scenarios in review 02? Is the `opt(...)` encoding unambiguous? Are these the parts the report lists, in that order? Check against `Ids.scala` and `StableHash.scala`, so the human can recompute `il:81e360198536f6f78622f5aee3568c4c` and `rj:99fe6d640599bcc64eb6dac4dc6e6f09`.
4. **Finding 5.** Is the bytes overload correct, and does the String overload delegate to it with an unchanged result? Do the Phase 3 content hashes still match?
5. **Finding 7.** The upper limits are Scala constants in `HadoopConfig`: 100000, 100000, 10000, and 65536. `CLAUDE.md` says thresholds come from configuration, never hardcoded literals. Judge whether these hardcoded validation bounds, which are not operating values, are acceptable, compared with the existing Phase 3 precedent such as the port range. If they are not, state what must change.
6. **Finding 9.** Do the normalizers accept the real-world forms in rulings-04 and still reject malformed values? Is the DBLP_PERSON `%20`/`%25` join-key escape injective and deterministic? Did any accepted form change the normalized output of a value that Phase 3 or earlier Phase 4 accepted?
7. **Finding 10.** Is `MalformedValue` appended additively, without reordering a ratified enum?
8. **Ruling 3.** Does `ConfigLoader.load` succeed with no `hadoop` section and ignore `SCHOLARCHAIN_HADOOP_*` variables? Does `loadHadoop` require the section? Is removing `ScholarChainConfig.hadoop` a return to the ratified Phase 3 shape, and is the Phase 3 config wire behavior unchanged? Are the tests real, meaning would they fail if `load` required the section again?
9. **Ownership and process.** Do all changes stay inside `modules/core/**`? Is there any unexplained change outside the stated scope?

## Output

Return `APPROVE` or `REQUEST_CHANGES`. List findings under **Blocking (major)** and **Minor**, separately. Give each finding a file:line, the defect, a failure scenario, and the owning agent. For each of findings 1, 2, 3, 4, 5, 7, 9, and 10 and ruling 3, state **resolved** or **not resolved**.
