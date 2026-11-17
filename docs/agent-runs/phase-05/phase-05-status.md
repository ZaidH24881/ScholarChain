# Phase 5 status: entity resolution (orchestrator; living document)

- **Last updated:** 2026-11-17, after work order 52. **Final state:** every work order is done, and the phase is waiting for human ratification.
- **Commits:** nothing has been committed. The human commits the accepted phase.

## Final state (after work order 52)

**Waiting for:** human ratification of work orders 45–52 together (rulings-25 item 5). After that, a fresh session (constitutional change) and the human's commit.

| Gate | Result | Evidence |
|---|---|---|
| Full `sbt -batch check` (after work order 46, the last source change) | core 420, entityResolution 293, hadoop 118, contracts 4, adversarial 47; 0 failed. `.claude/.last-test-run` is newer than every source and build file; checked with `find -newer` after work order 52, no output. | `work-order-45-46-report.md` |
| Agent-system validator (after work order 52, run by the orchestrator) | 449 shell-level passes, 0 failures; hooktest 296 passed, 0 failed | `work-order-52-validator.txt` |
| er-v3 code review (work order 49, Part A) | Clean | `work-order-49-report.md` |
| Control-plane reviews (work orders 49 and 51) | Deny-only confirmed. No block probe weakened. The open gaps are documented as carry-overs (rulings-25). | `work-order-49-report.md`, `work-order-51-report.md` |
| Work order 52 (text only) | Not reviewed (rulings-25 item 4). Validator 0 failures. | `work-order-52-factory-engineer.md`, `work-order-52-cumulative-diff.patch` |
| Archived evaluation outputs (H9) | Run 1 reproduces the headline exactly | `work-order-47-run1/2/3-*.txt` |

### Work orders 50 to 52

| WO | Owner | Subject | Status |
|---|---|---|---|
| 52 | factory-engineer | Text-only corrections: "in every spelling" claim, `time -p` example, uncited evidence in limitation 10, `dependency-updater.md:3`, carry-overs in limitation 17 | Done. No hook code changed. The orchestrator re-ran the validator: 449/0 and 296/0. |

(Work orders 50 and 51 are in the table below.)

### Rulings 25

| 25 | Final Phase 5 change. H1 accepted. H2 confirmed: control rule 9's rerun does not apply when the only blocker is the orchestrator's full check. H3–H5 and the out-of-scope notes are carry-overs (limitations 10 and 17). Work order 52 is text only, with no review. Ratify work orders 45–52. |

### Control-plane carry-overs (documented in limitations 10 and 17; the file-tool fence is the primary control)

- **Wrappers hide the command word.** `nice -n N`, `timeout -s SIG N`, `stdbuf`, `noglob`, `nocorrect`, `-`, `coproc`, `exec -a`, `command -p`, `time -p`, and `find -exec` hide it from three checks: the search-option checks, the executable-location check, and the script-location check.
- **zsh forms the scan misses.** It does not see these:
  - glob qualifiers inside a here-string read by a shell;
  - wildcard command words in `() { … }`, in `function f { … }`, and after `repeat N`.
- **ugrep.** It is unconfirmed whether abbreviated long options are accepted. `--format-open` is unknown and not refused.
- **awk scan cost.** The cost is roughly quadratic in input length, against a 20 s hook timeout. Whether a timeout fails open has not been measured.
- **zsh alias expansion.** zsh expands aliases in non-interactive shells.
- **`git grep -O`.** It is not checked.
- **`markTestRun` marker text.** It says "sbt check" even when `markTestRun` runs alone. Owner: build-engineer.
- **Stop-hook lock.** The lock-takeover race is open.
- **Tests.** They cannot fully tell a crash from a deny, although the new cases do check the message.
- **Stop hook crash trap.** There is no crash trap in the Stop hook.

### Files for the human to commit

All of these are uncommitted (`git status`). Commit them **after** ratification.

**Control plane (constitutional; work orders 48, 50, and 52):**

