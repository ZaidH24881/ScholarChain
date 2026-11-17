# Phase 5, work order 20: bump `entity-resolution.policy-version` to `er-v2`

- **Owner:** `domain-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-16
- **Authority:** rulings-09 item 2
- **Territory:** `modules/core/**` only

## Background

`docs/agent-runs/phase-05/work-order-18-report.md` describes an entity-resolution rule change: ORCID disagreement is now REJECT, and CONFLICT has a narrower meaning. A second change, the `SAME_WORK_DISTINCT_POSITIONS` fix, follows in work order 21.

The configured policy version is `er-v1` in `modules/core/src/main/resources/scholarchain-reference.conf`. `entity-resolution-engineer` checks that `ScoringPolicy.Version` equals that configured value. That module will be updated to `er-v2` in work order 21, right after this one.

## Required change

1. Set `entity-resolution.policy-version = "er-v2"` in the packaged `scholarchain-reference.conf`. Update any core test fixtures and assertions that pin `er-v1` for this key. Do not weaken any test.
2. **Find every consumer of the policy version outside core** (read-only; do not edit those files). Use `rg -F` on `er-v1` and `policy-version` across `modules/` and `tests/`. Report each hit, including:
   - whether it is part of Hadoop's effective composite policy version, the run manifest, or the run ID;
   - how the Hadoop run ID or record `policyVersion` would change;
   - any test outside core that pins `er-v1`, with its owner.
3. **Keep the change minimal.** Do not change `config-version`, validation, or any other key.

## Standing instructions

- **Reading and searching:** use the Read tool, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple patterns). Patterns must not contain `(`, `)`, `>`, or `==>`. One command per call: no `;`, no `&&`, no pipes, no redirects.
- **sbt:** narrow tasks only, run bare, in the foreground, with timeout 600000.
  - Run: `sbt -batch core/test`, `sbt -batch hadoop/test`, and `sbt -batch scalafmtCheckAll`.
  - **Do not run `entityResolution/test`.** It is expected to fail until work order 21 matches the version.
  - No `sbt fmt`. No full `sbt check`.
  - If the harness moves sbt to the background, do not poll it. Stop and report `BLOCKED-ON` with the task ID.
- **Refusals:** on any refusal, stop and report `BLOCKED-ON` with the verbatim refusal.
  - A transient "classifier gave no verdict" error is not a refusal. You may retry once, unchanged.
- Do not commit.

## Done criteria

- `core/test`, `hadoop/test`, and `scalafmtCheckAll` all pass after your last change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (entity-resolution-engineer version match and full sbt check pending)`.
- Include the consumer inventory from item 2.
- `COMMANDS RUN` lists every tool call.
