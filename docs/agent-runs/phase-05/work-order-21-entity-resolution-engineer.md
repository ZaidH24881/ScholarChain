# Phase 5, work order 21: fix `SAME_WORK_DISTINCT_POSITIONS`, match policy version `er-v2`, regenerate the queue as v3

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-16
- **Authority:** rulings-09 items 1, 2, and 4
- **Territory:** `modules/entity-resolution/**` only

## Read first

1. `docs/agent-runs/phase-05/rulings-08.md` and `docs/agent-runs/phase-05/rulings-09.md`.
2. `docs/agent-runs/phase-05/work-order-18-entity-resolution-engineer.md` and `docs/agent-runs/phase-05/work-order-18-report.md`. The second covers the defect, under "Risk raised by the agent".
3. `docs/agent-runs/phase-05/work-order-20-domain-engineer.md` and `docs/agent-runs/phase-05/work-order-20-report.md`. Core now packages `entity-resolution.policy-version = "er-v2"`.
4. The current code: `policy/MatchPolicy.scala`, `ScoringPolicy.scala`, `FeatureCatalog.scala`, `SupplementaryFeatures.scala`, the review package, `MatchPolicySuite.scala`, `OrcidDisagreementSuite.scala`, `ReviewQueueSuite.scala`, `gold/review-queue-v2.provenance.json`, and `gold/LABELING-GUIDE.md`.

## Where `er-v1` still appears

Work order 20 lists every remaining `er-v1` hit in `work-order-20-report.md`, under "Consumer inventory" → "Entity-resolution, to update in work order 21". Use that list.

Leave these as they are:

- The v1 queue provenance. It is historical.
- The core wire samples and core fixtures. They are not yours.

## Required change

### 1. Fix the defect (rulings-09 item 1)

- `SAME_WORK_DISTINCT_POSITIONS` fires only when both conditions hold:
  - the two mentions are from the **same source dataset**;
  - they have **different author positions** on the same work.
- Use the real dataset and position values from the mentions or features. Do not infer them from the work ID alone.
- If either value is absent, the rule does not fire. Absent means no evidence.
- Required tests (each must fail without the change):
  - the OpenAlex–Crossref same-person case: the same DOI work, both at position 0, sharing an ORCID. It must not be rejected and must not be a CONFLICT. It should be ACCEPT via the shared ORCID;
  - the same dataset with different positions on the same work: still REJECT;
  - the same dataset with the same position: the rule does not fire;
  - different datasets with different positions: the rule does not fire. State what decides that case instead;
  - missing position or dataset: the rule does not fire.
- Check whether any other deterministic rule has the same flaw, meaning it compares only work IDs or only names across sources. Report each one you find. Fix only `SAME_WORK_DISTINCT_POSITIONS` unless another fix is needed to keep a test honest. If you find others, list them under `RISKS` for a human ruling.

### 2. Match the policy version (rulings-09 item 2)

- Set `ScoringPolicy.Version` to `er-v2`, matching core.
- Remove or retire the `er-v1-rules-2` rules-revision workaround, so `MatchDecision.provenance.policyVersion` reads `er-v2`.
- Keep the provenance history in the queue file: v3 `supersedes` v2, and v2 already supersedes v1.
- Update the tests that pin the version.

### 3. Regenerate the queue as v3 if any strata change (rulings-09 item 1)

- Use the same run root as before, `run-725dd1e580431baee4b60d47c123bb71`.
- Keep the seed, the sample domain, and the `er-split-v1` rule. Keep pair IDs wherever possible.
- Labels stay empty.
- Leave v1 and v2 untouched.
- In the report, include:
  - old and new per-stratum counts (selected/available);
  - rows that changed stratum;
  - added and dropped rows;
  - the number of pair IDs shared with v2;
  - the calibration/test counts;
  - whole-slice decision counts before and after, by path. Pay particular attention to `R_DETERMINISTIC_REJECT` and to exact-ID accepts.
- If no stratum changes, still regenerate. The policy version changes the decision run ID. Report the outcome.

### 4. Documentation

- Update `LABELING-GUIDE.md` for the version and the rule fix.
- State in the guide that once review approves, the queue is frozen. After labelling, later policy changes are evaluated against the frozen labels and do not regenerate the queue (rulings-09 item 4).

## Standing instructions

- **Reading and searching:** use the Read tool, plus single read-only `ls`, `find`, or `rg -F` commands.
  - Patterns must never contain `(`, `)`, `>`, or `==>`.
  - One command per call. No `;`, no `&&`, no pipes, no redirects, no `cd`.
- **sbt:** narrow tasks only, run bare, in the foreground, with timeout 600000. Allowed:
  - `sbt -batch entityResolution/test`
  - `sbt -batch "entityResolution/testOnly ..."`
  - `sbt -batch scalafmtCheckAll`
  - `sbt -batch "entityResolution/runMain scholarchain.entityresolution.review.ReviewQueueMain ..."`
- **Not allowed:** no `sbt fmt` and no full `sbt check`. If the harness moves sbt to the background, do not poll it; stop and report `BLOCKED-ON` with the task ID.
- **Refusals:** on any refusal, stop and report `BLOCKED-ON` with the verbatim refusal. A transient "classifier gave no verdict" error is not a refusal; you may retry once, unchanged.
- **Gold labels:** no agent writes gold labels.
- **Data and repository:** `target/` is read-only. Do not commit.

## Done criteria

- `entityResolution/test` and `scalafmtCheckAll` pass after your last change.
- The queue is regenerated and verified with Read.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check and combined code review pending)`.
- `COMMANDS RUN` lists every tool call.
