# Phase 4 work order 01: domain-engineer report (summary recorded by orchestrator)

Agent status: BLOCKED-ON. Orchestrator disposition under control rule 11: **FAILED** (sbt check fails).

## Delivered (uncompiled when reported)
New record kinds: MentionTeam (mention-team-v1), AuthorPaper (author-paper-v1), MentionPairCandidate (mention-pair-candidate-v1), MatchCandidate (match-candidate-v1), IdentifierLink (identifier-link-v1), Reject (reject-v1). New enums PairExpansion, MatchEntityType, IdentifierKind, LinkSubjectType, IdentifierDerivation, OversizeBlockPolicy. New normalizers DblpKey, DblpPersonName, Ror, Grid, Ringgold, Issn, Isbn, IdentifierNormalizer. New config section `hadoop` (policy-version hadoop-v1; record-types article, inproceedings; max-block-size 1000 SPLIT; oversize-team-threshold 100; max-pair-expansion-team-size 500; reducers default 4, blocking/features/teams 8; deflate; reject excerpt 512). config-version kept at 1. The agent declares all changes additive.

Files: Records, Enums, Ids, Validation, SchemaVersions, config/ScholarChainConfig, config/ConfigLoader, scholarchain-reference.conf; tests Fixtures, WireContractSuite, SerializationSuite, ConfigLoaderSuite, new HadoopContractSuite; new wire fixtures mention-team.json, author-paper.json, mention-pair-candidate.json.

## Refusals (verbatim, as reported)
1. python3 heredoc edit of SchemaVersions.scala: "Blocked: Executing '//' is denied: it is outside the approved script locations." Agent then made the edit and all later edits with the Edit tool; asks for a ruling (rule 12 lists "switching tools"; limitation 1 recommends the Edit tool).
2. python3 -c known-answer ID computation for MatchCandidate, IdentifierLink, Reject fixtures: "Blocked: Output redirection would modify 'ada' outside the territory of 'domain-engineer'." Not retried; fixtures match-candidate.json, identifier-link.json, reject.json missing.
3. Filtered sbt check pipeline: "Blocked: Output redirection would modify 'x' outside the territory of 'domain-engineer'." Not retried.

## Orchestrator verification
`sbt -batch check`, 2026-11-14 19:45: format and verifyLedger passed; core main compiled; **core Test compile failed with 5 errors**, all in `HadoopContractSuite.scala` lines 174-178: `value normalize is not a member of String` on `DblpKey.normalize(...)` (DblpKey resolves to a String, not the new normalizer object; likely a name clash with an existing value). Tests did not run; marker not updated. Expected additional failure once compiling: WireContractSuite wire-completeness test (three missing fixtures).
