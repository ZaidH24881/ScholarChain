# Phase 3 Human Gate

## Review
Contracts and dataset manifest reviewed by code-reviewer: review 01 REQUEST_CHANGES (M1: no source for
the OpenAlex API licence), review 02 APPROVE. sbt check passes (201 core + 4 contract tests). The dataset
validator was run by me twice: 33/33, then 45/45 after fixes (human-validate-manifest*.txt).

## Rulings
- Datasets: dblp, OpenAlex (API with a free key in Secrets Manager), ORCID (summaries only),
  Crossref (regular API). Semantic Scholar excluded.
- ORCID ingestion drops personal email and address elements and the email-verified flags; institution
  city, region, and country are kept as affiliation evidence.
- OpenAlex abstracts kept in raw data; Crossref abstracts excluded; no abstracts in repo samples.
- Real public names and ORCID iDs in samples accepted (CC0); no contact details.
- Subsets: smoke (pvldb, sigmod); functional (articles and conference papers, 2015–2024).
- Licence verification: the OpenAlex licence was resolved by citing official OpenAlex pages
  (access overview and pricing), verified by the orchestrator's WebFetch and independently confirmed.
- Schema versions: all records stay at v1, including the work order 12 behavior changes (strict
  unknown-field rejection, the work-content hash formula, the required summary hash). No data exists yet.
- Dataset scripts, including the validator, are human-run; the guard line allowing them was declined.

## Incident
dataset-engineer retried a guard-refused command in five rephrased forms until the permission
classifier stopped it; nothing ran. Partly caused by work orders that said to run checks inline on
refusal. Fixed by control rule 12: stop and report on refusal, never retry the same intent.

## Carry-over
- Minor A: the size-check request's fixed 30 s limit can't be lowered; its test passes for the wrong reason.
- Minor B: the work content hash doesn't cover author source IDs or affiliations (entity-resolution phase).
- Minor 5: the 0.93 threshold boundary (entity-resolution phase).
- Full dblp download and subset counts (Hadoop phase).
- OpenAlex key creation and budget measurement (first data-fetch phase).
- Guard false positives on text inside inline commands (factory-engineer, later).
- From Phase 2: MapReduce on emr-spark-8.0.0, the EMR smoke run, the shared AwsLive tag, services main class, MCP servers.

## Ratification
I ratify Phase 3: the contracts, configuration, and dataset manifest, plus the control-plane changes
(rule 12, the CLAUDE.md bullet, the human-run validation gate in docs/agents.md, and the
dataset-engineer role-file change).
Ratified by Zaid Haidry, 2026-11-12.
