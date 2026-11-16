# Phase 4 work order 20: entity-resolution-engineer (version literals, homonym test)

Owner: entity-resolution-engineer. Territory: `modules/entity-resolution/**`. Follow `work-order-17-route.md` for every tool call.

## Rulings (rulings-10 items 5 and 6)
1. Replace old version literals in tests and docs: `OversizeBlocksSuite.scala:11, 23, 34, 36` and the `BlockingKey.scala:4` doc example (review 12, minor 10). Tests reference the `KeySetVersion` / `FeatureSetVersion` constants; docs use the current version. Search the whole module for any other `rbk-v1`, `wbk-v1`, `rft-v1`, `wft-v1` and fix them too, except `ResearcherBlocking.ContextSelectionDomain`, which keeps its `rbk-v1` label by design (documented in work order 15).
2. The homonym formatting-character change is accepted; add a test (review 12, focus 3): a name whose surname and DBLP homonym number are separated only by a format character, for example `"Wei Wang​0001"`, pinning the actual behavior, plus the same with a real space for contrast. Write escapes, never literal invisible characters.

## Verification
Narrow sbt tasks only: `sbt -batch entityResolution/test`, `sbt -batch entityResolution/scalafmtCheck entityResolution/Test/scalafmtCheck`.

## Report
Your report contract, plus every literal replaced and the observed folding for the new test inputs.