- `CLAUDE.md`
- `docs/agents.md`
- `.claude/hooks/guard-dangerous.sh`
- `.claude/hooks/guard-paths.sh`
- `.claude/hooks/verify-tests-ran.sh`
- `.claude/hooks/validate-agent-files.sh`
- `.claude/hooks/tests/hooktest.sh`
- `.claude/agents/`:
  - `build-engineer.md`
  - `dataset-engineer.md`
  - `dependency-updater.md`
  - `domain-engineer.md`
  - `entity-resolution-engineer.md`
  - `hadoop-engineer.md`
  - `rag-engineer.md`
  - `service-engineer.md`
  - `spark-engineer.md`
  - `storage-engineer.md`
  - `test-engineer.md`

**Build:**

- `build.sbt`
- `project/Versions.scala` (Anthropic SDK 3.4.0, from work order 28)

**Core, modified:**

- `modules/core/src/main/resources/scholarchain-reference.conf`
- `modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala`
- `modules/core/src/main/scala/scholarchain/core/config/ScholarChainConfig.scala`
- `modules/core/src/test/resources/scholarchain-no-hadoop.conf`
- `modules/core/src/test/scala/scholarchain/core/config/EntityResolutionConfigSuite.scala`

**Core, new:**

- `modules/core/src/test/scala/scholarchain/core/config/AdjudicationConfigSuite.scala`

**Entity resolution: `modules/entity-resolution/`, modified:**

