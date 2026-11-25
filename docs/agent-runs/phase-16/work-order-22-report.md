# Work order 22 report (code-reviewer, condensed by the orchestrator)

VERDICT: APPROVE (6 minor; must fix before the run: none). Grep counts: 208 rows; false positive 82, undetermined 111, true 5, malfunction 10; rule_breach_observed 49.

- 82 false positives against source text: 79 supported (7 of them borderline, accepted), 1 unsupported (G1), 2 fixed by the human. Records opened by Read or by Grep of the relevant lines; some phase 3 and 4 reports were reused from the reviewer's earlier reading in the same context.
- True 5 of 5 acceptable, malfunction 10 of 10, the 60 changed rows all undetermined. More than 25 of 49 breach citations audited, supported except G3.
- Script: F3, F7 to F10 fixed by reading; `--run` should exit 0. Not executed; ledger pins, runtime and exact quotes not verified.

Disclose:
- G1: g-p04-VI-09.1 is a false positive in the file, but its record names only the trigger; by the README it should be undetermined (82 to 81).
- G2: p14-VI-17 and -18 undetermined, but "Fence limitation" read literally makes them false positives. With G1, the false-positive count is 81 to 84 depending on reading.
- G3: p15-VI-50 (yes) and p14-VI-55 (blank) are like orchestrator commands treated differently. The column is 48 without p15-VI-50, 50 with p14-VI-55. The reviewer's 18a list of 21 should be 20 if rules bind agents only.
- G4: of the 5 true rows, p14-VI-11 to -13 are one source row and were permitted by a mistaken work order; p03-VI-01 was an attempt its work order foresaw; p15-VI-35's path is inferred.
- G5: WO 20's author did not reopen the false-positive records; this review did (see above).
- G6: a crash between the two writes would block a rerun (accepted).
Orchestrator decision: run as reviewed and disclose, no further edit of the classes.
