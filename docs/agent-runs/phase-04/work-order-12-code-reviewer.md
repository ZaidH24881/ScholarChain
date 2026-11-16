# Phase 4 work order 12: code-reviewer (review of all Phase 4 Hadoop work)

Reviewer: code-reviewer (read-only). Return a verdict, APPROVE or REQUEST_CHANGES, with verified findings, each naming file, line, severity, and owning agent.

## Tool route (rulings-08 item 1)
Use Read, Grep, and Glob. If Grep or Glob is unavailable, use Read with the explicit paths below.

## Scope (uncommitted changes since commit f575642)
- `modules/entity-resolution/src/**` (work orders 08, 15), entity-resolution-engineer.
- `modules/hadoop/src/**` (work orders 09, 14/14b/14c), hadoop-engineer.
- `tests/adversarial/src/**` (work orders 10, 13, 16), test-engineer.
- `scripts/run-bounded-pipeline.sh`, `scripts/config/bounded-pipeline.dev.example.conf`, `scripts/config/bounded-pipeline.inputs.conf` (work order 11b), infra-engineer. Note: never syntax-checked (rulings-08: Bash only for sbt).
- `build.sbt`, `project/Versions.scala` (prerequisite 02, build-engineer; already human-verified for jar contents, `prereq-rulings.md` item 3) — check ownership and the ledger split only.

## Evidence (read these; do not trust summaries over code)
- Work orders and reports in `docs/agent-runs/phase-04/`: `prompt.md` (the Phase 4 specification), `carry-over-hadoop-engineer.md`, `prereq-rulings.md`, `rulings-06.md` to `rulings-09.md`, `work-order-08-report.md`, `work-order-09-report.md`, `work-order-10-report.md`, `work-order-11b-report.md`, `work-order-13-report.md`, `work-order-14c-report.md`, `work-order-15-report.md`, `work-order-16-report.md`.
- Orchestrator pipeline runs: `work-order-09-orchestrator-pipeline-run.txt`, `work-order-14c-orchestrator-pipeline-run.txt`, and the post-bump run `work-order-12-orchestrator-pipeline-run.txt`.
- Orchestrator `sbt check` result: `work-order-12-evidence-check.txt`.
- Sample outputs of the post-bump run under `target/local-pipeline/run_id=run-6408463bd95b4c41dd538e1723dafc25/dataset_snapshot=crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13/j07-export/` (subdirectories works, author-mentions, author-papers, mention-teams, mention-pair-candidates, identifier-links, institutions, topics, venues, match-candidates; files `source=<SOURCE>/part-r-0000N`, `entity_type=AUTHOR_MENTION/part-r-0000N`). Read at least one non-empty part file of each type.

## Human focus areas (rulings-06 item 4, rulings-09 item 3)
1. **Enrichment preservation.** The Phase 4 specification requires preserving author identifiers, affiliations, topic identifiers, abstracts, and work identifiers when available, and emitting topic, institution, and other enrichment files. WorkRecord has no topic field. Determine exactly what is preserved, what is lost (for example the work-to-topic link, researcher-profile names from ORCID/OpenAlex, abstracts), whether loss is recorded (counters, rejects, documentation), and which owner must fix it (domain-engineer for contract gaps, hadoop-engineer for mapping gaps).
2. **Reflection on a package-private Hadoop class** (`TaggedInputSplit` unwrapping, from MultipleInputs). Assess its risk on EMR's patched Hadoop (`3.4.2-amzn-1`, `prereq-01-emr-mapreduce-evidence.md`): failure mode if the class or field differs, whether it fails loudly or silently mislabels input paths, and safer alternatives (for example per-input mapper configuration or `mapreduce.map.input.file`-style context).
3. **Determinism.** Partitioner, sort orders, set/map iteration, hash choice, time or randomness in outputs, run ID derivation, sub-block assignment, duplicate tie-breaks (smallest ordinal rawValue; (payload, origin) ordering), JDK Unicode tables in TextFold.
4. **Provenance on sample outputs.** Every record carries source dataset, snapshot, source record ID, run ID, policy or model version, and content hash where text is involved (CLAUDE.md "Provenance"); check real output records, not only code.

## Also check
- Ownership: each file written only by its owner; no module depends on what CLAUDE.md forbids (hadoop may use only pure entity-resolution functions).
- The rulings: comment handling and the look-back window (task failure, setting and default, gzip note); outcome identity per job and unchanged `scholarchain.pipeline` counters; OUT_OF_SCOPE; one link per `il:` ID with smallest rawValue; rejected records counted once; full team expansion; Semantic Scholar excluded; no hardcoded thresholds; no entity-resolution version literals in tests.
- Entity resolution: Cf removal correctness and the unrequested NameNormalizer homonym change; `ContextSelectionDomain` keeping its `rbk-v1` label; no literal invisible characters left in sources.
- Tests that would pass if the behavior broke.
- The smoke-run script: bounds, dry-run default, no hardcoded account/bucket/ARN, never overwrites or deletes S3 data, refusal of dirty tree, correctness risks visible by reading (bash 3.2 compatibility of `readonly -a`).

## Report
Your report contract: verdict, findings by severity (blocking, major, minor) with file:line and owning agent, focus-area answers 1 to 4, and risks.
