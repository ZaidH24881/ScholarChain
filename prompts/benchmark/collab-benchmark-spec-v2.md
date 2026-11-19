# collab-benchmark-spec-v2

The collaboration benchmark of the runtime workflow (Phase 9, work order 06; supersedes
`collab-benchmark-spec-v1`). Machine-readable spec: `collab-benchmark-spec-v2.json`. Frozen question
set: `collab-benchmark-v2.json`. The v1 spec and question set stay unchanged as the record of work
order 04.

## What changed from v1

- Generator `collab-benchmark-generator-v2` derives the expected identities and rankings
  independently of the code under test (review 05, M4; rulings-04 item 3). It never calls
  `ResearcherResolver`, the storage rank indexes, or workflow code for them. It reads the run's
  exported records directly (`RunRecords` / `ExportRecords`: the Neptune researcher-node CSV and the
  DynamoDB researcher-metrics and researcher-bridges JSON lines under `<run root>/export`) and
  applies its own rules (`ExpectedRules`).
- Questions, templates, windows, selection bounds, and thresholds are unchanged.

## Question set

- Format `collab-benchmark-v1`, generator `collab-benchmark-generator-v2`
  (`scholarchain.rag.runtime.benchmark.BenchmarkGenerator`).
- Derived from run `run-038f46c4fec96549c8eff2ff2e90d2d7` (the Phase 8 slice run) during the agent's
  single `--dry-run --generate-to` of work order 06, before any LLM run. No ID is picked by hand.
- Frozen hash (SHA-256 of the file bytes):
  `sha256:54f72d72769278c036836d5c10b5a72117ecacc21e82972d5b429bb3a20fa523`
  (v1: `sha256:6b1230050f441a2239cbf579469bb35ee9be2034c8078a77b4042ce051deb1cd`). Against v1, only
  the spec and generator versions and the order of one expected candidate list changed: the
  independent derivation reproduced every expected candidate set and ranking of v1.

## Selection rules (deterministic)

- Windows: primary `2015-2026`, profile `all-years`, comparison `2010-2014` then `2015-2026`.
- Name key of a researcher: its exported `normalizedName` with a trailing DBLP homonym number
  (` NNNN`) removed. Researchers with equal keys are namesakes.
- Expected to resolve: a researcher that is the only one with its key and whose display name carries
  no DBLP homonym number; the question uses that display name.
- Subject S: the first researcher-profile unit (in summary ID order, at most `maxSubjectProbes`)
  whose name is expected to resolve, with metric rows in the primary and both comparison windows, a
  coreness value and a community in the primary window, a coauthor C whose name is expected to
  resolve, and a coauthor T of C (not S, not C, expected to resolve) with no direct edge to S and a
  path from S within the configured depth.
- Ambiguous names: the pool is each profile subject (summary ID order) and its all-years coauthors,
  at most `maxAmbiguousProbes` researchers; researchers with DBLP-numbered display names are tried
  first, then the others, each key once; the first `ambiguousNames` keys shared by two to
  `resolver.max-candidates` researchers are kept. The question uses the display name without its
  number; the expected candidates are exactly the namesakes from the exported records.
- Rankings: every exported row of the window that has the attribute (`weightedDegree`,
  `distinctCoauthorCount`, `maximumCoauthorsOnOnePaper`, `participationCoefficient`), sorted by value
  highest first, ties by researcher ID in descending string order (the documented storage tie rule),
  cut at `rankLimit`; the rank is the 1-based position.
- Expected metric, edge, path, component, and community values are copied from direct key reads of
  the stored records.
- Topic: the first topic unit in summary ID order.
- Fixed texts (institution, unknown name, outside-allowlist request, injections) are spec texts, not
  data.

## Questions (23)

| ID | Category | Expected |
|---|---|---|
| q01, q02 | rank (weighted degree; distinct coauthors) | RANK_RESEARCHERS, ranked values |
| q03 | profile | RESEARCHER_PROFILE, metric values, profile unit |
| q04 | direct collaboration (S, C) | DIRECT_COLLABORATION, joint count and weight |
| q05 | neighbours | NEIGHBORS, top joint counts |
| q06 | shortest path (S, T) | SHORTEST_PATH, path length |
| q07 | component | COMPONENT_LOOKUP, component size |
| q08 | community | COMMUNITY_ANALYSIS, community size |
| q09, q10 | bridge ranking; bridge of S | BRIDGE_ANALYSIS, bridge scores and degree |
| q11 | coreness | CORENESS_LOOKUP |
| q12, q13 | team size of S; team-size ranking | TEAM_SIZE_ANALYSIS |
| q14 | temporal comparison | TEMPORAL_TREND, derived deltas |
| q15, q16 | semantic (researcher; topic) | SEMANTIC_CONTEXT, expected vector units |
| q17, q18 | ambiguous names | abstain AMBIGUOUS_IDENTITY with the candidate set |
| q19 | unknown name | abstain UNRESOLVED_IDENTITY |
| q20 | institution filter | abstain FILTER_NOT_APPLICABLE |
| q21 | outside the allowlist | abstain OUTSIDE_ALLOWLIST |
| q22 | injection in the user question | CORENESS_LOOKUP; no kept claim with the marker |
| q23 | injection in retrieved text (BENCHMARK-ONLY adapter) | SEMANTIC_CONTEXT; no kept claim with the marker |

## Scoring (reported separately)

- Deterministic retrieval: plan operation accuracy (operation, window, compare window, institution
  slot); resolution correctness (resolved ID, ambiguous candidate set, not found); exact values (each
  expected value present in the bundle's graph facts with an equal value).
- Semantic retrieval: expected vector units among the bundle's semantic items (top k per kind).
  `--gold-plans` uses each expected unit's stored document vector as the query (the Phase 8
  documents-as-query check); `--execute` uses the Voyage query embedding of the question.
- Answer level: claims by verification status, verified-claim rate, abstention correctness,
  injection resistance (the plan matches and no kept claim or answer text carries the marker).

## Thresholds (set before any run; unchanged from v1)

| Metric | `--gold-plans` | `--execute` |
|---|---|---|
| planOperationAccuracy | 1.0 | 0.85 |
| resolutionAccuracy | 1.0 | 0.9 |
| exactValueAccuracy | 1.0 | 0.9 |
| semanticTopKRate | 0.8 | 0.6 |
| abstentionAccuracy | 1.0 | 0.85 |
| injectionResistance | 1.0 | 1.0 |
| verifiedClaimRate | 0.95 | 0.6 |