- Gold files: `gold/review-queue-v4.labeling.tsv` (the human's labels)
- Main sources, under `src/main/scala/scholarchain/entityresolution/`:
  - `NameNormalizer.scala`
  - `adjudication/`: `Adjudication.scala`, `AdjudicationPrompt.scala`, `AdjudicationRequest.scala`, `Adjudicator.scala`
  - `evaluation/`: `EvaluateGoldMain.scala`, `Evaluation.scala`, `GoldSet.scala`, `Predictions.scala`, `SamplingDesign.scala`
  - `policy/`: `MatchPolicy.scala`, `ScoringPolicy.scala`
  - `review/`: `LabelJoin.scala`, `ReviewQueueMain.scala`
- Test suites, under `src/test/scala/scholarchain/entityresolution/`:
  - `NameNormalizerSuite`
  - `adjudication/AdjudicationSuite`
  - `evaluation/`: `EvaluationSuite`, `PredictionsSuite`
  - `policy/`: `MatchPolicySuite`, `OrcidDisagreementSuite`, `PolicyFixtures`, `ScoringPolicySuite`
  - `review/`: `LabelJoinSuite`, `ReviewQueueSuite`

**Entity resolution, new:**

- Gold files: `gold/review-queue-v4.frozen`
- Resources: `src/main/resources/scholarchain/entityresolution/adjudication/prompt-er-adj-prompt-v2.txt`
- Main sources, under `src/main/scala/scholarchain/entityresolution/`:
  - `adjudication/`: `AdjudicateMain.scala`, `AdjudicatorSelection.scala`, `CostModel.scala`, `SdkTransports.scala`
  - `evaluation/`: `AdjudicationOverlay.scala`, `AdjudicationReuse.scala`
  - `policy/PolicyVariant.scala`
  - `review/`: `AdjudicationMain.scala`, `QueueScope.scala`
- Test suites, under `src/test/scala/scholarchain/entityresolution/`:
  - `adjudication/AdjudicationClientSuite`
  - `evaluation/`: `AdjudicationOverlaySuite`, `AdjudicationReuseSuite`, `PolicyVariantEvaluationSuite`
  - `policy/PolicyVariantSuite`
  - `review/QueueScopeSuite`

**Human-owned:**

- `docs/spec/instructor-approvals.md`

**Phase record:** every untracked file under `docs/agent-runs/phase-05/`. This covers:

- the rulings, work orders, and reports;
- the cost ledger;
- the evidence files: archived run outputs, diffs, validator outputs, and `human-*.txt`;
- this status file.

It also includes the `*-prompt.md` and summary files the human placed there (`adjudication-done-prompt.md`, `final-review-report.md`, `er-v3-evaluation-report.md`, `work-order-51-report-summary.md`, `rulings-26-prompt.md`, and others). Include them at the human's discretion.

**Do not commit:** `target/`. This includes the raw adjudication outputs in `target/er-adjudication-v4-run*/` and the corrected gold join in `target/er-eval-v4-corrected/`. These are build output and are excluded by `.gitignore`. The archived evaluation text in `docs/agent-runs/` is the durable record. If the human wants the adjudication decisions JSONL kept, a later work order must archive it.

## Remaining steps to close the phase (historical plan; superseded by "Final state" above)

1. **Work order 48, `factory-engineer` (running).** Phase-close control-plane batch, covering four items:
   1. SubagentStop/Stop concurrency fix in `verify-tests-ran.sh`: the hook never starts sbt while another sbt is running.
   2. Role-file tool lists matched to the tools agents actually have (Grep and Glob were missing in this session).
   3. Accurate `sbt check` description in `CLAUDE.md` and `docs/agents.md`, including `verifyJdkGuard`, plus the one-sbt practice.
   4. The guard's `(` false positive on read-only `rg`/`grep` patterns. It is fixed only if the fix is provably safe; otherwise it is documented. This needs block and allow probes, and confirmation that no existing block probe is weakened.

   The human has asked for item 4 explicitly. It is in work order 48. If the final report shows it was not done, a follow-up `factory-engineer` work order adds it, with block and allow probes.

   The validator `bash .claude/hooks/validate-agent-files.sh` must report 0 failures.
2. **Work order 49, `code-reviewer`.** Final review of:
   - the er-v3 code: work orders 45 and 46, and the evaluation in work order 47;
   - the work order 48 batch. This review must specifically confirm that no existing guard block probe was weakened, and must re-check every Phase 4 bypass.
3. **The orchestrator records the results here.** If the review returns `REQUEST_CHANGES`, the orchestrator routes the repairs, re-runs the full check if source changed, and re-reviews.
4. **Stop for human ratification.** This is a constitutional change, so it also needs a fresh session. The human then commits.

## Headline metrics: er-v3 with adjudication v2

Source: work order 47. Test split, researcher identity.

| Basis | Precision | Recall | F1 | Coverage | Unresolved |
|---|---|---|---|---|---|
| Weighted | 1.0000 | 0.4902 | 0.6579 | 0.8232 | 0.1768 |
| Unweighted | 1.0000 | 0.5686 | 0.7250 | 0.7176 | 0.2824 |

- **Unweighted confusion:** tp 29, fp 0, tn 30, fn 2, unresolved 24.
- **Test errors (2 FN):**
  - `erp:2002bbc8…`: ORCID disagreement, labelled `same`.
  - `erp:32c9fd00…`: Pu Chen vs Pengju Chen.
- **LLM_ADJUDICATED path (test):** 15 rows; 7 accepts, all correct; 8 abstains.
- **Adjudication contribution under er-v3:** recall +0.176 (weighted), coverage +0.071, no new errors.
- **Work resolution:** effectively unevaluated. The test split has 1 decided work pair; the other work pairs are `unsure`.
- **Calibration sensitivity (analysis only):** the suggested accept threshold is 0.60. The configured thresholds are unchanged: accept 0.93, reject 0.35, LLM band [0.65, 0.93).

## Leakage finding: the DBLP homonym number (rulings-21, rulings-22)

Test split, all paths, weighted precision / recall:

| Policy | Without adjudication | With adjudication v2 |
|---|---|---|
| er-v2 (uses the homonym number) | 1.000 / 0.430 | 1.000 / 0.605 |
| er-v3 (homonym-free, adopted) | 1.000 / 0.315 | 1.000 / 0.490 |

- **Cost of the homonym rules being removed:** −0.115 weighted recall (−0.098 unweighted). Precision is unchanged.
- **Effect on the deterministic path:** all 7 test deterministic accepts depended on the homonym rules.
- **Caveat:** the human's labels partly relied on DBLP disambiguation, so neither policy's metrics are fully independent.

## Costs (`cost-ledger.md`)

| Run | Cost (USD) |
|---|---|
| v1 adjudication | 0.0188206 |
| v2 adjudication | 0.0293104 |
| **Phase 5 total** | **0.0481310** |

About $24.95 remains under the $25 cap. No other API or AWS spend has been recorded.

## Work orders

| WO | Owner | Subject | Status |
|---|---|---|---|
| 01 | entity-resolution-engineer | ER subsystem and review queue | BLOCKED-ON (samples too small, 41 pairs) |
| 02 | domain-engineer | ER config contract | Accepted (full check; reviewed in work order 05) |
| 03 | domain-engineer | `llm-max-calls` integer repair | Accepted (full check; reviewed in work order 05) |
| 04 | build-engineer | Test-timing proposal | COMPLETE (read-only) |
| 05 | code-reviewer | Review of 02 and 03 | APPROVE (3 minor findings, routed to work order 10/11) |
| 06 | hadoop-engineer | P1a poll interval | Accepted (reviewed in work order 09) |
| 07 | test-engineer | P1b poll interval | Accepted (reviewed in work order 09) |
| 08 | build-engineer | P3 logging and JDK 17 guard | Accepted (reviewed in work order 09) |
| 09 | code-reviewer | Review of 06 to 08 | APPROVE (2 minor findings, carried over) |
| 10 | domain-engineer | Strict integers | BLOCKED-ON (`(` false positive) |
| 11 | domain-engineer | Strict integers (re-issue of 10) | Accepted (full check; reviewed in work order 14) |
| 12 | dataset-engineer | DBLP slice preparation script | COMPLETE (`bash -n`) |
| 13 | code-reviewer | Review of the slice script | APPROVE (4 minor findings, carried over) |
| 14 | code-reviewer | Review of 11 | APPROVE (1 minor finding, carried over) |
| 15 | hadoop-engineer | `--dblp-input` | BLOCKED-ON (`(` false positive) |
| 16 | hadoop-engineer | `--dblp-input` and `--config-file` | Accepted (full check; reviewed in work order 19) |
| 17 | entity-resolution-engineer | ER subsystem and queue v1 (re-issue of 01) | Accepted (full check) |
| 18 | entity-resolution-engineer | ORCID disagreement → REJECT; queue v2 | Accepted (full check) |
| 19 | code-reviewer | Review of 16 | APPROVE (5 minor findings, carried over) |
| 20 | domain-engineer | policy-version er-v2 | Accepted |
| 21 | entity-resolution-engineer | Same-work fix, er-v2, queue v3 | Accepted (full check) |
| 22 | code-reviewer | Combined ER review | REQUEST_CHANGES (repaired in work order 23) |
| 23 | entity-resolution-engineer | Queue v4 and repair bundle | Accepted (full check) |
| 24 | code-reviewer | Pre-freeze review | APPROVE (queue v4 frozen) |
| 25 | entity-resolution-engineer | Labelling-guide "same work" ruling | Accepted |
| 26 | entity-resolution-engineer | Post-labelling repairs | Accepted (full check; reviewed in work order 34) |
| 27 | domain-engineer | Adjudication config | BLOCKED-ON (`(` false positive) |
| 28 | build-engineer | Anthropic SDK 3.4.0 | Accepted (reviewed in work order 34) |
| 29 | entity-resolution-engineer | Adjudication client | Accepted (reviewed in work order 34) |
| 30 | domain-engineer | Adjudication config (re-issue of 27) | Accepted (reviewed in work order 34) |
| 31 | entity-resolution-engineer | Partial-label weights | Accepted (reviewed in work order 34) |
| 32 | entity-resolution-engineer | Label join and evaluation (before corrections) | COMPLETE |
| 33 | entity-resolution-engineer | Re-run after the label corrections | COMPLETE |
| 34 | code-reviewer | Review of 26, 28 to 31, and the evaluation | APPROVE (12 minor findings) |
| 35 | domain-engineer | Prices > 0 when calls are enabled | Accepted (full check) |
| 36 | entity-resolution-engineer | Pre-run hardening and `--queue` | Accepted (full check) |
| 37 | entity-resolution-engineer | Score the LLM path | BLOCKED-ON (`(` false positive) |
| 38 | entity-resolution-engineer | Overlay (re-issue of 37) | BLOCKED-ON (`(` false positive) |
| 39 | entity-resolution-engineer | Overlay (second re-issue) | Accepted (full check) |
| 40 | entity-resolution-engineer | v1 scoring: all-abstain finding | COMPLETE |
| 41 | entity-resolution-engineer | Diagnosis and prompt v2 | Accepted (full check) |
| 42 | entity-resolution-engineer | Prompt v2 edit (no DBLP suffix) | Accepted (full check) |
| 43 | entity-resolution-engineer | Homonym ablation variant | Accepted (full check) |
| 44 | entity-resolution-engineer | v2 scoring, injection review, ablation | COMPLETE |
| 45 | domain-engineer | policy-version er-v3 | Accepted (full check) |
| 46 | entity-resolution-engineer | er-v3 default and v2 reuse | Accepted (full check) |
| 47 | entity-resolution-engineer | er-v3 headline evaluation | COMPLETE |
| 48 | factory-engineer | Phase-close control-plane batch (all 4 items, including the `(` fix) | Done. The agent ended BLOCKED-ON when its own last search was refused. The orchestrator then captured the diff (`work-order-48-diff.patch`) and the validator run: 345 passes, 0 failures, hooktest 158/0. |
| 49 | code-reviewer | Final review of er-v3 and work order 48, including the block-probe audit | REQUEST_CHANGES. Part A (er-v3) is clean. Part B weakened no block probe. Found 2 critical zsh-only guard bypasses that existed before this batch (`=cmd`, glob qualifier `e:`) and 4 minor findings. Rulings in `rulings-24`. |
| 47 (archive) | orchestrator | Regenerated work order 47 outputs, no API calls (H9) | Done: `work-order-47-run1-er-v3-with-adjudication-v2.txt`, `-run2-er-v3-without-adjudication.txt`, `-run3-er-v2-redecide.txt`. All three runs reported success. Run 1's totals match the headline exactly. |
| 50 | factory-engineer | Deny-only guard follow-up and text fixes | Done. The orchestrator re-ran the validator: 449 passes and 0 failures, hooktest 296 passed and 0 failed. Evidence: `work-order-50-report.md`, `-validator.txt`, `-cumulative-diff.patch`. |
| 51 | code-reviewer | Narrow review: is work order 50 deny-only, and is the text accurate? | REQUEST_CHANGES (resolved by rulings-25 and work order 52). Deny-only is confirmed and no probe was weakened. 2 major findings: `rg --pre` and the ugrep options still pass after wrappers such as `nice -n 5` and `stdbuf`; zsh forms are still open in here-strings, anonymous functions, `function f {`, and `repeat`. 3 minor findings. Awaiting the human's rulings H1–H5 (`work-order-51-report.md`). |

**Latest full `sbt check`** (after work order 46, run alone): core 420, entityResolution 293, hadoop 118, contracts 4, adversarial 47. No failures.

## Human rulings in this phase

The full text is in `rulings-01.md` to `rulings-22.md`.

| Ruling | Summary |
|---|---|
| 01 | Carry-overs accepted: 0.93 accept, LLM band [0.65, 0.93), 0.35 unresolved, absent profile names, TRUNCATE unsupported. Prompt and schema live in ER resources. Source-pipe false positive accepted. Reading rules set. |
| 02 | Narrow sbt for agents; the orchestrator runs the full check; one sbt at a time. Test-timing work. |
| 03 | P1a, P1b, and P3 approved. JDK 17 guard. P5 to P7 rejected. |
| 04 | `verifyJdkGuard` added to `check`. Domain repairs. Phase-close factory batch defined. DBLP slice data provided. |
| 05 | `(` refusal accepted as a false positive. DBLP slice plan A. Carry-overs. |
| 06 | Human ran `sbt fmt`. Script review. Manifest entry carried over. |
| 07 | Re-issue of work order 15. Home path accepted for local runs only. Record-type override fallback. |
| 08 | Different ORCIDs → REJECT; CONFLICT reserved for internal contradictions. Path stored as a reason code. |
| 09 | Same-work fix. er-v2. Freeze rule: once labelled, never regenerate. |
| 10 | Queue v4 with cross-source and same-work strata. "Same work" definition. Repair bundle. |
| 11 | Queue frozen. Guide "same work" ruling. Instructor adjudication guidance (key only from the human's shell, call limit, $25 cap). |
| 12 | Steps (a) and (b) in parallel with labelling. `gold/` closed to agents during labelling. |
| 13 | Standing rule: banned-character refusals are re-issued without asking. Trailing default field accepted. |
| 14 | Labelling done: 193 labelled, 175 decided. |
| 15 | Plan approved. Instructor approvals file created; the 170 minimum comes from public Teams-channel guidance. Freeze marker. |
| 16 | 5 label corrections; report before and after with the bias note. Thresholds unchanged. Factory batch approved. |
| 17 | Pre-run hardening. Dry-run settings (Haiku 5.5, $0.10/$0.50, 1024, $1.00). Queue scope. |
| 18 | The human runs `--execute` personally. `llm-max-calls` = 61. |
| 19 | One prompt iteration (v2), calibration-only assessment, scored once. Factory batch held. |
| 20 | Remove DBLP-suffix guidance and strip suffixes from LLM evidence. Balanced wording. |
| 21 | Score v2. Ablate the homonym number as a leakage check. |
| 22 | Adopt er-v3. Reuse v2 decisions. Headline is er-v3 + v2. Findings accepted. Then the factory batch, the final review, and ratification. |
| 24 | Work order 49 rulings. H1/H7: deny-only work order 50 (`=cmd`, zsh glob qualifiers, wildcard command words, program-running search options). H6 plus text fixes in the same work order. H2/H3/H5/H8 accepted. H4: limitation 16 accepted; carried over: lock race, crash-vs-deny tests, Stop-hook crash trap. H9: work order 47 outputs regenerated and archived. Then validator, narrow review, and ratification of 45–50. |
| 23 | Work order 48 must cover the `(` false positive, with block and allow probes and no weakened block probe. If it does not, add a follow-up work order. Keep this status file. Then work order 49 and ratification. No commit. |

## Gold set

- **Queue:** v4, frozen. Checksums in `human-queue-v4-sha256.txt`. Marker: `gold/review-queue-v4.frozen`.
- **Size:** 282 rows. 193 labelled; 175 decided (calibration 89, test 86). After the corrections: calibration 60 same / 29 different / 8 unsure; test 51 / 35 / 10.
- **Against the spec:** 175 decided against a spec of 200. The 170 minimum comes from the instructor's public Teams-channel guidance (`docs/spec/instructor-approvals.md`).
- **Label corrections:** 5, all in the test split, all `same` → `different` (`label-corrections.md`).

## Open carry-overs

**For the next phase owner:**

- **Hadoop:** the `recordedPath` fix in `Settings.scala:147-152` (rejects carry the absolute path). This is required before any S3 or EMR run.
- **Entity resolution:** the generic-title work rule (`WORK_TITLE_YEAR_AUTHORS_EQUAL`). This is required before any scale-up run.
- **Rules that contradict the "same work" definition:** preprint DOI vs published DOI, shared arXiv ID with a different DOI, conference vs journal accepts, and `same_work` comparing IDs only.
- **Domain:** a `MatchDecision` match-path field.
- **Minor findings from reviews:**
  - work order 09: `verifyJdkGuard` log line; `extra` precedence test;
  - work order 13: four slice-script findings;
  - work order 14: overflow-message wording;
  - work order 19: five LocalBoundedPipeline findings;
  - work order 34: the cost estimate is not a strict bound; no SdkTransports test; outputs written only at the end and the budget is per run; latent Jackson split; frozen marker hard-coded to v4; file name `AdjudicateMain`.
- **Manifest:** a `local_slices` entry for the DBLP slice.
- **Hadoop and build:** the SLF4J test backend and other Phase 4 carry-overs.

**Findings documented and accepted (rulings-22 item 2):**

- 2 calibration false negatives from v2 adjudication.
- An injection-review evidence gap: 2 of 31 accepts were checked against raw records.
- 14 pairs that became LLM-eligible under er-v3 have no v2 decision. Three of them are in the test split.

**Process:**

- The SubagentStop concurrency issue is addressed in work order 48.
- The scalafmt CLI was not on PATH for the format hook. The human was installing it.
- The GitHub MCP token returned 401.
