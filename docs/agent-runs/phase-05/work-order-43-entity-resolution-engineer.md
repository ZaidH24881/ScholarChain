# Phase 5, work order 43: homonym-number ablation for the evaluation (code only)

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-21, items 2 and 3
- **Territory:** `modules/entity-resolution/src/**` only

## Goal

Add a way for the evaluation's **redecide** path to re-decide the frozen queue under an ablated version of policy `er-v2`. The ablation disables every rule and feature that uses the DBLP homonym number. It makes no API calls and does not change the production policy.

## Read first

- `docs/agent-runs/phase-05/rulings-20.md` (orchestrator note 1)
- `docs/agent-runs/phase-05/rulings-21.md`
- `docs/agent-runs/phase-05/work-order-42-report-and-v2-dry-run.md`
- Under `src`:
  - `policy/MatchPolicy.scala`, including its deterministic rules such as `DBLP_HOMONYM_DISTINCT` and the same-homonym accept
  - `policy/ScoringPolicy.scala`
  - `policy/FeatureCatalog.scala`
  - `policy/SupplementaryFeatures.scala`
  - `ResearcherFeatures.scala`, including `name.homonym_both_present` and `name.homonym_conflict`
  - `NameNormalizer.scala`
  - `evaluation/Predictions.scala` (`redecide`)
  - `evaluation/EvaluateGoldMain.scala`
  - `LeakageGuardSuite`

## Required change

1. **Inventory.** List every place where the DBLP homonym number affects a decision. Cover:
   - deterministic rules, both accept and reject;
   - scored features and their weights;
   - supplementary features;
   - name-similarity inputs;
   - anything else you find.

   Also say whether blocking keys (computed in Hadoop and used to generate candidates) depend on the number. If they do, the ablation cannot remove that effect, so report it as a limitation. Do not change Hadoop.
2. **Ablated variant.** Add an explicitly named policy variant, for example `er-v2-ablate-homonym`, that:
   - disables every homonym-number deterministic rule;
   - treats every homonym-derived feature as **absent**, so it contributes no score term, rather than as 0 or 1;
   - leaves everything else identical: thresholds, weights, the other rules, and bands.

   Requirements:
   - The default `er-v2` decisions must be **byte-identical** to before. Add a test.
   - The variant is reachable only through evaluation. Add an `EvaluateGoldMain` flag, for example `--policy-variant ablate-homonym`, accepted only with `--predictions redecide`.
   - Matching and production code (`ReviewQueueMain`, `AdjudicationMain`, scoring defaults) must not select the variant.
   - Output lines must name the variant. Label every metric line, for example `POLICY_VARIANT=er-v2-ablate-homonym`.
   - The variant's decisions carry the variant name as `policyVersion`, so they are never mistaken for er-v2.
3. **Adjudication overlay.**
   - The overlay must refuse when combined with the ablated variant, because the v2 decisions were made under er-v2 eligibility.
   - Report the ablation **without** LLM adjudication.
   - Also report how many test pairs change LLM eligibility under the ablation: newly eligible, and no longer eligible.
4. **Tests** (synthetic fixtures; each must fail without the change):
   - A pair decided by `DBLP_HOMONYM_DISTINCT` under er-v2 is not decided by that rule under the ablation.
   - The same-homonym deterministic accept is disabled.
   - Homonym features are absent from the score.
   - Default er-v2 output is unchanged.
   - The flag is refused without `--predictions redecide` and with the overlay.
   - `LeakageGuardSuite` passes.

## Standing instructions

**Allowed commands:**

- Read, with offset and limit.
- Plain `find <dir> -type f` and `ls <dir>`.
- `rg -F -n`, only with patterns made of letters, digits, and `: / - _ .`, on one file or one directory.

**Not allowed:**

- Parentheses, spaces, `>`, `|`, or quotes in patterns.
- `head`, `tail`, `cat`, `sed`, `awk`, pipes, redirects, `;`, `&&`, `cd`, or globs.

**sbt:**

- Allowed: `entityResolution/test`, `testOnly`, and `scalafmtCheckAll`, run bare in the foreground with timeout 600000.
- Not allowed: `sbt fmt`, `runMain`, the full `sbt check`, and `AdjudicationMain`.
- If sbt moves to the background, stop and report `BLOCKED-ON`.

**Data:**

- Do not read gold or test labels.
- Never look for, read, or print an API key.

**Refusals:** on any refusal, stop and report `BLOCKED-ON` with the verbatim message. A transient "no verdict" is not a refusal; retry once.

**No API calls. Do not commit.**

## Report

- The inventory from item 1.
- The variant definition.
- The exact flag.
- Test results.
- `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full check, then work order 44 runs)`.
- `COMMANDS RUN`, listing every tool call.
