# Factory spot-check (human, received 2026-11-25 about 00:17Z)

Human's words, verbatim:

> Factory spot-check (record as spot-check.md): checked 76 of the 144 sampled rows (rows 69-144, with a second reviewer); rows 1-68 and the 13 gap rows not checked. Findings: rows 113 (p14-VI-31, labelled false positive) and 139 (p15-VI-44, guard misread "in" as a path) are guard false positives, and row 137 (p15-VI-24, guard refused every shell command) is a guard malfunction (I-13) — none should count as an ownership violation caught. Rows 135, 136, 138 (p15-VI-04/14/34) quote only a table row number: weak evidence. All other checked rows consistent. Required: split "ownership violations caught" into true violations prevented / guard false positives / guard malfunctions and recount every VI row by that rule in a new derived file (raw ledgers untouched); state the sample error rate (3 misclassified + 3 weak of 76).

## Orchestrator notes (not the human's words)

- Rates from the counts: misclassified 3/76 = 3.9%; weak evidence 3/76 = 3.9%; either 6/76 = 7.9%.
- The sample is every tenth row of the sorted ledger (human-sheet.md section 4). Only the second part, rows 69 to 144, was checked, so the 76 are not a random sample of the ledger, and the rate is not an estimate for rows 1 to 68 or the 13 gap rows.
- Second reviewer (human ruling 13): an AI assistant (Claude, in a separate chat, seeing only the printed sample rows, no repository access). This is a human plus LLM-assisted review, not an independent second human reviewer. The assistant could not open the source records.
- Ruling 13 fixes the recount rule: strict false positives, and undetermined for the four `sed -i` rows.
- Ledger class as committed: p14-VI-31 `false positive`; p15-VI-24 `other`; p15-VI-44 `ownership`; p15-VI-04, -14, -34 `other`. So of the three, only p15-VI-44 carries a class the spot-check contradicts. The other two are errors only in that they count in the total of the metric `violation_caught`. The human's count of 3 is reported as given, with this note.
- The raw ledgers (tag phase-16-raw, 04c0341) are not edited. The recount is work order 17.
