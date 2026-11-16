# Phase 4 work order 15: entity-resolution-engineer report (summary recorded by orchestrator)

Agent status: COMPLETE for the narrow tasks; full `sbt check` left to the orchestrator (rulings-09, harness 180 s limit). No refusals. Grep and Glob were unavailable to the agent.

## Change
- `TextFold` removes every code point with `Character.getType == FORMAT` (Unicode Cf) without leaving a space, after NFKD and case folding. An exhaustive test checks every Cf code point 0..U+10FFFF (Temurin 17.0.21 tables). Named and individually tested: U+00AD, U+061C, U+180E, U+200B–U+200F, U+202A–U+202E, U+2060–U+2064, U+2066–U+2069, U+206A–U+206F, U+FEFF, U+FFF9–U+FFFB, U+110BD, U+1D173, U+E0001, U+E0020–U+E007F. Cc, unpaired surrogates, Zs/Zl/Zp and punctuation still separate; hyphens and apostrophes still join.
- Unrequested addition: `NameNormalizer.parse` removes Cf from the raw name before homonym detection (a trailing LRM previously lost "0001").
- Versions: rbk-v1 → rbk-v2, wbk-v1 → wbk-v2, rft-v1 → rft-v2, wft-v1 → wft-v2. `ResearcherBlocking.ContextSelectionDomain` deliberately keeps "scholarchain/er/rbk-v1/context-selection" (hash domain unchanged by the rule; pinned and documented); flagged for code review.
- Files: TextFold, NameNormalizer, ResearcherBlocking, WorkBlocking, ResearcherFeatures, WorkFeatures, and their suites (modules/entity-resolution only).

## Results reported by the agent
- `entityResolution/test`: 99 passed, 0 failed (85 + 14 new). scalafmtCheck (Compile and Test): success.
- `UnicodeAdversarialSuite` (JUnit XML, 20:34:46): 12 tests, 2 failures. The target zero-width test passes. Both failures pin `rbk-v1` (lines 154 and 225), owner test-engineer.
- Not checked: other old-version pins in modules/hadoop or tests (no search tool available).

## Risks
- A name separated only by an invisible character now merges ("Wei"+U+200B+"Wang" → "weiwang"), per the ruling.
- `\uXXXX` typed into Edit input was written as literal invisible characters; the agent replaced them with code-point helpers. Code review should confirm none remain.
- Cf membership depends on the JDK's Unicode tables (EMR Corretto 17 vs local Temurin 17 expected to match).

## Routing
Version pins in tests/** → test-engineer (work order 16). Any in modules/hadoop → hadoop-engineer, found by the orchestrator's full check.
