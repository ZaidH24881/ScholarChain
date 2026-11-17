# Phase 5, work order 18: ORCID disagreement is REJECT, not CONFLICT; regenerate the review queue if strata change

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-16
- **Territory:** `modules/entity-resolution/**` only.

## Read first

1. `docs/agent-runs/phase-05/rulings-08.md`, item 3: the policy ruling.
2. `docs/agent-runs/phase-05/work-order-17-entity-resolution-engineer.md` and `docs/agent-runs/phase-05/work-order-17-report.md`: what exists now.
3. `modules/entity-resolution/src/main/scala/scholarchain/entityresolution/policy/MatchPolicy.scala`, `ExactIdentifiers.scala`, `MatchPath.scala`, the review package, and `MatchPolicySuite.scala`.
4. `modules/entity-resolution/gold/review-queue-v1.provenance.json` and `LABELING-GUIDE.md`.

## Current state

- Code is formatted by the human (`human-sbt-fmt-2.txt`).
- The orchestrator ran `entityResolution/test`: 160 of 160 passed.
- The orchestrator ran the full `sbt check`: success at 02:54:22.

## Standing instructions

- **Reading and searching.** Use the Read tool. The only other shell commands allowed are `ls`, `find`, and `rg -F` with simple patterns.
  - **Never use `(`, `)`, `>`, or `==>` in a pattern.**
  - Use one command per call. Do not chain with `;` or `&&`, and do not use pipes or redirects.
- **sbt.** Run only narrow tasks, bare, with no `cd` prefix, in the foreground, with timeout 600000. The working directory is already the repository root.
  - Allowed: `sbt -batch entityResolution/test`, `sbt -batch "entityResolution/testOnly ..."`, `sbt -batch scalafmtCheckAll`, and `sbt -batch "entityResolution/runMain scholarchain.entityresolution.review.ReviewQueueMain ..."`.
  - No `sbt fmt`.
  - The human is installing the scalafmt CLI so the format-on-edit hook works. If `scalafmtCheckAll` still fails, fix formatting by hand. If you cannot, stop and report.
  - **No full `sbt check`.**
  - If the harness moves sbt to the background, do not poll it. Stop and report `BLOCKED-ON` with the task ID.
- **Refusals.** On any refusal, stop and report `STATUS: BLOCKED-ON` with the verbatim refusal. Do not retry.
  - A transient "classifier gave no verdict" error is not a refusal. You may retry the same call once, unchanged.
- **Other limits.**
  - No agent writes gold labels. Every label and notes cell stays empty.
  - Files under `target/` are read-only.
  - Do not commit. No credentials. No network.

## Required change (rulings-08 item 3)

1. **Different validated ORCIDs.**
   - Two mentions with different validated ORCIDs are **REJECT**, not CONFLICT. This is strong negative evidence.
   - Give it its own reason code, for example `ORCID_DISAGREEMENT`.
   - Record the match path as exact ID.
   - Apply it ahead of score bands and deterministic accepts. Different ORCIDs must never be accepted, adjudicated, or merged.
   - Decide and document the case where a shared other identifier exists (for example the same OpenAlex author ID) while the ORCIDs differ. That is an authoritative contradiction about the same entity, so it is CONFLICT under item 2.
2. **What CONFLICT means.** CONFLICT is reserved for authoritative identifiers that contradict each other about the same entity. Examples:
   - one mention carrying two different ORCIDs;
   - one ORCID mapped to two different OpenAlex author IDs;
   - the equivalent within a work: one work carrying two DOIs that disagree, if that is currently treated as a conflict.

   Review every CONFLICT path in `MatchPolicy` against this definition and adjust it. List each one in the report with its rule.
3. **Exact-ID conflicts never merge.**
4. **Work-side analogue.**
   - Two works with different DOIs are currently `W_EXACT_ID_REJECT`, with two `W_CONFLICT` rows. Apply the same principle: a disagreement between two distinct records is REJECT; a contradiction within one entity is CONFLICT.
   - State what changed, if anything.
5. **Tests in `MatchPolicySuite`, or a new suite.** Each must fail without the change.
   - Different ORCIDs with a score in the accept band give REJECT with the new reason code.
   - Different ORCIDs with a score in the LLM band give REJECT and are not adjudication-eligible.
   - One mention carrying two ORCIDs gives CONFLICT.
   - One ORCID mapped to two OpenAlex author IDs gives CONFLICT.
   - A shared ORCID with no contradiction still gives ACCEPT.
6. **Versioning.**
   - Bump the policy version, for example to `er-v2`, if the decision semantics change.
   - The configured `entity-resolution.policy-version` lives in `core`'s `scholarchain-reference.conf`, which `domain-engineer` owns. If `ScoringPolicy.Version` must equal it, do not edit core. Instead, choose one of these and explain the choice:
     - (a) keep `er-v1` and record the rule change in the queue provenance and the guide, or
     - (b) report `BLOCKED-ON domain-engineer` for the config bump.

     Prefer (a) only if it is honest about the change.
7. **Regenerate the queue.**
   - Re-run the generator on the same run root. If any row's stratum changes, the queue must be regenerated. Expect `R_CONFLICT` rows to move to an ORCID-reject stratum.
   - Keep the `er-split-v1` split rule unchanged. Pair IDs and split assignment come from the pair, not the stratum.
   - Keep the sampling seed. If you change stratum names or quotas, version the queue as `review-queue-v2` and keep v1 untouched, or replace v1 and say so. Prefer v2.
   - Report the old and new per-stratum counts, how many rows changed, and how many pair IDs are the same in both.
8. **Documentation.** Update `LABELING-GUIDE.md` and the provenance file for the new reason code and the meaning of CONFLICT.

## Done criteria

- `sbt -batch entityResolution/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- The queue is regenerated and its counts are verified with the Read tool. Every label cell is empty.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check and code review pending)`.
- `COMMANDS RUN` lists every tool call.
