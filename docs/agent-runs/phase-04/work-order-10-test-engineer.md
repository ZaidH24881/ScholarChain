# Phase 4 work order 10: test-engineer (adversarial tests for the Hadoop gate)

Owner: test-engineer. Territory: `tests/**` only. Never edit `modules/**` (including module `src/test`), the build, or anything else.

## Context
- Phase 4 Hadoop work: `docs/agent-runs/phase-04/work-order-09-hadoop-engineer.md` and its report `work-order-09-report.md`. Blocking and features: `work-order-08-report.md`. Rulings: `rulings-06.md`, `carry-over-hadoop-engineer.md`, `prereq-rulings.md`.
- Code under test: `modules/hadoop/src/main/scala/scholarchain/hadoop/**`, `modules/entity-resolution/src/main/**`, `modules/core/src/main/**`. Read them; do not change them.
- Test projects: `tests/adversarial` (sbt project `adversarialTests`) and `tests/integration` (`integrationTests`), defined in `build.sbt` with every module on the Test classpath (main classes only, not module test helpers) and the Hadoop APIs available. build-engineer found LocalJobRunner needs no extra dependency. If a cross-module test project needs a dependency or setting it lacks, stop and report `BLOCKED-ON` with owner `build-engineer`.
- Configuration: load with `ConfigLoader.loadHadoop`, overriding keys (for example `hadoop.teams.oversize-team-threshold`, `hadoop.blocking.max-block-size`, `hadoop.dblp.record-types`) through configuration, not by editing defaults.

## Cases to add
Use the real Mapper and Reducer classes through LocalJobRunner (`mapreduce.framework.name=local`) wherever a job is involved. Pure functions may be tested directly. Fixtures are written by the tests to a fresh temporary directory, never into the repository.
1. **Malformed and adversarial DBLP XML:** unclosed records, truncated file, nested or stray tags, undeclared and declared entities (including character references and DTD-declared entities), an external entity or `DOCTYPE` that tries to load a file or URL (must not be resolved), a billion-laughs style entity expansion (must be bounded or rejected), and records that straddle split boundaries under several small max split sizes (every record exactly once, never split).
2. **Unicode names and titles:** NFC versus NFD, combining marks, confusable look-alike letters, zero-width and no-break characters, right-to-left text, CJK, unpaired surrogates, control characters.
3. **Missing fields:** missing key, title, authors, year; blank `sourceRecordId` (exactly one reject, `REJECTED_RECORDS` +1 though it yields two validation errors).
4. **Duplicate IDs:** identical duplicates and conflicting duplicates across files and splits, plus same-record identifier links arriving in both orders (one link, smallest ordinal `rawValue`, duplicate counter exact).
5. **Very common names:** a block above `max-block-size` with policy `SPLIT`: every sub-block at most the limit, `OVERSIZE_BLOCKS` counted, uncompared pairs counted, deterministic sub-block membership regardless of input order. `TRUNCATE` fails the job.
6. **Giant team:** a work with 500+ authors (for example 520): exact n(n-1)/2 `EMITTED_PAIRS` and pair records, every pair keeps work ID, year, positions and provenance, no duplicate pair, and `OVERSIZE_TEAMS` incremented, with the team still fully expanded.
7. **Determinism:** the same adversarial input run twice gives the same logical output and counters.

## Rules
- Failing tests stay failing. Never weaken an assertion to make it pass. Report each failure with test, observed, expected, and owning agent (likely hadoop-engineer or entity-resolution-engineer).
- If `sbt check` fails only because of your new failing tests, report `STATUS: FAILED` with the failures; do not delete or skip them.
- Edit files only with the Write and Edit tools. Run all checks inside Scala tests through `sbt`, not inline shell scripts or interpreters.
- On any refusal by a hook, permission rule, or classifier: stop that line of work immediately and report `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner (control rule 12). Do not retry the same intent in any other form, including rerunning the command without the part that was refused or filtering its output another way.
- Run `sbt check` after your last change and report the result as you saw it. Do not commit.

## Report
Use your report contract with exact counts, and coverage by requirement for cases 1 to 7.
