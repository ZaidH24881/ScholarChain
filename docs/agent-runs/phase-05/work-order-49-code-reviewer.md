# Phase 5, work order 49: final review of er-v3 and the work order 48 control-plane batch

- **Owner:** `code-reviewer` (read-only)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-22 item 3, rulings-23
- **Return:** `APPROVE` or `REQUEST_CHANGES`, with verified findings, a severity for each, and the owning agent for each.

## Part A: er-v3 (work orders 45, 46, and 47)

### Read first

- `docs/agent-runs/phase-05/rulings-22.md`
- `docs/agent-runs/phase-05/work-order-46-entity-resolution-engineer.md`
- `docs/agent-runs/phase-05/work-order-45-46-report.md`
- `docs/agent-runs/phase-05/work-order-47-report.md`

### Source to review

Under `modules/entity-resolution/src/`:

- `policy/ScoringPolicy.scala`, `PolicyVariant.scala`, and `MatchPolicy.scala`
- `evaluation/AdjudicationReuse.scala`, `Predictions.scala`, `EvaluateGoldMain.scala`, and `AdjudicationOverlay.scala`
- `review/ReviewQueueMain.scala`, around line 506
- the matching test suites, including `AdjudicationReuseSuite`, `PolicyVariantSuite`, `PolicyVariantEvaluationSuite`, and `LeakageGuardSuite`

Also review the core config change in `modules/core/src/main/resources/scholarchain-reference.conf` (policy-version) and its tests.

### Check

1. **The homonym rules and features are gone from every production decision under er-v3.** No production path can reach the er-v2 variant, and a config that names er-v2 is refused.
2. **er-v2 can only be reproduced through evaluation.** It must be byte-identical to the work order 43 pin.
3. **Reuse is sound.** The cross-policy hash substitutes only the `policyVersion` label. Model, prompt, eligibility, and score must all match. Each outcome below must be counted and must never be silently accepted:
   - evidence mismatch;
   - missing decision;
   - ineligible pair;
   - duplicate;
   - foreign pair.
4. **No gold-label leakage into matching code.** `EvaluateGoldMain` is evaluation-only; matching code does not read `gold/`.
5. **No rft or blocking key-set version bump.** The Hadoop run ID is unchanged.
6. **The tests would fail if the behaviour broke.**
7. **The work order 47 numbers follow from the code.** Pay particular attention to the explanation of the 14 vs 3 newly eligible pairs.

## Part B: control-plane batch (work order 48)

### Read first

- `docs/agent-runs/phase-05/work-order-48-factory-engineer.md`
- `docs/agent-runs/phase-05/work-order-48-report.md`
- `docs/agent-runs/phase-05/work-order-48-diff.patch`: the full `git diff` against HEAD `59ec7df` of the seven files. Note any hunk that does not belong to work order 48.
- `docs/agent-runs/phase-05/work-order-48-validator.txt`: the full validator run. It reports 345 passes, 0 failures, and hooktest 158/0.
- The current files: `.claude/hooks/guard-dangerous.sh`, `guard-paths.sh`, `verify-tests-ran.sh`, `validate-agent-files.sh`, `tests/hooktest.sh`, `CLAUDE.md`, and `docs/agents.md`.
- Phase 4 history: `docs/agent-runs/phase-04/review-01-report.md`, `docs/agent-runs/phase-04/rulings-03.md`, and `docs/agent-runs/phase-04/human-gate.md`.

### Check: human requirement (rulings-23)

**No existing block probe or block test was weakened.**

- Using the diff, list every removed or changed line in `validate-agent-files.sh` and `tests/hooktest.sh`. Confirm that each existing deny expectation is still present with rc=2, or explain the change.
- Assess the side-effect relaxation, under which `rg "terraform apply(" path` now passes.

### Check: item 4 (the `plain_search_parens` fast path)

Try to construct a bypass, and reason it through for both bash 3.2 and zsh 5.9. Cover:

- substitution in each quoting form;
- `;`, `&`, `|`, newlines, and carriage returns;
- redirects;
- here-strings;
- process substitution;
- brace and glob expansion in unquoted text;
- `=` and `~` expansion, for example zsh `=cmd` expansion and `~user`;
- `@`, `%`, `+`, and `,` in unquoted text;
- options such as `rg --pre`, `--pre=x`, `-z`, and `--search-zip` (does `-z` run decompressors?);
- quote-state confusion;
- Unicode;
- length limits.

Pay special attention to:

- zsh `=word` expansion when `=` is in the allowed unquoted set;
- `grep`/`rg` options that read files or run programs.

### Check: item 1 (the concurrency lock)

Look for:

- races;
- lock leaks on every exit path;
- `ps` parsing;
- fail-closed behaviour;
- false refusals that could loop.

### Check: the fail-closed traps

Confirm that the EXIT trap cannot turn a deny into an allow, and does not break the allow path.

### Check: newline segments, literal system-binary paths, and the `rg` options

Confirm that these are strictly stricter.

### Check: documentation

`CLAUDE.md`, `docs/agents.md` control rule 6, and limitations 1, 10, 15, and 16 must match the code. No other constitutional text may have changed silently.

## Rules

Read-only. Use Read, Grep, and Glob. Do not write any files.

## Report

- The verdict.
- Findings, each with file:line, severity, evidence, and owner (`entity-resolution-engineer`, `factory-engineer`, or `domain-engineer`).
- The block-probe audit table: probe, before, after.
- A list of items for the human's decision.
