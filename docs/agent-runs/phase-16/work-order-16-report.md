# Work order 16 report (condensed by the orchestrator from the agent's hand-back)

STATUS: BLOCKED-ON (work order 17 results; human ruling on refusals.md row 27; review). Owner: documentation-engineer.
Files: docs/evaluation-draft.md (edited), docs/evaluation-summary-draft.md (new).

- Work order numbers against the CSVs: no mismatch. `claims_kept` 48/94 has interval [0.3522, 0.6808], claim support [0.3491, 0.6709]; both shown.
- Beyond the work order: run-a fails 3 packaged thresholds (exact value, abstention, verified claim rate), run-b 2 (exact value, verified claim rate). 5 of 18 answered runs state none of their gold values; neither q04 answer gives the count asked for. The CONFLICTING claim (run-b q14 c4) is 21 against -21 in the evidence, gold 21 (direction difference is inference). Three removed claims name a malformed identifier `orcid:0001-7698-7794`; three others failed R3. Two gold matches look accidental (inference). One of three q06 paths has length 3 with shortest 2.
- Record conflict, stated in the draft: answers-score.txt says Phase 9 execute runs 1 to 4; plan.md and the WO 06 report say 2 to 4.
- Hand counts, not script output: removed claims by first rule (R9 21, R10 14, R4 6, R3 3, R5b 1, R8 1), 21 of 59 matched numbers without field name, 5 of 18, 2 VERIFIED and 16 PARTIALLY_SUPPORTED, 20 of 30 runs with claims.
- Not verified: links; p16_answers.py not opened; rater blindness and single rater from statements; key-leak check result not in records read; groups 1, 2, 3, 5, 6, 7 numbers in the summary come from the draft, not rechecked. Neither file was re-read in full.
- PENDING-WO17: evaluation-draft.md lines 3, 567-576, 588, 601, 614; summary lines 3 and 13.
- Refusals: none. Disclosure: refusals.md row 27.
