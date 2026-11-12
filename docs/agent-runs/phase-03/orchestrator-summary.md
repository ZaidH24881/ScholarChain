The contracts and dataset files are all written, and sbt check passes (132
  core tests and 3 contract tests). The phase isn't finished: the dataset agent
  stopped on two blockers that need you. The guard won't let any agent run the
  dataset validator, and there are 7 dataset questions only you can decide. The
  independent code review hasn't run yet either.

  I checked each result rather than taking the reports on trust. The test marker
  is newer than every changed file, and every agent wrote only inside its own
  folder. Two values from the reports matched when I recomputed them: one ID
  hash, and all 8 sample checksums. The ORCID samples contain no email
  addresses. Reports are saved in docs/agent-runs/phase-03/ (work orders 01–03).

  The domain work needed a configuration-file library that core didn't have, so
  I sent a small extra work order to build-engineer. It added Typesafe Config
  1.4.9, which brings in no other libraries.

  What you asked for

  Sample serialized record (one of 12 frozen in contract tests under
  modules/core/src/test/resources/wire/):
  { "schemaVersion": "coauthor-edge-v1", "edgeId":
  "ce:f42f23da3f6ae233c7f0d2f20bd6bbe5",
    "researcherA": "openalex:A123", "researcherB": "orcid:0000-0002-1825-0097",
    "window": {"startYear": 2015, "endYear": 2026}, "jointPublicationCount": 3,
    "collaborationSpan": {"startYear": 2019, "endYear": 2024}, "weight": 3,
    "representativeWorkIds": ["doi:10.1234/example.2024",
  "dblp:conf/example/Example2021"],
    "provenance": { "sourceDataset": "SCHOLARCHAIN", "snapshot": "2026-11-01",
  "runId": "run-d4b6…",
                    "policyVersion": "graph-v1", "contentHash": null,
  "schemaVersion": "coauthor-edge-v1", … } }
  In this format a missing value is always written as null, never left out. Enum
  values are upper-case strings, and each record carries its own schema
  version.

  Stable ID formulas. Each hashed ID is the first 32 hex characters of a SHA-256
  over the parts, each part prefixed with its length. That way ("a|b","c") and
  ("a","b|c") cannot produce the same ID.

  ┌─────────────┬───────────────────────────────────────────────────────────┐
  │     ID      │                          Formula                          │
  ├─────────────┼───────────────────────────────────────────────────────────┤
  │ Work        │ doi:<normalized>, else arxiv:<id>, else the source's own  │
  │             │ ID (dblp: / openalex:W / s2:)                             │
  ├─────────────┼───────────────────────────────────────────────────────────┤
  │ Researcher  │ orcid:<iD> (checksum validated), else openalex:A…, else   │
  │             │ sc:r:v1:<hash of smallest member mention>                 │
  ├─────────────┼───────────────────────────────────────────────────────────┤
  │ Coauthor    │ ce: + hash(canonical a, b, window start, window end,      │
  │ edge        │ policy version)                                           │
  ├─────────────┼───────────────────────────────────────────────────────────┤
  │ Graph edge  │ ge: + hash(edge type, endpoints, policy version, sorted   │
  │             │ evidence IDs)                                             │
  ├─────────────┼───────────────────────────────────────────────────────────┤
  │ Evidence    │ ev: + hash(entity, snapshot, document type, ordinal,      │
  │             │ content hash)                                             │
  ├─────────────┼───────────────────────────────────────────────────────────┤
  │ Run         │ run- + hash(run manifest content plus a caller-supplied   │
  │             │ nonce), never a clock                                     │
  └─────────────┴───────────────────────────────────────────────────────────┘

  Pair rule: researcherA < researcherB by plain string order on the full ID (for
  example openalex:… before orcid:…). Unordered pairs and self-pairs are
  rejected.

  Configuration precedence, highest first:
  1. Environment variables.
  2. The file named by SCHOLARCHAIN_CONFIG_FILE.
  3. The packaged scholarchain-reference.conf (config-version = 1).
  
  Buckets, the account ID, Region, endpoints and model IDs have no defaults
  anywhere; a missing one fails with a message naming the variable to set.
  Thresholds, graph windows and bridge parameters have defaults only in that
  file. The entity-resolution thresholds there (0.93 accept, 0.35 reject) are
  the spec's example numbers and still need calibrating.

  Schema versions: all 20 records are at v1, for example work-v1,
  coauthor-edge-v1, evidence-v1 and answer-response-v1.

  Datasets: dblp (snapshot 2026-11-01), OpenAlex (2026-10-14), ORCID
  (2026-10-13) and Crossref are required. All are CC0, except that Crossref
  abstracts stay under publisher copyright. Semantic Scholar is optional and
  unverified because its downloads need an API key. The 8 samples total about
  200 KB. They include a real DOI that appears in dblp, OpenAlex and Crossref,
  and one dblp file that is synthetic and labelled as such.

  Decisions needed from you

  1. Dataset validator can't run. The guard refuses to run anything under
     datasets/scripts/, so neither the validator nor its test has ever executed;
     the dataset agent copied the checks into inline commands and they pass.
     Either factory-engineer adds both scripts to the approved-scripts table (a
     rule change you would ratify), or you run bash 
     datasets/scripts/test-validate-manifest.sh yourself outside Claude Code.
  2. Subset sizes:
     - Smoke run: pvldb and sigmod papers.
     - Functional run: articles and conference papers from 2015 to 2024.

     Record counts are unknown until a full dblp download.

  3. OpenAlex: the free API without a key allows only about $0.1 of usage a day.
     The choices are a free API key, stored in Secrets Manager, or an approved
     snapshot of about 750 GB.
  4. Crossref: the bulk file is available only by torrent or a pay-per-download
     S3 bucket, so it would be a manual step. Is the regular API enough for the
     dblp DOIs?
  5. ORCID: use only the summaries (57 GB), or also the activities file (about
     233 GB)? Either way, ingestion has to drop email and address elements,
     which needs your privacy sign-off.
  6. Abstracts: should the raw data keep OpenAlex and Crossref abstracts? This
  7. Semantic Scholar: it stays optional unless you get a key and accept their
     licence agreement.
  8. Real names in samples: the samples contain real researchers' public names
     and ORCID iDs, all under CC0. Is that acceptable in the repository? 
     
  Other open items
  
  - Tripwire suite output looks wrong. During sbt check, the
    AwsLiveExclusionTripwireSuite prints "1 failed, 0 total" while the overall
    summary says 0 failed. Phase 2's records show the same line, so it isn't
    new, but nobody has checked whether it matters. It belongs to test-engineer.
  - Questions for downstream owners. The domain agent left questions about
    duplicate DOIs, the edge-weight definition and reason-code vocabularies.
    They're recorded in work-order-03-report.md.
    
  The next step under the phase gate is a code-reviewer pass over the whole
  Phase 3 diff. It also checks that no licence, identifier or source was
  invented. Should I start it now, or wait for your rulings on the questions
  above?
