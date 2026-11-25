# Work order 02 report (experiment-engineer), condensed by the orchestrator

STATUS: BLOCKED-ON human (freeze commit, then runs). Created experiments/scripts/p16_er.py. Never run or parsed. Three refusals (refusals.md rows 7 to 9).

- **No sbt needed:** predictions exist as exports: er-v3 `target/er-decisions/slice-er-v3-adjv2`; er-v4 `target/er-decisions/exp-a-er-v4-adjv2`. `redecide` now gives er-v4 only. Both are outside Git; `derive` reads only committed raw.
- er-v4 used the experiment A Hadoop run root; pair IDs should match (inference from 28 of 28 masked tables); gaps print as NO_DECISION and MISSING.
- **Labels:** the committed labeling TSV holds corrected labels: 111 same, 64 different, 18 unsure, 89 unlabelled (282). Pre-correction: 116/59/18. Decided 175 (86 test, 89 calibration); all 10 unsure test rows are works. The committed TSV hash (552105ba...) differs from review-queue-v4.frozen (fa96ea7e...); inference: it now holds labels.
- **Corrections favour the policy:** all five were among the seven test false negatives of the first evaluation (phase-05/work-order-32-report.md). An agent flagged them, the human decided; only disagreements were re-examined. The test split was scored repeatedly in Phase 5, and er-v3 was adopted after those results.
- Strata without a decided test row are excluded and listed. Work matching effectively unevaluated; labels partly rely on DBLP disambiguation; one annotator.
- Phase 5 test precision had no observed error, so bootstrap gives zero width; Wilson printed too. Headline should be AUTHOR_MENTION.
- Human commands (after the freeze commit; label literal `20261124t233000z`): see the agent report; repeated in the human checklist.
