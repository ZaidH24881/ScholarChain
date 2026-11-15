# Phase 4 work order 05: domain-engineer (repair after review 02)

Owner: domain-engineer. Paths: `modules/core/**` only.

## Inputs

- Review findings: `docs/agent-runs/phase-04/review-02-report.md`. The file and line references are there.
- Human rulings: `docs/agent-runs/phase-04/rulings-04.md`.
- Prior work orders: `work-order-01-domain-engineer.md` and `work-order-04-domain-engineer.md`.
- Prior report: `work-order-04-report.md`.

All work order 01 constraints still apply:
- additive only with respect to ratified Phase 3 contracts
- strict decoding
- provenance
- v1 schemas
- no Hadoop, AWS or HTTP dependencies in core

The Phase 4 additions are uncommitted and unratified, so you may change their ID formulas and fixtures. Keep them at v1.

## Tasks

1. **Finding 1.** Add negative validator tests for MatchCandidate, IdentifierLink and RejectRecord, with one failing case per rule. Cover at least:
   - MatchCandidate: pair ordering, self-pair, blockKeys sorted and distinct, finite features, policyVersion required, candidateId derivation.
   - IdentifierLink: non-normalized value, linkId derivation.
   - RejectRecord: locator vs `provenance.sourceRecordId`, the case with neither source ID nor offset, the reasonCode pattern, requireHash, `excerptTruncated` without an excerpt.
2. **Finding 2.** The RejectRecord validator enforces the excerpt bound. Test the boundary: exactly at the limit, one over, and code-point counting with supplementary characters. The limit's value must come from configuration (`hadoop.rejects.max-excerpt-chars`), not a Scala literal. Choose a design that keeps core config-driven, for example a parameterized validator or check, and explain your choice.
3. **Finding 3 (ruling 1).** Add `provenance.sourceRecordId` and `derivation` to the hashed parts of `IdentifierLinkId`, and update the doc comment. Add a test where two links differ only in source record ID, and one where they differ only in derivation. Each pair must produce two distinct IDs.
4. **Finding 4.** Make `RejectId` distinguish the same source ID rejected in different input files or offsets. For example, always include `inputPath` and, when present, the byte offset. Test it.
5. **Finding 5.** Make the reject `contentHash` contract match what core can compute. Add a bytes overload in `StableHash` for raw input bytes and test it. If you choose not to, correct the doc and state why.
6. **Finding 7.** Add upper bounds to the numeric `hadoop` config keys. Put the bounds in the loader's validation, and add tests that one-over values are rejected.
7. **Finding 9.** Normalizers accept these common real-world forms and still reject truly malformed values:
   - `ISBN 978…` and `ISSN 0028-0836` without a colon
   - ROR without the scheme (`ror.org/0…`)
   - U+00A0 and other Unicode spaces in names
   - DBLP person keys that contain spaces, with a valid joined form

   Add accept and reject tests for each.
8. **Finding 10.** A reasonCode that fails the pattern gets the correct error code. Test it.
9. **Ruling 3.** The `hadoop` section is required only when the hadoop module loads configuration (`loadHadoop` or equivalent). The general loader that services and rag use must load successfully without a `hadoop` section, and without `SCHOLARCHAIN_HADOOP_*` variables. Add tests:
   - the general loader succeeds when the hadoop section is absent
   - the hadoop loader fails when it is absent
   - a malformed `SCHOLARCHAIN_HADOOP_*` variable does not break the general loader, or, if you judge otherwise, state why
10. **Frozen IDs.** Recompute every frozen ID that changes with the project's own ID functions inside a Scala test run through sbt, as in work order 04, and refreeze the wire examples. Keep the known-answer tests.

## Rules

- All checks run inside Scala tests through sbt. Do not run inline shell or interpreter computations: no python, no awk, no filtered pipelines.
- If a hook or permission refuses any call, stop and report `BLOCKED-ON` with the verbatim refusal (control rule 12).
- Run `sbt check` after the last change and paste the result lines. Do not commit.

## Report

Your role file's report contract, plus:
- The new IdentifierLink ID.
- For **every** frozen ID or hash that changed: its value and its **complete, unabbreviated** inputs, in argument order, so the human can recompute it from the `StableHash` recipe. List frozen IDs that did not change by name.
- What changed for each finding and for ruling 3.
