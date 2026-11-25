# Work order 18b report (code-reviewer, condensed by the orchestrator)

VERDICT: REQUEST_CHANGES (1 major, 6 minor, text only). No wrong or unsupported number found in what was checked; WO 16 hand counts all recounted and agree. Structure, ruling 4 and 12 points, negatives and WO 14 repairs present.

1. major, evaluation-draft.md:382: "the rater saw what a user would see" is contradicted: the sheet is built without status, removal notes or disclosures (p16_answers.py:1318-1320); stored answers carry removal lines, disclosures, placeholders and evidence IDs. Fix: say the rater saw only the concatenated kept-claim text, so ratings may not transfer.
2. minor, :365: rule 7 with rule 4 (value accepted with no field phrase if equal to any cited value; covers the 21 of 59) and rule 5 (comparison deltas by absolute value, direction unchecked) not stated.
3. minor, :325, :369: gold denominator 44 excludes RANK values (p16_answers.py:847-851); q01 counts 5 here, 10 values in section 2. State it.
4. minor, :341, :367: the CONFLICTING claim has two conflicts (21/-21 and 26/-26); gold match holds only for the first; q14 gold has no occurrences value.
5. minor, :368: "the model does produce wrong identifiers" not marked as inference; say the verifier recorded it.
6. minor, :594, :713: refusals are 27 rows; "rows 4 to 26" stale; row 27 and its ruling state missing.
7. minor, summary :10, :14: raw J07 hashes 0 of 28 and the policy-difference label of the 42 Spark tables missing; group 4 limitation omits single subject and gold copied from the same run.
Optional: :386 "for this reason" ambiguous; :669 deploy 01 JSON shows all three rollouts COMPLETED with the pushed digest.

Not checked: parts of groups 1, 2 and 5 tables, checks.csv row by row, bootstrap intervals, identifier checks, links, commit IDs, rater blindness, WO 17 content.
