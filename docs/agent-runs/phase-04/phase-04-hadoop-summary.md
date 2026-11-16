# Phase 4 Hadoop work: final summary for the human gate (recorded by orchestrator)

State: code-reviewer **APPROVE** (work order 28) after the final repair round. Orchestrator `sbt -batch check` exit 0 (604 tests: entity resolution 101, core 348, hadoop 106, adversarial 45, contracts 4), marker 2026-11-16T05:31:56Z, no source newer. Local bounded pipeline success (`work-order-28-orchestrator-pipeline-run.txt`). Nothing committed.

## Report items required by `prompt.md`
- **Job graph:** J01 dblp-extract → J02 source-normalize → J03 identifier-extract → J04 blocking → J05 candidate-features → J06 team-expansion → J07 export (Spark reads `j07-export/` only).
- **Mapper/reducer key-value contracts:** J01/J02 `<SOURCE>\t<sourceRecordId>` → SourceEnvelope (`source-envelope-v2`, with topic links); J03 `L\t<linkId>`, `J\t<joinKey>`, `S\t<subjectType>\t<subjectId>\t<kind>`; J04 `<entityType>\t<blockKey>` + U+0000 + `0` (count marker) or `1<memberId>` (member), secondary sort with group partitioner, sort and grouping comparators, marker-summing combiner; J05 `<entityType>\t<leftId>\t<rightId>` → `pair-observation-v2` → MatchCandidate; J06 `T`/`A`/`P` keys → MentionTeam, AuthorPaperRecord, MentionPairCandidate; J07 `<type>\t<entityKey>` → core-contract files under `j07-export/<type>/source=<SOURCE>/`.
- **Partition counts (local run):** map splits / reducers: J01 2/4, J02 5/4, J03 6/4, J04 5/8, J05 8/8, J06 5/8, J07 55/4 (reducers from `hadoop.reducers.*`; CRC-32 partitioner).
- **Counters:** `scholarchain.pipeline` (input, accepted, rejected, duplicate, conflict, oversize block, oversize team, emitted pair, missing key, schema failure), exclusive `scholarchain.outcomes` (ACCEPTED + DUPLICATE + CONFLICT + REJECTED + OUT_OF_SCOPE = INPUT, holds in all seven jobs), `scholarchain.detail` (including work-topic-link counters), `scholarchain.rejects`, `scholarchain.outputs`.
- **Rejected records:** none in the committed samples; reject formats and counting covered by tests (one reject per record).
- **Output paths:** `<output-root>/run_id=<runId>/dataset_snapshot=<tag>/<job>/...`, with `_run-manifest.json` and `_run-summary.json` at the run root and `<output-root>/_run-index/label=<label>/...`; local run ID `run-5ac532a0065fe7e6214f1f5590b6ea1d` (derived), snapshot `crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13`.
- **Maximum observed team size:** 17 (doi:10.1201/9781420011296.ch29, CROSSREF).
- **Largest pair expansion:** 136.
- **Largest observed blocking group:** 4 before and after splitting (`rbk-v2:coa:langou|j|bindel|d`). Adversarial and heap tests cover 25-member and 60,000-member common-name blocks.

## Work orders
08, 15, 20 (entity-resolution-engineer); 09, 14/14b/14c, 22, 25 (hadoop-engineer); 10, 13, 16, 21, 23, 27 (test-engineer); 11/11b, 18, 26 (infra-engineer); 17 (domain-engineer); 19 (build-engineer); 12, 24, 28 (code-reviewer). Rulings 06 to 12.

## Open human actions
1. `bash -n` on the current `scripts/run-bounded-pipeline.sh`, recorded as `human-bash-n-smoke-script-3.txt`.
2. Confirm the smoke-script success conditions (manifest present, run ID from the index) and rule on review-28 minor 1 (commit mismatch / dirty flag only warns).
3. Phase gate and commit.

## Carry-overs added in this phase (beyond earlier tables)
Rulings-06, -10, -12 tables; review-28 minors 1 (infra-engineer) and 2 (hadoop-engineer, untested index-entry refusal); EMRFS folder markers under `_run-index/` on the EMR 7.x fallback (infra-engineer, unverified); derived ID depends on full input URIs; SLF4J/DEBUG logging in cross-module tests making the full check exceed the 600 s foreground limit (build-engineer).

## Process incidents recorded
Rule-12 retry incidents in work order 09 (rulings-06); multiple tool refusals on read-only shell commands (false positives) across agents and the orchestrator, after which reading moved to Read/Grep/Glob (rulings-08, -11); subagent commands backgrounded after 180 s, so all full checks were run by the orchestrator (rulings-09); several "stalled" notifications after delivered reports, each checked against file modification times.
