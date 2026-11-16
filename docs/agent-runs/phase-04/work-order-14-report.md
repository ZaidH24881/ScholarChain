# Phase 4 work order 14: hadoop-engineer report (summary recorded by orchestrator)

STATUS: BLOCKED-ON. Owner of block: human (rulings), factory-engineer (guard policy). No files changed; `sbt check` not needed.

## Refusal (verbatim, call 27)
"Blocked: Executing 'modules/hadoop/src/test/scala/scholarchain/hadoop/dblpparsersuite.scala' is denied: it is not an approved script location."
Command: `grep -rn "rbk-v1\|wbk-v1\|rft-v1\|wft-v1\|KeySetVersion\|FeatureSetVersion" modules/hadoop tests/adversarial | head -30; grep -n "Scanner\|test(" modules/hadoop/src/test/scala/scholarchain/hadoop/DblpParserSuite.scala`
Likely false positive (known limitation 10): the file operand after a `\|` grep pattern taken as a command word. Same pattern as work order 11's refusal. The agent stopped.

## Root causes found (no code written)
1. Phantom work from a comment inside a record: `DblpRecordScanner.next()` does not detect `<!--` inside a record; a start tag inside the comment cuts the host record and starts a new one. Only `findStart()` skips comments. Planned fix: copy a comment verbatim inside a record, even past the split end.
2. Split starting inside a comment: the scanner starts in "outside comment" state. Planned fix: a split with start > 0 on an uncompressed file looks back a bounded window for the nearest `<!--` / `-->`; if inside a comment, skip to its end. To keep "never emitted" a guarantee, a comment longer than the window fails the task. Window size: a hadoop-module job-configuration key (HadoopConfig is a core contract).
3. J02 {A, B, B}: `NormalizedRecordReducer` counts DUPLICATE = n - distinct and CONFLICT = distinct - 1 but rejects every copy differing from the kept payload. Planned fix: reject one copy per distinct losing payload, count the rest as duplicates (1 + 1 + 1 = 3).

## Planned outcome accounting
New counter group `scholarchain.outcomes` (INPUT, ACCEPTED, DUPLICATE, CONFLICT, REJECTED), exclusive per unit, INPUT = A + D + C + R tested for J01 to J07. Units: J01 selected non-person DBLP record; J02 input record; J03 identifier observation; J04 block membership; J05 pair observation; J06 emitted team/author-paper/pair record; J07 input line (pipeline DUPLICATE split into D and C).

## Open questions raised for the human
- Do DBLP records skipped by the record-type filter or as person (`www`) records count as a fifth "out of scope" outcome, or are they outside the unit?
- In J01/J02 the existing pipeline counters treat CONFLICT as a subset of REJECTED (conflicting copies are rejected), and a passing adversarial test pins J01 Input 12 = Accepted 7 + Rejected 2 + Duplicate 3. A literal four-way exclusive sum over the existing pipeline counters would break that test; the plan keeps the pipeline counters and adds the exclusive `scholarchain.outcomes` group.
- The bounded look-back window for split-start-inside-comment, failing the task on longer comments, and a hadoop-module configuration key for it.
