# Phase 4 work order 20: entity-resolution-engineer report (summary recorded by orchestrator)

STATUS: COMPLETE for narrow tasks (`entityResolution/test` 101 passed; scalafmtCheck Compile and Test success). Full `sbt check` left to the orchestrator. No refusals.

## Changes
- OversizeBlocksSuite: `Key = s"${ResearcherBlocking.KeySetVersion}:sfi:wang|w"` replaces the rbk-v1 literals (old lines 11, 23, 34, 36).
- BlockingKey.scala:4 doc example now `rbk-v2:sfi:smith|j`.
- ResearcherBlockingSuite escape/bound test uses `ResearcherBlocking.KeySetVersion`.
- Kept on purpose: `ContextSelectionDomain` ("scholarchain/er/rbk-v1/context-selection") and its pin; version-history prose in scaladoc; current-version pin tests.
- New tests: NameNormalizerSuite "a homonym number separated from the surname only by a format character is not a homonym": `parse("Wei Wang"+U+200B+"0001")` → homonym None, surname "wang0001", tokens [wei, wang0001], equal to `parse("Wei Wang0001")`; contrast `parse("Wei Wang 0001")` → homonym "0001", surname "wang". ResearcherBlockingSuite: the format-separated name gives `rbk-v2:sfi:wang0001|w`, `rbk-v2:tok:wang0001|wei`, sharing no key with the spaced form.

## Orchestrator check
`grep -rn -e rbk-v1 -e wbk-v1 -e rft-v1 -e wft-v1 modules/entity-resolution/src modules/hadoop/src tests/adversarial/src`: entity-resolution hits are only version-history prose (WorkFeatures.scala:19, ResearcherBlocking.scala:8, WorkBlocking.scala:8, ResearcherFeatures.scala:55) and the deliberate ContextSelectionDomain (ResearcherBlocking.scala:45, 49; ResearcherBlockingSuite.scala:18). Remaining hadoop hits in BlockingAndFeaturesSuite.scala:73, 74, 92, 101, 150, 158, 174 belong to work order 22. tests/adversarial: none.

## Risk
A DBLP name whose homonym number is separated only by a format character loses its homonym and shares no name block with the spaced form (accepted in rulings-10; a recall risk for match-policy review).
