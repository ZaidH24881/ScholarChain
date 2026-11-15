# Phase 4 work order 04: domain-engineer report (summary recorded by orchestrator)

Agent status: COMPLETE. Orchestrator disposition under control rule 11: **accepted**. `.claude/.last-test-run` (2026-11-14 21:13:24) is newer than every file under modules, build.sbt, project, tests, prompts, and .scalafmt.conf (find -newer returned none).

## Computed IDs (project ID functions, inside sbt tests; awaiting human cross-check)
- MatchCandidate: `mc:0ed96c449635e841102a9c1823ea4370`
- IdentifierLink: `il:40685c70f7bbec1462739fa078193852`
- Reject: `rj:5c7803fdb5faba58f8272572f7a7f87f`
- Also frozen: OpenAlex mention `am:9cf5ee7a073a6fd039586e4c5d889a42` (`AuthorMentionId.derive(OPENALEX, "W123", 0)`); reject raw hash `sha256:5b2ef27056ac0e0926e55d285fed3b2b2520ce5551123f71c2b212b5c33640fb`.

Derivation inputs:
- MatchCandidateId.derive(AUTHOR_MENTION, am:c8ab..., am:9cf5..., "features-v1", "hadoop-v1")
- IdentifierLinkId.derive(WORK, "doi:10.1234/example.2024", DOI, "10.1234/example.2024", DBLP)
- RejectId.derive("J01-DblpExtractJob", DBLP, "2026-11-01", "run-d4b6708729fed006cdaf7665682d2c8f", "s3://example-raw/dblp/snapshot_date=2026-11-01/dblp.xml.gz@1048576", "MALFORMED_XML")

## Changes
- Compile fix: `Fixtures.DblpKey` string shadowed the normalizer; the test now uses `scholarchain.core.DblpKey`. One assertion was added and none were weakened.
- New fixtures: match-candidate.json, identifier-link.json, reject.json. Known-answer tests are in HadoopContractSuite.
- Ruling 4: `PairExpansion.SKIPPED_OVERSIZE` removed (now FULL, NOT_APPLICABLE). Every team of 2 or more must be FULL with n(n-1)/2 pairs. `hadoop.teams.max-pair-expansion-team-size`, its env var, and its default are removed. A config that still sets the key is rejected. `TeamConfig(oversizeTeamThreshold)` default 100 is reporting only. Feature tests cover the enum, team sizes 2/3/101/501/600, and the config key's absence.
- No schema version changes. config-version stays 1.

## sbt check (as reported by agent)
Passed: Total 275, Failed 0, Errors 0. markTestRun updated marker. [success] 2026-11-14 21:13:24.

## Refusals
None reported.

## Next gate
Code review (code-reviewer); human cross-check of the computed IDs.
