# Phase 03 — Work order 07 — domain-engineer report (accepted)

STATUS: COMPLETE. Orchestrator verification: `find modules/core/src -type f -newer .claude/.last-test-run` returns nothing (marker mtime 1794473033).

## Changes
- `Enums.scala`: removed `SourceType.SemanticScholar` ("SEMANTIC_SCHOLAR").
- `Ids.scala`: removed the `s2:<40 hex>` work-ID namespace (the regexes, the sourceNative branch, and the validate clause). The precedence is now:
  1. doi
  2. arxiv
  3. dblp or openalex:W

  Crossref, ORCID, and SCHOLARCHAIN records need a DOI.
- New tests:
  - SerializationSuite: decoding SEMANTIC_SCHOLAR fails, both alone and inside a WorkRecord.
  - StableIdSuite: an `s2:` ID is rejected.
  - ValidationSuite: an `s2:` workId gives MalformedId.
- Frozen wire files are unchanged. None contained S2 data, and the `semanticContext` hits are about vector retrieval, which is unrelated.

## Test result
- `sbt -batch check`: EXIT=0. core passed 135, contracts passed 4.
- An earlier run failed only on the scalafmt check. It was fixed with `core/scalafmtAll`, a shell rewrite that is covered by the final check.

## Open question for the human
Removing an enum value and an ID namespace narrows what v1 decoders accept. The agent did not bump the schema versions, because no S2 data was ever produced. Under the strict reading of "a wire-format change needs a schema-version bump", affected records (work-v1 and every record carrying a source type or a work ID) would move to v2. This needs a ruling.
