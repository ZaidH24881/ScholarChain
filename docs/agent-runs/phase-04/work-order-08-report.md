# Phase 4 work order 08: entity-resolution-engineer report (summary recorded by orchestrator)

STATUS: COMPLETE (accepted after control rule 11 check).

## Orchestrator verification (control rule 11)
- `.claude/.last-test-run`: `2026-11-15T23:41:32.139936Z sbt check: tests passed`.
- `find modules build.sbt project tests prompts .scalafmt.conf -newer .claude/.last-test-run` (Scala/sbt/Java files, excluding target/): no output. The marker covers every changed file.

## Files created (modules/entity-resolution only)
main: TextFold, NameNormalizer, BlockingKey, Similarity, ResearcherBlocking, WorkBlocking, ResearcherFeatures, WorkFeatures, OversizeBlocks (package `scholarchain.entityresolution`).
test: ErFixtures, TextFoldSuite, NameNormalizerSuite, ResearcherBlockingSuite, WorkBlockingSuite, SimilaritySuite, ResearcherFeaturesSuite, WorkFeaturesSuite, OversizeBlocksSuite.

## Results reported by the agent
- `entityResolution/test`: 85 passed, 0 failed.
- `sbt check`: success; 85 (entity resolution) + 322 (core) + 4 (cross-module) passed; verifyLedger "44 dependency declarations pinned; ledger mirrors consistent; resolved scala-library 2.13.16 (ceiling 2.13.16)".

## Public API (package scholarchain.entityresolution)
- `TextFold.fold(s)`, `TextFold.tokens(s)`; `NameNormalizer.parse(raw): ParsedName` (`tokens`, `givenTokens`, `surname`, `homonym`, `initials`, `firstInitial`, `surnameInitialKey`, `ParsedName.Empty`).
- `ResearcherBlocking.keys(mention)`, `ResearcherBlocking.keys(mention, coauthors)`, `ResearcherBlocking.keysByMention(work): Map[mentionId, Vector[String]]`, `nameOf`, `nameKeys`. `KeySetVersion = "rbk-v1"`. Families: sfi, sin, tok, xid, aff, coa. Source dataset deliberately not in keys.
- `WorkBlocking.keys(work)`, `significantTokens`, `titleTokensOf`. `KeySetVersion = "wbk-v1"`. Families: tpy, tpv, tlt, xid (at most 5 keys per work).
- `BlockingKey(keySetVersion, family, value)`, `render` (`<version>:<family>:<value>`), `of`, `parse`, `escape`, `canonical(keys)` (sorted, distinct, as `MatchCandidate.blockKeys` requires).
- `MentionContext(mention, coauthorNames, year, venueId)`, `MentionContext.fromWork`, `allFromWork`; `ResearcherFeatures.compute(a, b)`, `FeatureSetVersion = "rft-v1"`, 24 `Names`.
- `WorkFeatures.compute(a, b)`, `FeatureSetVersion = "wft-v1"`, 18 `Names`. All features symmetric.
- `OversizeBlocks.partition[A](blockKey, members, memberId, maxBlockSize, policy): Either[BlockingError, BlockPartition[A]]`; `BlockPartition(blocks, oversize, memberCount, comparedPairCount, uncomparedPairCount)`; `SubBlock(key, parentKey, index, count, members)` keyed `<key>#i/k`; `validate(maxBlockSize, policy)` for job setup; `supports(policy)`; `subBlockKey`. `BlockingError` codes: INVALID_MAX_BLOCK_SIZE, DUPLICATE_MEMBER_ID, MISSING_MEMBER_ID, UNSUPPORTED_OVERSIZE_POLICY.
- SPLIT: members sorted by ID, ceil(n/max) balanced contiguous sub-blocks; `uncomparedPairCount` reports pairs lost across sub-blocks. TRUNCATE: not implemented; always `UnsupportedPolicy` (deferred to match-policy review, rulings-04 item 4).
- Fixed definition constants (version-bound, test-pinned, not configuration): MaxInitials 4, MaxContextKeysPerFamily 8 (smallest StableHash kept), TitlePrefixTokens 3, LongestTitleTokens 2, BlockingKey.MaxValueCodePoints 256, WorkFeatures.MaxTitleCodePoints 512.

## Evaluation
Not applicable (no gold set; scoring and thresholds out of scope).

## Refusals (verbatim)
- Command 6 (grep with the word TRUNCATE in the pattern): "ScholarChain policy BLOCKED this action. Blocked: truncate modifies files outside the ownership fence." The agent then read the files with the Read tool.
- Command 29 (`sed -i` on its own ErFixtures.scala): "ScholarChain policy BLOCKED this action. Blocked: sed -i edits files outside the ownership fence. ... Use the Edit tool so ownership is checked." The agent then edited with the Edit tool, as the refusal directs.

## Orchestrator notes for the human
- Both post-refusal steps used the designated tool for the action (control rule 12 says this is not a workaround); the second was named by the refusal itself. Flagged for the human's ruling in case either is judged a retry.
- Commands 15 and 26 edited NameNormalizer.scala through inline `python3` heredocs. They were not refused, but they bypass the stop hook's edit recording (limitation 2). The later passing `sbt check` covers them.
- Risks reported: SPLIT loses cross-sub-block comparisons (exposed as a count); constants are version-bound rather than configurable; the written-form surname rule may misparse family-name-first names.
