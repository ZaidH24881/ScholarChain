# Phase 4 work order 04: domain-engineer (repair of work order 01)

Owner: domain-engineer. Paths: `modules/core/**` only.

## Context

Work order 01 (`docs/agent-runs/phase-04/work-order-01-domain-engineer.md`) is `STATUS: FAILED`. Its uncommitted changes are in `modules/core`. Report: `docs/agent-runs/phase-04/work-order-01-report.md`. Rulings: `docs/agent-runs/phase-04/rulings-01.md`, items 2 and 4 apply. All work order 01 constraints still apply (additive only; strict decoding, validators, stable IDs, golden fixtures, contract tests; provenance; no Hadoop/AWS/HTTP deps in core).

Orchestrator verification of the failure: `sbt -batch check` (2026-11-14) failed at core Test compile with 5 errors in `HadoopContractSuite.scala` lines 174-178: `value normalize is not a member of String` on `DblpKey.normalize(...)` (`DblpKey` resolves to a String, likely a name clash). The WireContractSuite completeness test is also expected to fail because `match-candidate.json`, `identifier-link.json`, and `reject.json` are missing.

## Tasks

1. Fix the `HadoopContractSuite` compile errors (resolve the `DblpKey` name clash correctly; do not weaken the tests).
2. Ruling 2: compute the three missing IDs (MatchCandidate, IdentifierLink, Reject) with the project's own ID functions inside a Scala test (or test helper) run through sbt. Freeze the three wire examples under `src/test/resources/wire/` with those IDs, and keep a known-answer test that asserts the ID function reproduces each frozen ID. Report the three ID values exactly.
3. Ruling 4: remove the rule that teams over 500 produce no pairs. Every team of two or more authors is expanded into n(n-1)/2 pairs. Large teams are only counted and reported; the reporting threshold stays in configuration. Remove `max-pair-expansion-team-size` and any `SKIPPED_OVERSIZE`-style suppressing behavior, or make them non-suppressing, as you judge, consistent with the ruling. Update config, reference.conf, enums, and tests accordingly, with a feature test that fails if suppression returns.
4. Do every check inside Scala tests run through sbt. Do not run inline shell or interpreter computations (no python, awk, or filtered pipelines). If a hook or permission refuses any call, stop and report `BLOCKED-ON` with the verbatim refusal (control rule 12).
5. Run `sbt check` after the last change and paste the result lines. Do not commit.

## Report

Your role file's report contract, plus: the three computed IDs; the final list of new types, record kinds, schema versions, config keys with defaults, and wire fixtures; and exactly what changed for ruling 4.
