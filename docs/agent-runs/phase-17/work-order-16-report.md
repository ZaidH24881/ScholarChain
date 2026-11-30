# Work order 16 report (documentation-engineer, pass 1), saved by the orchestrator

STATUS: COMPLETE. The agent received the orchestrator's edit-4 correction mid-run and applied it. Files modified, all owned by documentation-engineer:
- README.md
- docs/deliverables.md
- docs/demo-script.md

No source or build file was changed, so control rule 11 does not apply. No refusals.

## Edits
- **README.md:117 (row 1).** C1 PASS: the clone of 9ad911a4f822…, porcelain 0, Temurin 17.0.21, every alias step [success], 1991/1990/0/0/1 (skip: LocalRuntimeProbeSuite), identical to A1, 385 s, c1_exit=0. Cites c1-clean-check.txt 1-6, 19-77, 115-117, 426-439 and 1225-1231.
- **deliverables.md, C1 items** (cited as above):
  - :19 MET (C1 PASS);
  - :110 (step 1.7) MET, with the archived fallback marked as not used;
  - :190 MET (C1 PASS, full breakdown).
- **deliverables.md, Part 1 items** (human statement of 2026-11-30):
  - :55 MET, with the video URL PENDING;
  - :103 and :104 Part 1 recorded;
  - :116 and :126 Parts 1 and 2 recorded.
- **deliverables.md :138.** The video URL stays PENDING; URL and length NOT RECORDED.
- **deliverables.md :121 (step 2.3).** The offline half is `RagModelOutputAdversarialSuite` 0 failed, 21 total (C1:1113), status MET. This is an agent assumption: the row had no status cell, so the agent added one.
- **deliverables.md :197 (C2).** A forward reference, PENDING (C2), with no checksum or result.
- **demo-script.md:**
  - :49 (1.7) shows the C1 log, with the human's narration.
  - :51 (1.9) shows hadoop-002 `.evidence.job_history` (j01-j07 SUCCEEDED, json :29-100) and hadoop-001 `.run.cluster_state` TERMINATED_WITH_ERRORS (:100) and `.status` failed (:114).
  - :52 (1.10) shows spark-001 `.evidence.build` (:29-33) and `.evidence.durations_ms` (:34-49).
  - :55 (1.13) has the new narration.
  - :121-125 records that Part 1 was recorded with no AWS and that the video is Part 1 followed by Part 2.
- **JSON field names.** All five were checked with Read.

## Remaining PENDING
- Billing: README :399; final-report :30 and :116; deliverables :35, :84 and :179.
- C3: deliverables :54 and :195.
- C5: deliverables :132, :133, :137, :157 and :158.
- Video URL: deliverables :138, and the note in :55.
- C2: deliverables :197.
- deliverables :7 is the legend, not an item.

## Agent notes for pass 2
- final-report.md:28 and :92 still cite only the phase-15 clean clone (805 s). They should get C1 before C2.
- New relative links are not link-checked: c1-clean-check.txt and human-rulings.md from docs/; c1-clean-check.txt from README; ../releases/pipeline-runs/dev-exp-a-hadoop-001.json from demo-script.md. The agent read each target.

## Orchestrator spot-checks (passed)
- C1:1113 reads "RagModelOutputAdversarialSuite … finished: 0 failed, 0 ignored, 21 total".
- deliverables :121 and README :117 read as reported.
- git status shows only the three owned docs plus files under docs/agent-runs/phase-17/.

## Commands run (agent)
- Read: the work orders and reports, the C1 log ranges, the three pipeline JSONs, and deliverables, demo-script and human-rulings.
- Plain `rg -F -n` searches, some joined with `;`, with no pipes or loops.
- 17 edits.
- The final PENDING search.
