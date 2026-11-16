# Phase 4 work order 08: entity-resolution-engineer (blocking keys and match features for the Hadoop jobs)

Owner: entity-resolution-engineer. Territory: `modules/entity-resolution/**` only.

## Context
- Phase 4 work order: `docs/agent-runs/phase-04/prompt.md` (jobs 4 "Researcher and work blocking" and 5 "Candidate feature construction").
- Core contracts are committed and approved (`review-04-report.md`): `MatchCandidate`, `MatchEntityType`, `AuthorMention`, `WorkRecord`, `MentionTeam`, `IdentifierLink`, `IdentifierNormalizer`, `HadoopConfig` (`hadoop.blocking.max-block-size`, `hadoop.blocking.oversize-policy`) in `modules/core`.
- `hadoop-engineer` will call your functions from MapReduce jobs. Per `CLAUDE.md`, `hadoop` may depend on `entityResolution` for **pure blocking-key and feature functions only**. Nothing you write here may depend on Hadoop, Spark, AWS, or HTTP libraries.
- Selected datasets: DBLP, OpenAlex, ORCID, Crossref (`datasets/dataset-manifest.yaml`, samples under `datasets/samples/`). Semantic Scholar is excluded (Phase 3 ruling).

## Deliverables
1. **Name normalization** for blocking: Unicode-normalized, case-folded, diacritic-folded name forms; surname and initials extraction. Deterministic and total (never throws; returns an empty result for unusable input).
2. **Researcher blocking-key functions** over author mentions: keys from normalized surname plus first initial, and other bounded keys from initials, coauthor context, affiliation, and source as you judge appropriate. Each key carries a stable key-family prefix and a versioned key-set identifier.
3. **Work blocking-key functions** over work records: keys from normalized title tokens, year, and venue.
4. **Deterministic match-feature functions** for a candidate pair (researcher-researcher and work-work), returning `Map[String, Double]` with stable feature names and a `featureSetVersion` constant, suitable for `MatchCandidate.features` and `MatchCandidate.featureSetVersion`.
5. **Oversize-block helper:** a pure, deterministic function that, given a block's members and `max-block-size` with policy `SPLIT`, partitions it into sub-blocks of at most `max-block-size` with a stable order (no dependence on input order). `TRUNCATE` semantics remain deferred to you for match-policy review (rulings-04 item 4); if you implement it, document it and test it, otherwise make it an explicit unsupported result, not a silent fallback.
6. Feature tests under `modules/entity-resolution/src/test` for every function: Unicode and diacritic cases, common names, empty and malformed input, order independence, version constants pinned. A test that only asserts a non-null result is not coverage.

## Out of scope
- Scoring policy, thresholds, accept/reject/unresolved decisions, conflict records, LLM adjudication, and gold-set evaluation. No gold set exists yet; report "not applicable in this work order" under evaluation metrics.
- Any MapReduce code (hadoop-engineer), any `modules/core` change (domain-engineer). If a core contract is missing or wrong, stop and report `BLOCKED-ON` with owner `domain-engineer`.
- Build changes. If you need a dependency, report `BLOCKED-ON` with owner `build-engineer`.

## Process rules
- No hardcoded thresholds that belong in configuration; take `max-block-size` and policy as parameters.
- Run all checks inside Scala tests through `sbt`, not inline shell scripts.
- On any refusal by a hook, permission rule, or classifier: stop that line of work and report `STATUS: BLOCKED-ON` with the verbatim refusal (control rule 12). Do not retry in another form.
- Run `sbt check` after your last source change and report its result as you saw it.
- Do not commit.

## Report
Use your report contract. Also list: the public API (object and method signatures) that hadoop-engineer should call, every key family and feature name with its meaning, and the version constants.
