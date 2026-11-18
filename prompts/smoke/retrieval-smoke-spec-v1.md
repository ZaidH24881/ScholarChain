# Retrieval smoke-test specification `retrieval-smoke-v1`

Owner: `rag-engineer`. Machine-readable form: `prompts/smoke/retrieval-smoke-spec-v1.json`, loaded
by `scholarchain.rag.smoke.SmokeSpec`. Decided on 2026-11-18, before any real embedding or smoke run.
A change is a new `specVersion`, never an edit after a run.

## What runs where

- **Offline, in `sbt check`** (`SmokeSuite`, `IngestionSuite`): a deterministic bag-of-words fake
  embedder over small fixtures checks ranking, run scoping, metadata filters, and the expected-neighbor
  checker itself. No network.
- **Human-run** (`scholarchain.rag.smoke.SmokeTestMain`): loads the real vectors from the local store
  (the in-memory index of `LocalStandIn`), searches only the active run of each index
  (`VectorSearch`: active-run pointer, run clause in every filter), embeds the query set with
  `input_type = query` under a hard call limit of at most 30 provider requests (retries included), and
  checks expected neighbors.

## Cases (derived from the run's own records, never hand-picked)

Units are the `S3_VECTORS` manifest units of the Spark run, ordered by `summaryId` ascending. For
each query case, the first 5 units whose extracted query has at least 3 code points, is not
`[untitled]`, and (community) lists at least 2 members are used.

| Case | Index | Query | Expected |
|---|---|---|---|
| researcher | `researcher-profile-v1` | the quoted display name after `Researcher profile of ` | every profile unit with the same extracted name |
| topic | `topic-institution-summary-v1` | the quoted topic name after `Topic ` | every topic unit with the same name |
| community | `collaboration-community-v1` | the quoted member names after ` Members with the most coauthors: ` (leading space, as Spark renders it), joined with `, ` | every community unit with the same member list |
| paper | `paper-abstract-v1` | the quoted title after `Work ` | every work unit with the same title |

Every marker is a string literal of the Spark renderer; `SmokeSuite` checks that by reading the
Spark source as text (the same drift guard as the template registry).

A case passes when an expected key is within the top `k = 10` hits. A kind passes when at least 60%
of its cases pass. 20 queries, so 20 provider requests without retries (limit 30).

## Document-as-query checks (no provider call)

- **Self-retrieval:** for the first 5 units of each index, the unit's stored vector, searched in its
  own index, returns the unit within the first `n` hits, where `n` is the number of active-run units of
  that index with the same content hash (identical texts tie at distance 0). Required pass rate: 100%.
- **Same-community neighbors:** for the first 20 researcher profiles with a community ID shared by at
  least one other active-run profile of the same window, every other active-run profile is ranked by
  distance to the stored vector (local computation with the index's metric). AUC = share of
  (same-community, other) pairs where the same-community profile ranks closer (ties count 1/2).
  Required: mean AUC at least 0.55.

## Report

Per case: query, expected keys, rank found (or none), score (cosine similarity `1 - distance`).
Index counts (all vectors and active-run vectors per index), self-retrieval and AUC results, and
query latency samples (p50, p95, max) labelled "local in-memory index (LocalStandIn), not S3 Vectors".
The report is printed and written as JSON into the store directory.
