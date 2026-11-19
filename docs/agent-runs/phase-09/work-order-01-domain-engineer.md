# Phase 9, work order 01: claim verification statuses

Owner: `domain-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/core/**` only.

Read `docs/agent-runs/phase-09/standing-instructions.md` and `docs/agent-runs/phase-09/rulings-01.md` (item 1) first. Process rules (carried from Phases 6–8):
- Reading: Read, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple literal patterns: no backslashes, parentheses, `$`, `>`, `|`, `*`). No pipes or redirects.
- Bash: only narrow sbt (`sbt -batch core/test`, `sbt -batch "core/testOnly scholarchain.core.X"`, `sbt -batch fmt`, `sbt -batch scalafmtCheckAll`), bare and in the foreground, timeout 600000, one at a time. Never the full `sbt check`.
- Edits: Write or Edit only.
- No process tools. 8 GB RAM.
- A refusal ends that line of work: report it verbatim and do not retry.
- Do not commit.

## Required

1. Replace the `VerificationStatus` values with exactly the spec's four (`docs/spec/project-spec.md` line 1546): `VERIFIED`, `PARTIALLY_SUPPORTED`, `UNSUPPORTED`, `CONFLICTING`.
2. Update the `AnswerClaim` validation rules:
   - a `VERIFIED` claim cites at least one evidence ID;
   - a `PARTIALLY_SUPPORTED`, `UNSUPPORTED`, or `CONFLICTING` claim must state its `uncertainty`, which replaces today's `UNCERTAIN` rule.
   Keep every other rule.
3. The wire values change, so bump the `AnswerClaim` record schema version and every record schema that embeds it (at least `AnswerResponse`) under the `RecordKind` versioning rules you already use. Decide whether v1 stays readable, and justify it. No v1 claims are persisted anywhere yet.
4. Update the core fixtures and serialization tests, and add a feature test for each new rule that fails without the change.
5. Change nothing else.

## Done criteria

- `sbt -batch core/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- The report gives:
  - the new schema versions and the read-compatibility decision;
  - the exact validation rules;
  - every changed file;
  - `COMMANDS RUN`, listing every tool call.
