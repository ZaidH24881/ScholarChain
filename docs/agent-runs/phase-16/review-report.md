# Phase 16 review report

## Round 1 (code-reviewer, work order 07, before any script ran): REQUEST_CHANGES

1 blocker, 3 major, 6 minor, all owned by experiment-engineer. p16_factory.py and work order 05 were not reviewed (p16_factory.py was absent when the reviewer listed). Read-only, no refusal, no test evidence existed.

| ID | Severity | File | Finding |
|---|---|---|---|
| B1 | blocker | p16_freeze.py 392-394 | `row_count` calls json.load on any .json; the coauthor-edges and community-membership exports are JSON Lines, so the freeze ends with a traceback and no manifest |
| M1 | major | p16_answers.py 606, 610, 713-718 | The claim recheck tags any "N coauthors" as DISTINCT_COAUTHOR_COUNT and "cross-community degree" as DEGREE, so correct claims become unsupported; "top 5 coauthors" becomes contradicted |
| M2 | major | p16_answers.py 1212-1213 against p16_freeze.py | --q04 reads phase-14 human-rulings.md and stage-d-answer-3.json, which the freeze does not list |
| M3 | major | p16_answers.py 891-899 | MISSING_EVIDENCE claims, which the verifier excludes, stay in the support denominators |
| m1 | minor | p16_answers.py 745 | "cited ID not in bundle" cannot fire (audit IDs are already filtered); claims beyond 30 absent |
| m2 | minor | p16_answers.py 768, 880 | plan_match drops questions whose planning failed instead of counting a miss |
| m3 | minor | p16_answers.py 805-816 | q04 gold values 2 and 2 score 1/2 for a single stated "2"; numbers read without removing names and titles |
| m4 | minor | graph, answers, others | Three percentile methods; the report must not state one for all |
| m5 | minor | p16_answers.py 1267-1288 | Rating sheet can repeat a question across runs; key beside the sheet |
| m6 | minor | p16_er.py 664-668, p16_freeze.py 502, 516 | derive does not compare the manifest hash with the one recorded in raw |

## Round 2 (code-reviewer, work order 10): REQUEST_CHANGES, 1 major, 7 minor

All round 1 findings repaired (m4 noted). p16_freeze.py, p16_answers.py, p16_er.py and p16_retrieval.py hold no critical or major finding: the freeze and groups 1 to 5 need not wait. Every input of p16_answers.py is in the freeze except the runs (intended).

| ID | Severity | File | Finding |
|---|---|---|---|
| R2-1 | major | p16_factory.py 167-179 | One ledger directory only; gap ledger, coverage, supplement and the p04-RI-unknown overlap have no combining rule; no lower-bound mark in outputs |
| R2-m1 | minor | p16_answers.py 831-833 | q05 can score 3/3 from a list size or one shared "2": label gold_values_stated an upper bound, skip list sizes |
| R2-m2 | minor | p16_answers.py 611, 735 | top-N membership claims are unchecked; state it |
| R2-m3 | minor | p16_answers.py 639 | singular "rank 7 researcher" loses the rank field |
| R2-m4 | minor | p16_answers.py 37-40 | field relaxations (on/per, publications-with, community-has-N, ranked-N) not stated in the claim rule |
| R2-m5 | minor | p16_factory.py 87-91 | verbatim severities split groups when combined |
| R2-m6 | minor | ledger-events.csv | two rows stand for several refusals; state both |
| R2-m7 | minor | p16_factory.py 139 | exact float assertion in the self-test |

Reviewer risks: a plain freeze run after a deleted manifest rebuilds it without the gate; .DS_Store handling differs between freeze and p16_answers.py (fails closed).

## Round 3 (code-reviewer, work order 12): APPROVE, 5 minor

All round 2 findings repaired (R2-m4 mostly). No script had run. Checked against work order 11's text, not a diff.

| ID | Severity | Finding | Handling |
|---|---|---|---|
| F1 | minor | p16_factory.py: "Blocking (major)" normalizes to blocker (phase 04: blocker 5, of which 2 are Critical); phase 02 transcribes the same heading as major | Disclosed in the report; not edited (an edit would be unreviewed) |
| F2 | minor | p16_answers.py: a number with a field phrase whose field is absent from the cited facts can match any cited value; recheck support can be overstated | Disclosed; rule 7 does not list it |
| F3 | minor | lower_bound is not a strict bound (unknown rows, accepted rows) | Disclosed; no first-pass rate is called a lower bound |
| F4 | minor | a missing --out-dir gives a traceback | experiments/results exists |
| F5 | minor | coverage rows with state read print as "COVERAGE lower bound" | Cosmetic, disclosed |

## Draft review, round 1 (code-reviewer, work order 14): REQUEST_CHANGES on docs/evaluation-draft.md

2 major, 15 minor, all text edits (documentation-engineer). No quoted table value is wrong.

- M1: the first-pass "disagreement" is an addition error in the agent's report; the CSV is right (90/79/94, 263).
- M2: missing negative results: load 01 (group 2); EMR 001, B not run, D and F run status partial, D deviation P15-R21 (group 5).
- m1 to m15: wrong second-decimal claim; Billing attribution; "tree clean" scope; gate-conditions contradiction; incomplete "what was not read"; stale refusal counts; percentile methods; weighted ER bootstrap too narrow; "no accepted pair was wrong" too strong; gold-recompute limits; "served" vs "uploaded"; self_gold_excluded label; interpretation inside Measured; traceable unmatched input; citation paths.
- Percentile methods (reviewer read the scripts): p16_er, p16_retrieval, p16_perf nearest rank; p16_graph order statistics 26 and 975; p16_answers linear interpolation per the work order 13 report (its body not read).

Round 1 note continued. Checked with no finding: syntax (by reading), gate order, constants against the real files, ER definitions, retrieval and performance methods, append-only, secrets and network. Note from the reviewer for the report: graph-path and edge validity compare evidence with the export it was served from.
