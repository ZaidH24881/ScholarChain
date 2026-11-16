# Phase 4 Human Gate

## Mid-phase ratification: rule 12 clarification (2026-11-14)
- Work order 02 (guard false-positive fix) was REVERTED by me after code-reviewer found two critical
  live bypasses (a here-string mistaken for a heredoc; shell names written as patterns). Reverted
  diff: work-order-02-reverted.patch. Review: review-01-report.md. Validator after the revert:
  335 passes, 0 failures.
- Ruling: no guard-loosening work in Phase 4. The guard false positives (NR>3, ==> X, >Ada, heredoc //,
  awk, and tail on a file path) are accepted limitations, carried over.
- Rule 12 incident: after refusal 2 in work order 02, factory-engineer used Write plus a shell loop
  to retry the refused intent.
- Ratified: rule 12 clarification and limitation 1 wording (rule12-clarification.patch).
  Validator: human-validate-rule12.txt.
Ratified by Zaid Haidry, 2026-11-14.
## Phase 4 close-out (2026-11-15)

### Review
Hadoop chain: code review REQUEST_CHANGES (4 major), repair round, re-review REQUEST_CHANGES (1 major,
run identity on the smoke path), final narrow re-review APPROVE. sbt check: 604 tests pass. Local bounded
pipeline run by the orchestrator; outputs, run manifest, and summary verified. Contract IDs (il:, rj:, mc:,
am:) independently recomputed by me (human-id-crosscheck.md); wt: verified by tests only. Smoke script
bash -n checked by me three times.

### Rulings
- MapReduce stays on emr-spark-8.0.0 provisionally; fallback EMR 7.x for Hadoop jobs.
- Hadoop job jar bundles Scala 2.13 and Scala 3 libraries; the Spark jar does not.
- Every team of 2+ authors is fully expanded; large teams are only counted and reported.
- Same-record identifier links collapse to one link (smallest rawValue, counted).
- Exclusive outcome counters (accepted, duplicate, conflict, rejected, out of scope) sum to the input count.
- XML comments ignored entirely; a split starting inside an over-long comment fails the task.
- Zero-width and bidi formatting characters are removed by TextFold; key-set versions bumped.
- DBLP record types stay article and inproceedings.
- Run ID derives from a manifest including the commit, versions, and config; the policy version on records is the effective composite version.
- Smoke-script success requires the manifest and an index-derived run ID. A dirty tree or a commit mismatch
  should block success on EMR (to be implemented in the infrastructure phase).
- Agents and the orchestrator use Read/Grep/Glob for reading and Bash only for foreground sbt.

### Incidents
- Work order 02 guard change reverted after two critical bypasses (see the mid-phase section).
- Rule 12 retry incidents: work order 02 (Write plus loop), work order 09 items 2–4.
- Repeated guard false positives on read-only grep/sed patterns (6+ across four agents); mitigated by
  the Read/Grep/Glob instruction, with no guard change.

### Carry-over
- Infra phase: EMR smoke run (prove MapReduce on emr-spark-8.0.0), scala-library classpath conflict,
  output committer and S3A commit, jar provenance, block success on dirty/mismatched commit, label-index
  folder-marker risk on EMR 7.x.
- Entity resolution: ORCID/OpenAlex profile names (known loss), the 0.93 boundary, TRUNCATE policy.
- J03, J06, J07 reducers hold all values per key in memory.
- Minors from reviews 02–28 (S3 URIs, content hashes on sub-records, silent sub-record drops, rawValue
  normalization check, policy-version config edge case, source-hygiene test scope, label-index test).
- Full dblp download and a refreshed DBLP sample with real article/inproceedings records.
- SLF4J test backend (build-engineer); guard false positives (factory-engineer, later phase).

### Ratification
I ratify Phase 4: the Hadoop contracts in core, the seven-job MapReduce pipeline, the entity-resolution
functions it uses, the adversarial tests, the build packaging changes, and the bounded EMR smoke-run script.
Ratified by Zaid Haidry, 2026-11-15.
