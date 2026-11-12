# Phase 03 — Work order 03 — domain-engineer: shared domain contracts, stable IDs, validation, configuration loader

Source: `docs/agent-runs/phase-03/prompt.md` (domain-engineer part). Spec: `docs/spec/project-spec.md`, sections "Entity linkage policy", "Core data model", "Research graph model", "Phase 3" (stable ID principles and gate), "S3 Vectors design" (metadata example), and "REST API contract" (JSON examples). Your writes must stay under `modules/core/**`.

Prerequisite: work order 02 (build-engineer) added Typesafe Config (HOCON) to `core`. Check `project/Versions.scala` and `build.sbt` for the exact entry. The JSON library is uPickle and the test framework is MUnit. Use no other library. If something you need is missing, report `BLOCKED-ON build-engineer`. Do not edit build files.

## 1. Domain records (immutable `final case class`es, Scala 3)

Create: `WorkRecord`, `AuthorMention`, `CanonicalResearcher`, `AuthorshipRecord`, `PublicationTeam`, `CoauthorPairCandidate`, `CoauthorEdge`, `ResearcherMetrics`, `Venue`, `Institution`, `Topic`, `Provenance`, `MatchDecision`, `GraphNode`, `GraphEdge`, `EvidenceItem`, `EvidenceBundle`, `QueryPlan`, `AnswerClaim`, `AnswerResponse`.

- Start from the field lists in the spec's "Core data model". Fields may be extended. Use typed enums instead of `String` where an enum below applies, for example `MatchDecision.decision: MatchOutcome` and `AnswerClaim.verificationStatus: VerificationStatus`.
- **Provenance** must hold at least: source dataset (as `SourceType`), snapshot, source record ID, run ID, policy or model version (optional where it does not apply), content hash (optional, `sha256:<hex>`, required where the record carries text), and schema version. Every persisted record that the spec says needs provenance carries a `Provenance`. `MatchDecision` must also carry the spec's audit fields: features, rules fired, model or prompt version when applicable, reason codes, timestamp, and run ID.
- Time windows: model them once, for example as a `YearWindow(startYear, endYear)`, and use that in `CoauthorEdge` (first and last collaboration years), `ResearcherMetrics`, and `QueryPlan`.
- `CoauthorEdge` and `CoauthorPairCandidate` are undirected and store `researcherA < researcherB` (see section 3).
- `QueryPlan` holds an allowlisted `QueryOperation`, its parameters, and the bounds (graph limit, vector limit, max path depth). Bounds are values supplied by configuration or the caller, not literals in core.
- `AnswerResponse` and `EvidenceItem` must be able to carry the information shown in the spec's REST JSON examples. Matching the exact REST shape is not required; routes belong to `service-engineer`.
- No chain-of-thought or hidden-reasoning field anywhere.

## 2. Enums

Create `SourceType`, `MatchOutcome` (exactly `ACCEPTED`, `REJECTED`, `UNRESOLVED`, `CONFLICT`), `EvidenceType`, `CollaborationMetric`, `QueryOperation`, and `VerificationStatus`. They serialize as stable upper-case strings. An unknown string fails decoding with a clear error.

- `SourceType` must cover DBLP, OpenAlex, ORCID, Crossref, and Semantic Scholar. These are the datasets `dataset-engineer` is recording in parallel under work order 01.
- `CollaborationMetric` must cover at least publication count, distinct coauthor count, total coauthor occurrences, average coauthors per paper, maximum coauthors on one paper, weighted degree, component, community, bridge score, and coreness.

## 3. Stable IDs (pure, deterministic functions, with documented formulas)

Implement the spec's "Required stable ID principles". Each ID type has a `parse` or `validate` function that rejects malformed values, and a namespace prefix.

- **Work ID:** namespace plus authoritative source ID, for example `doi:<lower-cased DOI>` when a DOI is available, otherwise `dblp:<key>` and so on. Define the precedence and the normalization (for DOI: lower-case, strip `https://doi.org/`).
- **Researcher ID:** the canonical external ID when validated (`orcid:<0000-0000-0000-000X>`, including the ISO 7064 Mod 11-2 checksum check, then `openalex:A<digits>`), otherwise a versioned ScholarChain identity ID, for example `sc:r:v1:<hash>`.
- **Coauthor edge ID:** a hash of the canonical ordered researcher IDs plus the graph window plus the policy version.
- **Graph edge ID:** a hash of the edge type, canonical endpoints, policy version, and source evidence.
- **Evidence ID** (and chunk or profile ID): a hash of the entity ID, source version, document type, ordinal, and text hash.
- **Run ID:** timestamp-independent and unique. It is derived from the immutable run-manifest content, or from caller-supplied randomness, and never from the clock inside core. Document which you choose and why.
- Hashing: SHA-256 over an unambiguous, length-prefixed or delimiter-escaped UTF-8 encoding of the parts, so `("a|b","c")` and `("a","b|c")` cannot collide. Fix the hex length and document it.

