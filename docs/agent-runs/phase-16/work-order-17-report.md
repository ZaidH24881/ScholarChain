# Work order 17 report (condensed by the orchestrator from the agent's hand-back)

STATUS: BLOCKED-ON human (run the script), then review. Nothing executed; self-test not run. Refusals: none.
Files: experiments/p16-factory/derived/violation-classes.csv, experiments/p16-factory/derived/README.md, experiments/scripts/p16_factory_vi.py. Raw ledgers unchanged.

- Unscripted line counts: 208 rows (176 + 6 + 26). guard_false_positive 136, undetermined 51 (one has ledger value unknown), true_violation_prevented 11, guard_malfunction 10. Basis: source_record 164, ledger_class 38, spot_check 6. The agent says every cited source record was read in full (about 8 minutes by clock).
- True rows: p03-VI-01, -06, -08; g-p04-VI-02.3; p13-VI-07; p14-VI-11, -12, -13, -57; g-p06-VI-R01; p15-VI-35. By ledger class: other 8, ownership 2 (both `sed -i`), secret or state 1. No true row shows a cross-owner write.
- Main judgement: README rule 4 (a named read or search refused as an execution or write counts as a false positive), most of ledger class `other`. The records do not label them so.
- Rule overlap: where an agent broke a pattern rule and the guard misread the text, a recorded misread or known limitation is a false positive, a recorded breach only is undetermined. A strict reading would move rows to true.
- Fixed rows kept undetermined: by source, p15-VI-04 would be a false positive; p15-VI-14 and -34 do not decide.
- Malfunction includes p14-VI-45 and p15-VI-06, 08, 12, 18, 19, 20, 22, 23, 24. One row can stand for several refusals; counted as 1.
- Quotes were typed by hand; the script warns on a miss and does not stop.
