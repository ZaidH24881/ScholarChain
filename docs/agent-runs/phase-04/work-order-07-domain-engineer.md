# Phase 4 work order 07: domain-engineer (repair after review 03)

Owner: domain-engineer. Paths: `modules/core/**` only.

## Inputs

- Review findings: `docs/agent-runs/phase-04/review-03-report.md`. The reviewer's required codes and paths are reproduced below.
- Rulings: `docs/agent-runs/phase-04/rulings-05.md`.
- Prior work: `work-order-06-domain-engineer.md` and `work-order-06-report.md`.
- Usage reference: `docs/agent-runs/phase-04/human-usage-search.txt`. Do no cross-module usage searching of your own.

## Tasks

1. **Ruling 1.** Tests only; do not change production code. Add failure-case tests to `HadoopContractSuite`:
   - (a) An IdentifierLink with blank `provenance.runId` and blank `provenance.snapshot`, and a `provenance.schemaVersion` that differs from the record's. Expect `MissingProvenanceField` and `SchemaVersionMismatch` at `provenance.*`.
   - (b) For each of MatchCandidate, IdentifierLink, and RejectRecord, one test with a bad `schemaVersion` passed to the validator. These go through the validator, not the decoder.
   - (c) A RejectRecord with `rejectId = "rj:XYZ"`. Expect `Set(MalformedId, Inconsistent)` at `rejectId`.
   - (d) A RejectRecord with `sourceRecordId = Some(" ")`, with its ID and locator recomputed so that blank is the only defect. Expect `BlankField` at `sourceRecordId`.
   - If an expected code turns out wrong, assert what the rule actually produces. State the difference in your report. Do not change the rule.
2. **Ruling 2.** Do not change the IdentifierLink ID formula. Document in the `IdentifierLinkId` scaladoc that same-record observations sharing subject, kind, normalized value, source dataset, source record ID, and derivation are one link by design. Different `rawValue`s, for example two URLs for the same DOI, collapse to one ID. State that the Hadoop job counts the duplicates and keeps the lexicographically smallest `rawValue`. Add a test showing that two such links with different `rawValue` derive the same ID and both validate. The orchestrator has recorded the hadoop-engineer requirement in `carry-over-hadoop-engineer.md`; do not write it yourself.
3. **Ruling 3.** Keep the stricter control-character rejection in `PrefixSupport.trimAll` and `DblpPersonName`. Document it in the scaladoc. Add tests showing these values are rejected: `"03vek6s52\u001F"` (ROR), `"ISSN 0028-0836\u0001"`, and `"\u0001Ada Example"` (DBLP_PERSON). Add a test showing ordinary leading and trailing ASCII and Unicode spaces are still stripped.
4. **Frozen IDs.** No frozen ID should change. If one does, stop and report it.

## Rules

- All checks run inside Scala tests through sbt. Do not use inline python or awk, and do not use shell pipelines (`|`). This rule was breached twice in work order 06; do not repeat it. Redirect sbt output to a file in the scratchpad and read the file with `Read`.
- If a hook, permission rule, or the classifier refuses any call, stop and report `BLOCKED-ON` with the verbatim refusal (control rule 12).
- Run `sbt check` after your last change and paste the result lines. Do not commit.

## Report

Use your role file's report contract. Also include:
- each new test name, mapped to its item;
- any expected code that differed from the reviewer's guess;
- confirmation that no frozen ID changed.
