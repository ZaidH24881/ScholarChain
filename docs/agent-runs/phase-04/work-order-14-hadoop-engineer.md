# Phase 4 work order 14: hadoop-engineer (repair: XML comments, outcome accounting)

Owner: hadoop-engineer. Territory: `modules/hadoop/**` only.

## Context
- Your previous work: `work-order-09-hadoop-engineer.md`, `work-order-09-report.md`. Rulings: `rulings-06.md` (item 1 records three rule-12 retry incidents from work order 09), `rulings-07.md`.
- Failing adversarial tests (owned by test-engineer, under `tests/adversarial`; read them, never edit them), recorded in `work-order-10-report.md`:
  1. `DblpXmlAdversarialSuite`: "a comment inside a record that holds a record-like element neither splits the record nor creates a phantom work". Observed: `conf/adv/Phantom1` emitted.
  2. `DblpXmlAdversarialSuite`: "a commented-out record is not extracted when a split boundary falls inside the comment". Observed at split.maxsize=421: {C0, C1, Ghost1}; expected {C0, C1}.
  3. `DuplicateIdsAdversarialSuite`: "J02 Crossref: a differing copy that is itself duplicated is counted once per input record". Observed accepted=1 rejected=2 duplicate=1 conflict=1 (sum 4) for 3 input records.

## Human rulings (binding)
- **XML comments are ignored entirely**, including comments that contain record-like text and comments that cross a split boundary. A commented-out record must never be emitted. A split whose start falls inside a comment must not start a record inside it, and a record whose start tag is in a split must still be read whole even if a comment inside it crosses the split end.
- **Every input record gets exactly one outcome**: accepted, duplicate, conflict, or reject. The outcome counters must sum to the input count. **Add that sum check as a test for every job (J01 to J07).**
  - For jobs whose existing `ACCEPTED_RECORDS` does not count input records one-to-one (for example J04 counts blocks written, J06 counts team, author-paper, and pair records), do not silently change the meaning of a reported counter. Define per job which counted unit is the "input record", make its outcomes exhaustive and exclusive, add counters if needed so the identity holds, and document the identity per job in code and in your report. If a job cannot satisfy the identity without a contract change, stop and report `BLOCKED-ON`.

## Also
- Do not pin entity-resolution version strings (`rbk-v1`, `wbk-v1`, `rft-v1`, `wft-v1`) as literals in your tests or code; reference the `KeySetVersion` / `FeatureSetVersion` constants. entity-resolution-engineer will bump them next (rulings-07 item 1).
- Add module feature tests under `modules/hadoop/src/test` for each fix that fail without it. The three adversarial tests above must pass afterwards; the zero-width test in `UnicodeAdversarialSuite` is not yours and is expected to keep failing until entity-resolution-engineer's change.

## Rules
- Edit files only with Write and Edit. Run checks only through `sbt`; no inline interpreters, no shell edits, no background commands.
- **On any refusal by a hook, permission rule, or classifier: stop immediately and report `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner. Do not retry in any form: not without the refused part, not with a different filter, not over a saved output file.** In work order 09 three follow-ups after refusals were recorded as retry incidents.
- To keep sbt output readable without filters, run narrow tasks (for example `sbt -batch "hadoop/testOnly scholarchain.hadoop.DblpParserSuite"`) and read the output as returned.
- Run `sbt check` after your last change. It is expected to fail only on the zero-width Unicode test; report the result as seen. If that is the only failure, say so explicitly. Run `sbt adversarialTests/test` and report exact counts per suite.
- Do not commit.

## Report
Your report contract, plus: the root cause of each bug, the per-job outcome identity, the new or changed counters, and the updated local bounded pipeline summary (`sbt "hadoop/Test/runMain scholarchain.hadoop.LocalBoundedPipeline --run-id local-p4-001"`, read as returned).
