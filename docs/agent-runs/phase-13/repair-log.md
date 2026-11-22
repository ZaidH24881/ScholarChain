# Phase 13 repair log

## Round 1 findings (WO 08), repaired in WO 09 to WO 12, re-verified in WO 13

| Finding | Sev | Owner | Work order | Status after round-2 review | Rerun evidence |
|---|---|---|---|---|---|
| P13-1-B08-1 | major | infra-engineer, documentation-engineer | WO 09, WO 12 | CLOSED | check-03 exit 0; collect-evidence run 2 not ignored, SHA256SUMS ok |
| P13-1-B08-2 | major | infra-engineer | WO 09 | CLOSED | WO 13 |
| P13-1-B08-3 | major | infra-engineer | WO 09 | CLOSED | WO 13 |
| P13-1-B08-4 | major | infra-engineer | WO 09 | CLOSED | WO 13 |
| P13-1-B08-5 | minor | infra-engineer | WO 09 | CLOSED | WO 13 |
| P13-1-B08-6 | minor | infra-engineer | WO 09 | CLOSED | WO 13 |
| P13-1-B08-7 | minor | infra-engineer | WO 09 | CLOSED (residual: P13-2-7) | WO 13 |
| P13-1-B08-8 | minor | factory-engineer | WO 10 | CLOSED | validator 555/0 |
| P13-1-B08-9 | minor | factory-engineer | WO 10 | PARTIAL, now P13-2-5 | |
| P13-1-B08-10 | minor | factory-engineer, documentation-engineer | WO 10, WO 12 | PARTIAL, now P13-2-3 | |
| P13-1-B08-11 | minor | documentation-engineer | WO 12 | CLOSED | WO 13 |
| P13-1-B08-12 | minor | infra-engineer | WO 09 | CLOSED | check-03 meta-check, 7 schemas |
| P13-1-B08-13 | minor | infra-engineer | WO 09 | CLOSED | WO 13 |
| P13-1-B08-14 | minor | infra-engineer | WO 09 | CLOSED | WO 13 |
| WO 03 Q2 and WO 04 Q2 (schema minLength, example max_ecs_tasks) | minor | experiment-engineer | WO 11 | CLOSED (mirror verified in WO 13) | check-03 |

## Round 2 findings (WO 13), repaired in round 2

| Finding | Sev | Owner | Work order | Round on this finding | Status | Rerun evidence |
|---|---|---|---|---|---|---|
| P13-2-1 | minor | infra-engineer, documentation-engineer | WO 14, WO 16 | 1 | open | |
| P13-2-2 | minor | infra-engineer | WO 14 | 1 | open | |
| P13-2-3 | minor | factory-engineer, infra-engineer | WO 15, WO 14 | 2 (follows B08-10) | open | hook probes |
| P13-2-4 | minor | factory-engineer, infra-engineer | WO 15, WO 14 | 1 | open | |
| P13-2-5 | minor | infra-engineer, documentation-engineer | WO 14, WO 16 | 2 (follows B08-9) | open | |
| P13-2-6 | minor | infra-engineer, documentation-engineer | WO 14, WO 16 | 1 | open | |
| P13-2-7 | minor | infra-engineer, documentation-engineer | WO 14, WO 16 | 2 (follows B08-7) | open | |
| P13-2-8 | minor | infra-engineer | WO 14 | 1 | open | |

Round 3 (WO 17) closed every P13-2 row above (P13-2-7 with an accepted design residual): verified CLOSED with `file:line` evidence. check-04 exit 0; collect-evidence run 3 has no FAIL lines.

## Round 3 findings (WO 17); human ruling Q5

| Finding | Sev | Owner | Work order | Status | Rerun evidence |
|---|---|---|---|---|---|
| P13-3-1 | minor | infra-engineer | WO 18 | fixed (reproduce.md mirror pending, step 3c) | `bash -n` and `shellcheck -x` clean on 4 scripts; validator 555/0; hooktest 334/0; no source newer than the marker |
| P13-3-5 | minor | infra-engineer | WO 18 | fixed | same |
| P13-3-2 | minor | infra-engineer, factory-engineer | none | carried to Phase 14 (Q5) | |
| P13-3-3 | minor | infra-engineer | none | carried to Phase 14 (Q5) | |
| P13-3-4 | minor | infra-engineer | none | carried to Phase 14 (Q5) | |
