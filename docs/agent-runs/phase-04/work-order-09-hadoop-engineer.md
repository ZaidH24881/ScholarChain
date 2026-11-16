# Phase 4 work order 09: hadoop-engineer (MapReduce pipeline)

Owner: hadoop-engineer. Territory: `modules/hadoop/**` only.

## Context
- The full job specification is `docs/agent-runs/phase-04/prompt.md` (jobs 1 to 7, required operational behavior, required data flow). Implement it as real MapReduce jobs.
- Core contracts are committed and approved (`review-04-report.md`): `WorkRecord`, `AuthorMention`, `MentionTeam`, `AuthorPaperRecord`, `MentionPairCandidate`, `MatchCandidate`, `IdentifierLink`, `RejectRecord`, `Provenance`, `IdentifierNormalizer`, stable ID functions, `HadoopConfig`, `ConfigLoader.loadHadoop`.
- Blocking-key and match-feature functions come from `modules/entity-resolution` (work order 08, report below). Call them; never redefine them. If something you need is missing there, stop and report `BLOCKED-ON` with owner `entity-resolution-engineer`.
- Prerequisite rulings: `prereq-rulings.md`. Carry-over requirements: `carry-over-hadoop-engineer.md` (all four items are binding).
- Selected datasets and samples: DBLP (`datasets/samples/dblp/`), OpenAlex, ORCID, Crossref (`datasets/samples/{openalex,orcid,crossref}/`), described in `datasets/dataset-manifest.yaml`.

## Binding requirements (human, 2026-11-15)
1. **Integration tests run the real Mapper and Reducer classes through LocalJobRunner** (`mapreduce.framework.name=local`). build-engineer found no extra test dependency is needed. If you find otherwise, stop and report `BLOCKED-ON` with owner `build-engineer` and the exact missing class or artifact.
2. **Same-record identifier links collapse to one link.** Emit exactly one `IdentifierLink` per `il:` ID; count every collapsed duplicate with a Hadoop counter; keep the lexicographically smallest `rawValue` (ordinal `String` order), so output never depends on input or write order. Test it with duplicates arriving in both orders.
3. **Count rejected records, not validation errors.** A blank `sourceRecordId` produces two validation errors; the reject counter must increase by one. Test it.
4. **Every team of two or more authors is fully expanded** into n(n-1)/2 pairs. Teams above `hadoop.teams.oversize-team-threshold` are only counted and reported, never skipped or truncated.
5. **Semantic Scholar is excluded** (Phase 3 ruling). Skip it in identifier extraction; do not add a Semantic Scholar normalizer or key.
6. Build the reject validator with `Validator.rejectRecord(hadoopConfig.rejects)`. Load configuration with `ConfigLoader.loadHadoop`. No hardcoded thresholds, paths, or reducer counts.
7. **The EMR smoke-run script belongs to infra-engineer** and is not part of this work order. Do not write anything under `scripts/`.

## Local bounded pipeline entry point
Provide one entry point that runs the whole job graph through LocalJobRunner over the committed samples, so the orchestrator can run it with exactly:

```
sbt "hadoop/Test/runMain scholarchain.hadoop.LocalBoundedPipeline --run-id local-p4-001"
```

- It reads only `datasets/samples/**`, writes only under the repository-root build-scratch directory `target/local-pipeline/` (run ID and dataset snapshot in every output path), and is idempotent for the same run ID.
- At the end it prints a summary: the job graph in execution order, reducer and partition counts per job, every counter per job, reject counts by stage and reason code, every output path, maximum observed team size, largest pair expansion, and the largest observed blocking group (before and after splitting).
- If you cannot make this exact command work, report why; do not substitute a shell script.

## Tests
- Unit tests for the DBLP parser (records never split across mappers; record-type filter from configuration), each source normalizer, identifier extraction, key functions, and pair generation.
- LocalJobRunner integration tests for representative jobs, asserting counters and output contents, and a determinism test (same input twice gives byte-identical logical output).
- Every test must fail if the behavior it covers is removed.

## Process rules
- Run all checks inside Scala tests through `sbt`, not inline shell scripts or inline interpreters.
- On any refusal by a hook, permission rule, or classifier: stop that line of work and report `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner (control rule 12). Do not retry in another form.
- Run `sbt check` after your last source change and report its result as you saw it. Run the local bounded pipeline command above and report its summary.
- Do not commit.

## Report
Use your report contract, and include everything the Phase 4 work order's Report line asks for: job graph, mapper and reducer key-value contracts, partition counts, counters, rejected records, output paths, maximum observed team size, largest pair expansion, and the largest observed blocking group.

- Edit files only with the Write and Edit tools (no `sed`, `perl`, or `python` edits through the shell), so the stop hook records every change.

## Work order 08 report (entity-resolution-engineer)
Accepted; the full summary is `docs/agent-runs/phase-04/work-order-08-report.md`. Read its "Public API" section before writing the blocking and feature jobs. Key points:
- Use `ResearcherBlocking.keysByMention` / `WorkBlocking.keys` for block keys (already canonical: sorted, distinct), `ResearcherFeatures.compute` / `WorkFeatures.compute` for `MatchCandidate.features`, and the matching `FeatureSetVersion` for `MatchCandidate.featureSetVersion`.
- Call `OversizeBlocks.validate(maxBlockSize, policy)` at job setup and `OversizeBlocks.partition` in the blocking reducer. Report `oversize`, `comparedPairCount`, and `uncomparedPairCount` through counters. `TRUNCATE` returns `UNSUPPORTED_OVERSIZE_POLICY`; let the job fail on it, do not fall back.
