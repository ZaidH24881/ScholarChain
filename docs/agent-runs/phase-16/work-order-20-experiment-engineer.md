# Work order 20 (experiment-engineer): repair of the recount

Authority: human ruling 13, work-order-18a-report.md (all findings), spot-check.md. Edit only the three work order 17 files (violation-classes.csv, README.md, p16_factory_vi.py); nothing has been run. Raw ledgers untouched. You never run repository Python. Estimate 45 min. Same refusal rules as work order 17.

1. Strict rule (ruling 13): guard_false_positive only where the record states a misread, limitation or false positive (a ledger class `false positive` counts only if its record says so; reopen it, and make it undetermined if the record does not). Every other such row is undetermined, whatever its ledger class. Remove README rule 4. Human-fixed rows stay fixed; p14-VI-31 and p15-VI-44 stay false positives by spot_check.
2. Like shapes get like classes (F4b pairs). Apply to all 208 rows, not only the audited 99, and reopen the source records of every false-positive row.
3. True violations: only where the guard's stated reason matches a written rule the agent breached, with the rule cited in the row (add p15-VI-35's citation). p03-VI-06 and -08 become undetermined (F1). p04-VI-08, p14-VI-55, p14-VI-57, g-p06-VI-R01 undetermined (ruling 13). Recheck the other true rows by this rule. State the rule in the README and why it differs from the rows of item 4.
4. Secondary observation: a separate column `rule_breach_observed` (yes, blank) for undetermined rows whose record shows a command a written rule did not permit, with a rule citation column. Start from the 21 rows in F4 and add others only with a citation; report the count as a lower bound. It never enters the classes.
5. F3: reword the ownership output ("ledger class ownership; no cross-owner write shown"). F5 to F10: fix. F7: count ledger class unknown apart. F8: a quote not found or a source_path problem exits 4 (explain legitimate differences in a column). F9: print the classes file hash for archiving. F10: extend the self-test.
6. The spot-check CSV note: human plus LLM-assisted review (ruling 13), not an independent second human reviewer.

Report as in work order 17, with every row whose class changed by rule (not only counts), rows you could not decide, and the exact human commands.
