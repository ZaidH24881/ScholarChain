# Phase 7, work order 02: loadable scalar keys and metadata in load manifests (Phase 6 carry-over m4, contract half)

Owner: `domain-engineer`
Issued by: orchestrator, 2026-11-17
Territory: `modules/core/**` only.

## Standing instructions (Phase 7)

Read `docs/agent-runs/phase-07/standing-instructions.md` first. In short:
- Reading: Read, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple literal patterns: no backslashes, parentheses, `$`, `>`). No pipes, no redirects.
- Bash: only narrow sbt tasks, run bare in the foreground with timeout 600000, for example `sbt -batch core/test`, `sbt -batch fmt`, `sbt -batch scalafmtCheckAll`. **Never the full `sbt check`.** One sbt at a time. No process tools.
- Edits: Write or Edit only.
- A refusal ends that line of work; report it verbatim and do not retry it in another form.
- Do not commit.

## Background

The Phase 6 review (`docs/agent-runs/phase-06/work-order-06-review-report.md`, minor m4; ruling `docs/agent-runs/phase-06/rulings-03.md`, item 3) found that the Spark `DYNAMODB` manifest names the struct field `window` (a `YearWindow`) as the sort key of six logical tables (`researcher-metrics`, `components`, `communities`, `community-membership`, `researcher-bridges`; see `modules/spark/src/main/scala/scholarchain/spark/Export.scala` around lines 500-570), and that the `S3_VECTORS` metadata fields (`Export.VectorMetadataFields`: `summaryKind`, `subjectIds`, `window`, `templateVersion`, `evidenceIds`) include the same struct. Neither a DynamoDB key nor S3 Vectors metadata can hold a struct. A DynamoDB key must be a string, number, or binary scalar of 1 to 1,024 bytes for a sort key; S3 Vectors metadata values are string, number, boolean, or list, with 2 KB of filterable metadata per vector (`docs/agent-runs/phase-07/service-limits.md`).

The human's standing instruction for Phase 7: **the DynamoDB sort key and S3 Vectors metadata must use loadable scalar fields, not structs; loaders decide "changed" by the logical content hash, never the file hash.**

The records themselves (`ResearcherMetrics`, `Component`, `Community`, `CommunityMembership`, `ResearcherBridge`, `PathHop`, `SemanticSummary`, and so on in `AnalyticsRecords.scala` and `Records.scala`) carry `window: YearWindow` and do not carry the window name. They stay as they are.

A second fact the storage loaders need: the `DYNAMODB` and `S3_VECTORS` entries are Parquet today. The storage module is plain JVM code with no Parquet or Spark dependency, and must not get one. Spark will therefore export the tables of these two manifests as loader-ready JSON Lines (`FileFormat.JsonLines`, one core-JSON record per line, decodable with the record's `ReadWriter`). The `S3` manifest keeps Parquet; `NEPTUNE` keeps `CSV_NEPTUNE_OPENCYPHER`. Spark's half is the next work order; this order fixes the contract that it and storage follow.

## Required change

1. **Window key rule.** Add a stable scalar key for a `YearWindow`: one documented function, for example `WindowKey.of(w)`, giving a string such as `1900-2100` (four-digit, zero-padded start and end years, `-` separated), deterministic, and parseable back to the same `YearWindow`. Validate it in both directions. It is a key of the bounds, not of the window name, because records carry bounds only; say so in the scaladoc, and note the Phase 6 carry-over m5 (`RunSpec` does not yet require distinct window bounds) as the reason two named windows with equal bounds would share a key.
2. **Loadable attributes.** Define, in `core`, which attributes a loader may use, per record kind used in `DYNAMODB` and `S3_VECTORS` manifests:
   - the record's own **scalar** fields (string, integer, decimal, boolean), by name; and
   - a small, closed set of **derived scalar attributes** that a loader computes from the record: at least `windowKey` (string, from `window` by the rule above), `windowStartYear` and `windowEndYear` (integers). For `SemanticSummary`, whose window is optional, a derived attribute is absent when the window is absent.
   - For S3 Vectors metadata only, a field that is a list of strings (for example `subjectIds`) is also loadable.
   Structs (`window`, `provenance`), maps, and any non-string lists are never loadable. Give each loadable attribute its scalar type, so storage can map it to a DynamoDB attribute type and an S3 Vectors metadata type without guessing. Choose the shape (a table per `RecordKind`, a small enum of derived attributes, or similar) and document it.
3. **Manifest validation.** Tighten the `LoadManifest` validator so that:
   - `dynamoDb.partitionKey` and `dynamoDb.sortKey` each name a loadable **scalar** attribute of the entry's record kind (own or derived; never a list);
   - every `s3Vectors.metadataFields` entry names a loadable attribute of `SemanticSummary`, and is never the text field or the content-hash field (already distinct today);
   - every `DYNAMODB` and `S3_VECTORS` entry has format `JSONL`;
   - the existing rules stay.
   Because these rules reject manifests that `load-manifest-v2` accepted, introduce **`load-manifest-v3`** and drop `v2` from the supported versions. That follows the repair-03 precedent: v2 was never consumed by any loader, exactly as v1 was not. Report this choice. Update the frozen wire example for the manifest and anything else that the version change touches.
4. **Logical hash for "changed".** Document on `LoadManifestEntry` (scaladoc only) that a loader decides whether a table changed by `logicalContentHash` together with `logicalHashVersion`, never by `fileContentHash`. No behavior change is needed here; if you find a contract-level helper that makes this hard to misuse (for example a method that compares two entries by logical hash and version), add it with a test.

## Tests (contract tests under `modules/core/src/test`, small, real value assertions)

- `WindowKey`: known values (for example 1900-2100 and 2022-2022), round trip, rejection of malformed keys.
- Validator: `window` as a sort key is rejected; `windowKey` is accepted; a list field as a DynamoDB key is rejected; `subjectIds` is accepted as vector metadata; `window` and `provenance` as metadata are rejected; a Parquet `DYNAMODB` or `S3_VECTORS` entry is rejected; `load-manifest-v2` is rejected as unsupported; a valid v3 manifest of each target round-trips through JSON.
- Derived attributes: for one record of each kind with a window, the derived values equal the record's bounds and key.

## Done criteria

- `sbt -batch core/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`. Note that the Spark module will not satisfy v3 until the next work order; if `sparkAnalytics` no longer compiles, or its tests now fail, because of this change, say exactly where (file and line), so the orchestrator can route it. Do not edit `modules/spark/**`.
- List every new or changed type and function with its signature, every loadable attribute per record kind, and the new schema version, so the Spark and storage work orders can cite them. `COMMANDS RUN` lists every tool call.
