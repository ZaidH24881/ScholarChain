# Phase 5, work order 46: make er-v3 (homonym-free) the default policy, and reuse v2 decisions in evaluation

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-22
- **Territory:** `modules/entity-resolution/src/**` only

## Read first

- `docs/agent-runs/phase-05/rulings-22.md`, including the orchestrator note on reusing the cache key
- `docs/agent-runs/phase-05/rulings-21.md`
- `docs/agent-runs/phase-05/work-order-43-report.md` (the homonym inventory and the variant)
- `docs/agent-runs/phase-05/work-order-44-report.md`
- `docs/agent-runs/phase-05/work-order-45-domain-engineer.md`, and its report if present. Core now packages `policy-version = er-v3`.
- Under `src`:
  - `policy/MatchPolicy.scala`
  - `policy/PolicyVariant.scala`
  - `policy/ScoringPolicy.scala`
  - `policy/FeatureCatalog.scala`
  - `ResearcherFeatures.scala`
  - `evaluation/*`
  - `adjudication/Adjudication.scala`
  - `adjudication/AdjudicationPrompt.scala`
  - the policy, evaluation, and adjudication tests

## Findings from work order 45 (domain-engineer)

The core config change has landed: `policy-version = "er-v3"`. Inside entity-resolution, these places must move to er-v3:

- **Version and fixtures:**
  - `ScoringPolicy.scala:37`, `Version = "er-v2"`, enforced at `MatchPolicy.scala:144`;
  - `ScoringPolicySuite:14`;
  - `PolicyFixtures:19`.
- **Tests that pin er-v2** (as decision policy or cache-key policy). Update each, or keep it pinned to the er-v2 evaluation variant when that is the intent:
  - `MatchPolicySuite:226`
  - `PredictionsSuite:47,53`
  - `PolicyVariantSuite:75-96`
  - `PolicyVariantEvaluationSuite:85-115`
  - `AdjudicationSuite:98,258,393,584,652,666`
  - `AdjudicationClientSuite:206,580`
  - `AdjudicationOverlaySuite:31`
- **Main code that mentions er-v2:**
  - `PolicyVariant.scala`
  - `EvaluateGoldMain.scala:48,52`
  - `ReviewQueueMain.scala:506`. This is a history note about the frozen v4 queue; keep it accurate.
- **Frozen gold artifacts** that record er-v2: do not change them.

**Hadoop constraint:** do **not** bump `ResearcherFeatures.FeatureSetVersion` (`rft`) or any blocking key-set version. Those versions feed Hadoop's composed record policy version and run ID. er-v3 must ignore the homonym features at decision time.

## Required changes

### 1. er-v3 is the default policy

- Set `ScoringPolicy.Version = "er-v3"`. It must match core.
- The default decision path becomes homonym-free:
  - **Rules:** `DBLP_HOMONYM_DISTINCT` and `DBLP_PERSON_KEY_EQUAL` are removed from er-v3's rule set.
  - **Features:** `name.homonym_both_present` and `name.homonym_conflict` contribute nothing. Either leave them out of er-v3 decisions, or keep computing them for provenance but never use them. State which you chose.
  - **Weights and thresholds:** all other weights and thresholds are unchanged. The `name.homonym_conflict` weight leaves er-v3.
- `MatchDecision.provenance.policyVersion` reads `er-v3`.
- **Keep er-v2 reproducible.** The frozen queue's provisional columns were produced by er-v2, and the leakage finding needs er-v2 and the ablation.
  - Keep a way to re-decide under er-v2: for example, `PolicyVariant.ErV2` as an evaluation-only variant, while the old `er-v2-ablate-homonym` variant is retired or kept.
  - Choose a design and document it. The evaluation must still be able to produce:
    - er-v2 frozen;
    - er-v2 re-decided;
    - er-v3 re-decided (the new default).
- **Feature sets.** If the researcher feature set must change, version it (for example `rft-v3` or a new supplementary version).
  - Hadoop computes `rft` features. Do **not** change `modules/hadoop`.
  - If Hadoop's precomputed features include homonym keys, er-v3 must ignore them at decision time, not require Hadoop changes.
  - Report how you handled this.

### 2. Reuse v2 adjudication decisions in the er-v3 evaluation

See the rulings-22 orchestrator note.

Add the option to `EvaluateGoldMain` for `--predictions redecide`, with the default policy er-v3. The overlay may then reuse v2 decisions for an er-v3-eligible pair only if **all** of the following hold:

1. the er-v3 request for that pair, rendered with `er-adj-prompt-v2`, has the **same input hash** as the v2 decision's recorded content hash, meaning the evidence is identical, including `score`;
2. the prompt version is the same (`er-adj-prompt-v2`);
3. the model is the same (`claude-haiku-5-5`);
4. the pair is LLM-eligible under er-v3.

How mismatches are handled:

- **Policy version:** the summary's policy version (`er-v2`) may differ. Record it, for example as `reused_across_policy=er-v2->er-v3`.
- **Eligible pair, but the evidence differs or there is no decision:** the pair stays UNRESOLVED and is counted (`no_matching_decision`).
- **Decision for a pair that is not er-v3-eligible:** count it and ignore it. Do not refuse.

Report the counts: `reused`, `evidence_mismatch`, `no_decision` (expected to include the 3 newly eligible pairs), and `ineligible_ignored`.

Keep the existing strict overlay behaviour unchanged for frozen er-v2 scoring.

### 3. Tests (synthetic; each must fail without the change)

- er-v3 never fires the homonym rules or uses the homonym features.
- er-v3 decisions carry `policyVersion = er-v3`.
- Re-deciding under er-v2 still reproduces the er-v2 pinned fingerprint from work order 43, or an updated equivalent pin with justification.
- Reuse succeeds only when the input hash, prompt, and model all match.
- An evidence mismatch stays unresolved.
- A missing decision stays unresolved.
- Ineligible decisions are ignored and counted.
- Production paths (`ReviewQueueMain`, `AdjudicationMain`) now use er-v3 and never select er-v2.
- `LeakageGuardSuite` passes.

## Standing instructions

- **Reading and searching.**
  - Use Read with offset and limit, plain `find`/`ls`, and `rg -F -n`.
  - `rg` patterns may contain only letters, digits, and `: / - _ .`, and must search one file or directory at a time.
  - Never use parentheses, spaces, `>`, `|`, or quotes in a pattern.
  - Never use `head`, `tail`, `cat`, `sed`, `awk`, pipes, redirects, `;`, `&&`, `cd`, or globs.
- **sbt.**
  - Allowed: `entityResolution/test`, `entityResolution/testOnly`, `hadoop/test`, and `scalafmtCheckAll`. Run each bare, in the foreground, with timeout 600000.
  - Not allowed: `sbt fmt`, `runMain`, `AdjudicationMain`, or the full `sbt check`.
  - If sbt moves to the background, stop and report `BLOCKED-ON`.
- **Data.** Do not read gold labels or test labels. Never look for, read, or print an API key.
- **Refusals.** On any refusal, stop and report `BLOCKED-ON` with the verbatim message. A transient "no verdict" is not a refusal; retry once.
- **No API calls. Do not commit.**

## Report

- The design choices from items 1 and 2.
- The flags.
- The test results.
- `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full check, then work order 47 runs)`.
- `COMMANDS RUN`, listing every tool call.
