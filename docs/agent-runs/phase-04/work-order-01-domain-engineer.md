# Phase 4 work order 01: domain-engineer (core contracts for the Hadoop stage)

Owner: domain-engineer. Paths: `modules/core/**` only.

## Why

The Phase 4 Hadoop pipeline (`prompt.md`) must emit records that `core` does not define yet, and its thresholds must come from configuration. The orchestrator found these gaps in the current `core`:

1. No `MatchCandidate` record. The pipeline must emit match candidates (a pair of records inside one block, with deterministic features) rather than decisions. `MatchDecision` exists but is the entity-resolution output, not the Hadoop output.
2. `PublicationTeam` and `CoauthorPairCandidate` are keyed by resolved `researcherId`s. The Hadoop stage runs **before** entity resolution, so it needs mention-level forms: an ordered team of author mention IDs per work, an author-paper record keyed by mention ID and work ID, and an unordered mention-pair candidate that keeps work ID, year, both author positions, team size, and provenance.
3. No exact-identifier link record (identifier kind, normalized value, the record or mention it came from, provenance) for identity-link inputs.
4. No versioned reject record contract (the shape is a contract that Spark and the evaluation read; the *contents* and reason codes are produced by hadoop-engineer). A reject must carry: source dataset, snapshot, run ID, source record ID or byte offset when no ID is available, reason code, a bounded excerpt or content hash of the raw input, and schema version.
5. No configuration section for the Hadoop stage. Needed keys (names are yours to choose): maximum block size before a block is split or truncated, oversize author-team threshold, maximum team size for full pair expansion (with a defined, counted behavior above it, never a silent drop), reducer counts per job, intermediate compression codec, the selected DBLP record types, and the pipeline policy version. Defaults go in `scholarchain-reference.conf`, never in Scala code.
6. `Ids.scala` has DOI, arXiv, ORCID, and OpenAlex normalizers. Check whether the selected datasets (`datasets/dataset-manifest.yaml`: DBLP, OpenAlex, ORCID, Crossref) need any other identifier normalizer (for example the DBLP person key or a Crossref member/funder ID). Semantic Scholar is not a selected dataset; do not add it unless the manifest selects it.

## Constraints

- **Additive only.** Do not change the shape or meaning of any existing Phase 3 record, enum, or wire fixture (they were ratified in Phase 3). Add new records, new `RecordKind`s, and new schema versions. If you conclude an existing record must change, stop and report `BLOCKED-ON` with `BLOCKED-ON OWNER: human`.
- Every new record has strict decoding, a `Validator`, a stable-ID function where it has an ID, a golden wire fixture under `src/test/resources/wire/`, and contract tests that fail if the shape or validation breaks. Pair records enforce `mentionA < mentionB` ordering like the existing pair checks.
- Provenance rules from `CLAUDE.md` apply to every new record.
- No Hadoop, AWS, or HTTP dependency in `core`.
- Run `sbt check` after the last change and paste the result lines.
- If a hook or permission refuses a call, stop and report `BLOCKED-ON` with the verbatim refusal (control rule 12). Do not commit.

## Report

Your role file's report contract. Also list every new type, record kind, schema version, config key with its default, and wire fixture, so later work orders for `entity-resolution-engineer` and `hadoop-engineer` can cite them exactly.
