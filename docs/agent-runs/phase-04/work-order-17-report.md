# Phase 4 work order 17: domain-engineer report (summary recorded by orchestrator)

STATUS: COMPLETE for narrow tasks (`core/test` 348 passed; `core/scalafmtCheck`, `core/Test/scalafmtCheck` success). Full `sbt check` left to the orchestrator. No refusals. The agent also ran `sbt core/scalafmt core/Test/scalafmt` (layout only), which was not in the listed tasks.

## Record
`WorkTopicLink(schemaVersion, linkId, workId, topicId, score: Option[Double], provenance)`, schema `work-topic-link-v1` (`RecordKind.WorkTopicLink`), strict decoding. Provenance names the source work record; policyVersion required; contentHash optional.
- ID: `wt:` + idHash("scholarchain/work-topic-link/v1", workId, topicId, sourceDataset wire, sourceRecordId). Score and snapshot not hashed.
- Known answer (self-computed through sbt; **needs human cross-check**): `WorkTopicLinkId.derive("doi:10.1234/example.2024", "openalex:T123", OPENALEX, "W123") = wt:91b8010570ca529fd60d29422ec844ac`.
- Validator: schema version, provenance fields, canonical policy version, WorkId, NamespacedId topicId, score finite in [0, 1], linkId format and formula; each with a failing test (WorkTopicLinkSuite, 21 tests). Frozen wire example `modules/core/src/test/resources/wire/work-topic-link.json`.

## Policy-version decision
New `scholarchain.core.PolicyVersion` (Ids.scala): token `<family>-v<n>`; record version `<base>[+<component>...]`, components unique per family, not the base family, ordinal order. `PolicyVersion.compose(base, components)` is order-independent, e.g. `hadoop-v2+rbk-v2+rft-v2+wbk-v2`. The `hadoop.policy-version = "hadoop-v1"` default is kept and documented as the base token. Format enforced only on WorkTopicLink (existing records' frozen fixtures use "hadoop-v1"; a bare token is valid anyway). policyVersion is hashed into MatchCandidateId, so composite versions change candidate IDs in new runs (frozen fixtures unaffected). hadoop-engineer must call `PolicyVersion.compose(hadoopConfig.policyVersion, <ER versions>)` and bump the base when pipeline logic changes.

## Files
Records.scala, SchemaVersions.scala, Ids.scala, Validation.scala, config/ScholarChainConfig.scala (doc), scholarchain-reference.conf (comment); tests Fixtures.scala, WireContractSuite.scala, new WorkTopicLinkSuite.scala, new wire/work-topic-link.json. No existing record, frozen ID, or fixture changed.

## Risks
Other modules not compiled (possible non-exhaustive match on RecordKind); new ID awaits cross-check.
