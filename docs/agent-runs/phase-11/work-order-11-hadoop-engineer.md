# Phase 11, work order 11: CDATA phantom record in the DBLP scanner (repair loop, round 1)

Owner: `hadoop-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `prompt.md` repair loop; `work-order-01-report.md` failure 1.
Territory: `modules/hadoop/**`.

Read first:
- `docs/agent-runs/phase-11/common-rules.md` (binding: one command per Bash call; no pipes, redirects, chains or background runs; `rg -F` with fixed strings only; narrow sbt only).
- `work-order-01-report.md` (failure 1 and the related risk).
- `tests/adversarial/src/test/scala/scholarchain/tests/adversarial/DblpMarkupAdversarialSuite.scala`. This test is owned by test-engineer: read it, do not edit it.
- `modules/hadoop/src/main/scala/scholarchain/hadoop/dblp/DblpRecordScanner.scala`.

## Defect
`DblpRecordScanner` treats `<article ` inside a `<![CDATA[ ... ]]>` section as a record start tag. It creates a phantom work (`journals/adv/Phantom1`) from character data, and the host record is rejected as MALFORMED_XML. Under XML 1.0, CDATA is character data and never markup, which is the same invariant as the existing comment-phantom rule. The failing test is "1. J01: a record written inside a CDATA section never becomes a work of its own".

Also cover the related case the test-engineer named: a `</article>` inside CDATA must not cut the record. Fix the scanner's doc comment that claims the parser rejects end tags that contain white space (the scanner accepts them).

## Required
- Make the scanner skip CDATA sections the same way it skips comments, across split boundaries as well, and with its existing bounds.
- Add a module feature test under `modules/hadoop/src/test/**` that fails without the fix, including the `</article>`-in-CDATA case.
- Do not change the adversarial suite.

## Commands
- `sbt -batch hadoop/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.DblpMarkupAdversarialSuite scholarchain.tests.adversarial.DblpXmlAdversarialSuite"`
- `sbt -batch scalafmtCheckAll`

## Report
Use your role's report contract, with `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
