# Phase 4 review 02: code-reviewer (core contracts from work orders 01 and 04)

Reviewer: code-reviewer (read-only). Return the verdict to the orchestrator. Do not write any files.

## Scope

Review the uncommitted changes in `modules/core/**` made by work orders 01 and 04:
- new record kinds: MentionTeam, AuthorPaperRecord, MentionPairCandidate, MatchCandidate, IdentifierLink, RejectRecord
- new enums, identifier normalizers, the `hadoop` configuration section
- the six new frozen JSON examples
- the team-cap removal (ruling 4)

`build.sbt` and `project/Versions.scala` also show as modified in the tree. Those changes predate these work orders and are out of scope. Mention them only if they affect `core`.

## Review against

- `docs/agent-runs/phase-04/work-order-01-domain-engineer.md` (requirements and the additive-only constraint)
- `docs/agent-runs/phase-04/work-order-04-domain-engineer.md` and `docs/agent-runs/phase-04/work-order-04-report.md`
- `docs/agent-runs/phase-04/rulings-01.md`, rulings 2 and 4
- `docs/agent-runs/phase-04/prompt.md` (Phase 4 pipeline needs)
- Phase 3 contract conventions in the committed `core`:
  - strict decoding (unknown keys and unsupported schema versions rejected)
  - provenance on every record (source dataset, snapshot, source record ID, run ID, policy version, content hash where text is involved)
  - stable ID formulas (domain-separated, length-prefixed `StableHash`)
  - v1 schema versions
  - pair ordering
  - configuration-only thresholds
- `CLAUDE.md` engineering invariants (feature tests that fail without the change, provenance, configuration, determinism)

## Evidence (you have no shell)

- Diff of tracked files: `docs/agent-runs/phase-04/review-02-diff.patch`
- New untracked files (read them directly):
  - `modules/core/src/test/scala/scholarchain/core/HadoopContractSuite.scala`
  - `modules/core/src/test/resources/wire/{mention-team,author-paper,mention-pair-candidate,match-candidate,identifier-link,reject}.json`
- Orchestrator `sbt -batch check`, 2026-11-15 04:12:56, exit 0: `docs/agent-runs/phase-04/review-02-evidence-check.txt` (core 275 passed, 0 failed; contracts 4 passed; marker updated).
- Human ID cross-check: `docs/agent-runs/phase-04/human-id-crosscheck.md`. IdentifierLink and Reject match the independent computation. MatchCandidate and the OpenAlex mention ID are checked only by the frozen-example tests, because the report abbreviated their inputs. Check that the MatchCandidate fixture's inputs are fully stated in the test or fixture, so the human can recompute it.

## Focus questions

1. Is it truly additive? Is every Phase 3 record, enum, ID formula, wire fixture, and config key unchanged in shape and meaning?
2. Do all six new records decode strictly, validate, carry full provenance, and have stable IDs where they have an ID? Do the ID functions follow the Phase 3 formula conventions (domain tag, version, ordering for unordered pairs)?
3. Ruling 4: is there any remaining path, in enums, validators, config, or docs comments, by which a team of 2 or more authors could be left unexpanded or silently dropped? Is the oversize threshold used for reporting only? Is rejecting the stale config key reasonable?
4. Are the normalizers (DblpKey, DblpPersonName, Ror, Grid, Ringgold, Issn, Isbn, IdentifierNormalizer) correct and deterministic? Do they include check digits where a standard defines them (ISSN, ISBN, ORCID-style)? Are they limited to datasets selected in `datasets/dataset-manifest.yaml`?
5. Are all `hadoop` thresholds in `scholarchain-reference.conf`, with no hardcoded defaults in Scala?
6. Would the tests fail if the behavior broke? Flag tests that only assert non-null, and any frozen value that is only self-consistent.
7. Is the reject record bounded (excerpt cap, or hash)? Does it hold the locator form for records that have no source ID?

## Output

`APPROVE` or `REQUEST_CHANGES`. Put findings under **Blocking (major)** and **Minor**, kept separate. Each finding gives the file and line, the defect, the failure scenario, and the owning agent.
