# Phase 5, work order 45: bump entity-resolution.policy-version to er-v3

- **Owner:** `domain-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-22, item 1
- **Territory:** `modules/core/**` only

## Background

Read these first:

- `docs/agent-runs/phase-05/rulings-22.md`
- `docs/agent-runs/phase-05/work-order-20-domain-engineer.md`, the earlier er-v1 → er-v2 bump. Follow the same pattern.

The new policy er-v3 is homonym-free. `entity-resolution-engineer` implements it in work order 46, right after this work order.

## Required change

1. **Set the packaged default.** In `scholarchain-reference.conf`, set `entity-resolution.policy-version = "er-v3"`. Add a one-line comment that cites rulings-22.
2. **Update the matching test resources.**
   - Update `scholarchain-no-hadoop.conf` and any core test fixture or assertion that pins the configured key's value.
   - Do not weaken any test.
   - Leave wire samples and fixtures that only carry `policyVersion` as a provenance value unchanged, as was done in work order 20.
3. **Change nothing else.** `config-version` stays 1, and no validation changes.
4. **Inventory consumers outside core (read-only).**
   - List every consumer outside core that will need er-v3.
   - Expected: the entity-resolution `ScoringPolicy.Version` check and its tests.
   - Hadoop should not be affected, as in work order 20. Confirm this.

## Standing instructions

- **Reading and searching.**
  - Use Read, plus plain `find`/`ls` and `rg -F -n`.
  - `rg` patterns may contain only letters, digits, and the characters `: / - _ .`.
  - No parentheses, spaces, `>`, `|`, or quotes in patterns.
  - No `;`, `&&`, pipes, redirects, `cd`, `sed`, or globs.
- **sbt.** Run only these, bare, in the foreground, with timeout 600000: `core/test`, `hadoop/test`, `scalafmtCheckAll`.
  - Do **not** run `entityResolution/test`; it is expected to fail until work order 46.
  - No `sbt fmt` and no full `sbt check`.
  - If sbt moves to the background, stop and report `BLOCKED-ON`.
- **Refusals.** On any refusal, stop and report `BLOCKED-ON` with the verbatim message. A transient "no verdict" is not a refusal; retry once.
- **Commits.** Do not commit.

## Done criteria

- `core/test`, `hadoop/test`, and `scalafmtCheckAll` pass.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (work order 46, then full check)`.
- Include the consumer inventory.
- `COMMANDS RUN` lists every tool call.
