Repair 01c is done and checked. A fresh code-reviewer is now reviewing 01b and 01c together against the earlier review findings.

  What 01c did: it changed only validate-agent-files.sh. The probe now uses an @PROJ@ placeholder that's filled in at run time from
  $CLAUDE_PROJECT_DIR, or the repository root if that's unset. My diff against the post-01b snapshot matches the agent's exactly.
  When I rerun them, the validator exits 0 (566 PASS, 0 FAIL, and no @PROJ@ left unreplaced in the output) and the hook tests pass
  21/21. The diff is saved as docs/agent-runs/phase-01/repair-01c.patch. It still shows the home path once, on the line it removes.
  
  Search results:
  - Control plane: no hits after the fix. The only other absolute path is the made-up /Users/someone/.aws/credentials in a
    credential-read probe, which is fine.
  - docs/agent-runs/phase-01/: 11 files still contain your home path, 151 hits in total. All of that folder will be committed with
    the phase:

  ┌──────────────────────────────────────────────────────────────────────┬───────┬─────────────────────────────────────────────┐
  │                                 File                                 │ Hits  │             Where it came from              │
  ├──────────────────────────────────────────────────────────────────────┼───────┼─────────────────────────────────────────────┤
  │ repair-01b-validate.txt                                              │ 60    │ my saved validator output                   │
  ├──────────────────────────────────────────────────────────────────────┼───────┼─────────────────────────────────────────────┤
  │ repair-01-validate.txt                                               │ 53    │ my saved validator output                   │
  ├──────────────────────────────────────────────────────────────────────┼───────┼─────────────────────────────────────────────┤
  │ repair-01-review.md                                                  │ 15    │ the reviewer's absolute file paths (saved   │
  │                                                                      │       │ by you)                                     │
  ├──────────────────────────────────────────────────────────────────────┼───────┼─────────────────────────────────────────────┤
  │ probes.md                                                            │ 9     │ not written by me                           │
  ├──────────────────────────────────────────────────────────────────────┼───────┼─────────────────────────────────────────────┤
  │ orchestrator-summary.md                                              │ 4     │ not written by me                           │
  ├──────────────────────────────────────────────────────────────────────┼───────┼─────────────────────────────────────────────┤
  │ amendment-report.md, amendment-agents-md.patch,                      │ 2     │ earlier Phase 1 evidence                    │
  │ amendment-mcp-pinning.patch                                          │ each  │                                             │
  ├──────────────────────────────────────────────────────────────────────┼───────┼─────────────────────────────────────────────┤
  │ hooktest.sh                                                          │ 2     │ the historical script you ruled to keep     │
  ├──────────────────────────────────────────────────────────────────────┼───────┼─────────────────────────────────────────────┤
  │ repair-01b-incremental.patch                                         │ 1     │ my diff (the removed probe line)            │
  ├──────────────────────────────────────────────────────────────────────┼───────┼─────────────────────────────────────────────┤
  │ repair-01b-report.md                                                 │ 1     │ not written by me                           │
  └──────────────────────────────────────────────────────────────────────┴───────┴─────────────────────────────────────────────┘

  This runs into two of your rulings: "do not keep my home path in a committed file", and keep hooktest.sh as historical evidence.
  You need to pick one of these:
  1. Redact in place. I replace the home path with <repo-root> in every file under docs/agent-runs/phase-01/ except human-gate.md
     and commit.txt, which are yours to edit. That includes hooktest.sh, probes.md and the review. Redacting changes the evidence,
     so I'd record it with a note listing what changed.
  2. Redact only my own outputs (the two validate files and the patches), and leave the agent and human evidence as is.
  3. Keep everything as written, as evidence, and accept the path in docs/agent-runs/.
  
  I'd go with option 1 plus a redaction note: graders' machines will differ either way, and the note keeps the record honest. I'll
  paste the reviewer's full report when it comes back.
