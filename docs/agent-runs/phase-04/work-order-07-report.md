# Phase 4 work order 07: domain-engineer report (summary recorded by orchestrator)

Agent status: **BLOCKED-ON** (hook refusal). The agent's edits were complete when it stopped. Orchestrator disposition: verified under control rule 11 with the orchestrator's own `sbt check`, then routed to re-review.

## Refusal (verbatim, excerpt)
`Blocked: Output redirection would modify 'x' outside the territory of 'domain-engineer'.`
The refused command: `grep -n "ruling\|Passed\|Failed\|error\|==> X" <scratchpad>/wo07-suite.txt`.
This is the accepted false positive `==> X` (known limitation 1). The agent admits it should have used `Read`, as the work order said. It did not retry.

## Orchestrator verification
- Orchestrator `sbt -batch check` on 2026-11-15 exited 0, with core 322 passed (HadoopContractSuite 71, previously 62, so 9 new tests) and contracts 4 passed. The marker was updated. Output: `review-04-evidence-check.txt`.
- The orchestrator did not read the agent's refused scratch file.
- Files changed since review 03: `Ids.scala` (scaladoc only, per the agent) and `HadoopContractSuite.scala`. No fixture or wire file changed. Diff: `review-04-diff.patch`.

## Changes
- Ruling 1: tests 1a (IdentifierLink provenance), 1b ×3 (schemaVersion through the validator for MatchCandidate, IdentifierLink, RejectRecord), 1c (`rj:XYZ` gives MalformedId and Inconsistent), and 1d (blank sourceRecordId).
  - **Deviation in 1d:** "Blank is the only defect" is impossible, because the locator must equal `provenance.sourceRecordId`. The test therefore asserts `{(sourceRecordId, BlankField), (provenance.sourceRecordId, MissingProvenanceField)}`. The rule is unchanged.
- Ruling 2: `IdentifierLinkId` scaladoc documents the same-record collapse and the Hadoop counter with the smallest rawValue. A test checks that two links differing only in rawValue get the same ID and both validate.
- Ruling 3: scaladoc on `trimAll` and `DblpPersonName`. Tests check that the control-character values are rejected and that ASCII and Unicode end spaces are still stripped.
- Frozen IDs: none changed. No production code changed.
