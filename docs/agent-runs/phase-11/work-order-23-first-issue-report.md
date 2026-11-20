# Phase 11, WO 23 first-issue report (domain-engineer). Archived and summarized by the orchestrator, 2026-11-20.

STATUS: BLOCKED-ON (refusal; nothing changed).

**Refusal:** `rg -n "LoadManifest\(" .../modules .../tests`. This is the known banned-character false positive. It was not retried. See `rulings-interpretation-01.md` for the verbatim message.

**Design findings** (read-only; adopted for the re-issue):
1. Schema versions have only a major part. A minor bump, `load-manifest-v3.1`, needs `RecordKind.family`'s `-v[0-9]+$` match (SchemaVersions.scala:72) to accept an optional `.N`. The supported versions become {v3, v3.1}.
2. Decoding is strict: every field is required and unknown keys are rejected. The codec must branch on version. In v3 the new fields are absent, decode to None, and are not written. In v3.1 they are required. Add a v3.1 frozen example and keep the v3 one.
3. Adding fields breaks positional constructors and patterns in spark and storage. An 8-argument companion `apply` overload would keep them compiling, but this needs a usage search that uses only fixed strings.
4. Proposed v3.1 validation: `runId` equals `provenance.runId`; counts are ≥ 0; the count for the manifest's own target equals the sum of its entries' `rowCount`. Possibly a run-status enum.
5. Storage-timeout conflict. Settled by the orchestrator in `rulings-interpretation-01.md` I-1. Candidate maxima: the three per-call timeouts at 300000; `retry.max-delay-ms` at 60000; `retry.total-deadline-ms` at 3600000.
6. Planned keys: `services.query.max-records` (default 100, range [1, 1000]); `services.http.read-timeout-ms` (proposed default 10000, range [1, synchronous deadline]).

Files read: the WO 23 inputs, ConfigOmissionAdversarialSuite, RuntimeConfig, RuntimeConfigValidation, ConfigLoader, scholarchain-reference.conf, LoadManifest.scala, SchemaVersions.scala, Json.scala, and wire/load-manifest.json.
