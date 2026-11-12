# Phase 03 — Work order 12 — domain-engineer report (accepted by the orchestrator's sbt check)

Agent status: BLOCKED-ON. The agent's own `sbt check` after its final scalafmt reformat was refused by guard-dangerous.sh. The refused command was a redirect to the scratchpad plus `grep -E "...|==> X|..."`, and the guard read the quoted `==> X` as a redirect to `x`. This is a false positive. The agent stopped under control rule 12. An earlier run of the main-session stop hook (03:46:41) had failed on scalafmtCheck while the agent was still editing.

## Orchestrator acceptance (control rule 11: the orchestrator runs sbt check itself)
- `sbt -batch check` (03:49–03:50:07): EXIT=0.
  - core: Passed: Total 201, Failed 0. StableIdSuite 21, ValidationSuite 22, StrictDecodingSuite 6, WireContractSuite 103, SerializationSuite 33, ConfigLoaderSuite 16.
  - contracts: Passed: Total 4, Failed 0.
  - markTestRun updated `.claude/.last-test-run`.
- Independent recomputation (Python hashlib) of both known answers, matching the agent's values:
  - work-content/v1 for the Work fixture: `sha256:69095ca41335b3f72ca15509c98c9a2adf01cd833dd9e314e4fc30b65b48b8da`
  - AnswerResponse summary: `sha256:9d0534e7ef5ab50eee1cd16a1ace706019f8f780f190d39fe09969fe1ce08c61`

## Fixes
1. **Researcher-ID grammar.** The form is `sc:r:v<[1-9][0-9]*>:<32 hex>`, with the version compared as text against {"1"}. `v01`, `v0`, `v`, `v-1`, and upper-case hex are malformed. `v2` and `v99999999999` are unsupported. Neither case throws, because there is no `toInt`. CanonicalResearcher treats any `sc:r:` ID as following the formula.
2. **Unknown JSON keys.** The observed uPickle 4.4.3 default ignores unknown keys (probe test). Strictness comes from `@upickle.implicits.allowUnknownKeys(false)` on all 25 case classes in Records.scala, nested helpers included. StrictDecodingSuite covers the top level, nested provenance, and nested AuthorMention. Free-form string maps still accept any key.
3. **WorkRecord content hash, work-content/v1.** The formula is SHA-256 over a length-prefixed encoding of these parts:
   - the domain tag
   - source, sourceRecordId, title
   - opt(year), opt(doi), opt(arxivId)
   - authorCount, then the raw names in position order

   Core recomputes the hash, and a mismatch gives `ContentHashMismatch`.
4. **AnswerResponse.** `contentHash = sha256(summary)` is now required and checked.
5. **Golden files.** New: author-mention, canonical-researcher, authorship-record, publication-team, venue, institution, topic, and graph-node. Every RecordKind now has a golden file, which is enforced by a coverage test. Each file gets 5 tests: exact encoding, decoding, validity, unsupported version, and an extra `"reasoning"` key rejected.

Changed frozen files:
- `work-record.json`: the hash value was corrected.
- `answer-response.json`: contentHash changed from null to the summary hash.

Schemas stay at v1 (rulings-05 item 3). Strict decoding narrows v1 decoding before any data exists.

## Notes
- Records.scala was repaired with an inline python3 substitution after a replace_all removed a space. That shell edit is covered by the passing sbt check.
- Carry-over for the guard false positive: a quoted `==> X` in a grep pattern was read as a redirect. Same class as known limitation 1 and the work order 09/11 refusals. Owner: factory-engineer, with human ratification.