**Pair canonicalization rule:** define one ordering for researcher IDs (state it, for example code-point lexicographic order on the full namespaced ID), a smart constructor that orders the pair, and validation that rejects an unordered pair and a self-pair (A equals B).

## 4. Validation

Return accumulated errors, not exceptions, from a validation API. Reject:

- missing or blank provenance fields;
- confidence or score outside [0, 1], including NaN;
- unsupported schema versions;
- malformed stable IDs;
- an undirected pair that is not canonically ordered, and a self-pair;
- a time window whose start year exceeds its end year.

## 5. Serialization and schema versions

- uPickle codecs for every record and enum, with camelCase field names. Each top-level wire record carries a `schemaVersion` string (for example `work-v1`, `evidence-v1`). Keep a registry of supported versions. Decoding an unsupported version fails.
- Define the `Option` and `null` encoding once and test it: decide whether `None` is omitted or written as `null`, and apply it consistently.

## 6. Configuration loader contract

- Environment variables plus versioned HOCON files. Ship a versioned default file in `modules/core/src/main/resources` (for example `scholarchain-reference.conf` with `config-version = 1`), plus a loader that layers it.
- **Precedence**, highest first: explicit environment variables > an optional external file given by an env var (for example `SCHOLARCHAIN_CONFIG_FILE`) > the packaged versioned defaults. Implement it, document it, and test it.
- Typed config case classes for buckets and prefixes, endpoints, AWS Region, model IDs, entity-resolution thresholds, graph windows, bridge-algorithm parameters, and runtime bounds (graph limit, vector limit, max path depth, timeouts, retries, token budget).
- **No real values in code or in the packaged defaults** for bucket names, endpoints, account IDs, or model IDs. These are required and fail loading with an actionable message when absent. Thresholds, windows, bounds, and algorithm parameters may have defaults, but only in the versioned config file, never as Scala literals. Validate ranges, including the window and threshold ordering, and reject an unsupported `config-version`.
- The loader must not read secrets. Secrets come from AWS Secrets Manager by ARN, and core only carries the ARN string.
- Make the env source injectable (`Map[String, String]`) so tests never depend on the real environment.

## 7. Tests (under `modules/core/src/test/scala`)

- **Round-trip** serialization tests for every record.
- **Frozen JSON wire examples:** commit golden JSON files, for example under `modules/core/src/test/resources/wire/`, at least for `WorkRecord`, `CoauthorEdge`, `ResearcherMetrics`, `MatchDecision`, `EvidenceItem`, `EvidenceBundle`, `AnswerClaim`, and `AnswerResponse`. Test both that encoding produces exactly the golden text (normalized formatting) and that decoding the golden text produces the expected value.
- **Schema-version tests:** a supported version decodes, and an unsupported one is rejected.
- **Stable ID tests:** fixed known-answer vectors (the exact expected ID strings), determinism, order-independence of pair edge IDs, ORCID checksum (valid and invalid), DOI normalization, and the delimiter-collision case.
- **Validation tests:** one failing case for each rejection rule in section 4, plus a valid case.
- **Config tests:** precedence (env over file over defaults), missing required values give an actionable error, out-of-range thresholds and an inverted window are rejected, and an unsupported config version is rejected.
- Every test must fail if the behavior it covers is removed. Asserting only that a result is non-null is not enough.

## Verify and report

- Run `sbt -batch check` without a pipe, then `echo "EXIT=$?"` (the shell is zsh). Paste the real tail with the test counts. It must pass after your last source change.
- Report according to your contract, and also include:
  1. **Sample serialized records:** the exact golden JSON for `WorkRecord`, `CoauthorEdge`, `MatchDecision`, `EvidenceItem`, and `AnswerResponse`.
  2. **Stable ID formulas** for each ID type, with one worked example of the exact output.
  3. **Pair canonicalization rule.**
  4. **Configuration precedence**, the list of configuration keys, and which keys are required.
  5. **Schema versions:** the table of record to version.
  6. **Open questions** for downstream owners (`hadoop-engineer`, `spark-engineer`, `storage-engineer`, `rag-engineer`, `service-engineer`).
