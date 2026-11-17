The final review (work order 49) came back REQUEST_CHANGES, so the phase is
  stopped for your rulings. The er-v3 work is clean. The blockers are two critical
  security holes in the command guard that work order 48 didn't create.

  er-v3 (work orders 45–47): no findings above informational.
  - Production paths can only use er-v3, and a config naming er-v2 is refused.
    er-v2 can still be reproduced for evaluation, and the result is pinned.
  - Reusing the v2 decisions is sound: mismatched, missing, duplicate or foreign
    decisions are counted or refused, never silently accepted.
  - No gold labels leak into the matching code, and nothing that feeds Hadoop's
    run ID was bumped.
  - The reviewer recomputed the work order 47 headline numbers and they match. The
    "14 queue-wide vs 3 in the test split" count is consistent.

  Control-plane batch (work order 48):
  - Your block-probe check passed: the test files only gained lines, so no
    existing deny check was weakened.
  - The ( exception holds: the reviewer couldn't bypass the new rg/grep exception
    under bash or zsh.
  - Everything else is stricter: the crash-means-deny traps, the newline checks
    and the rg option checks only tighten the guard.
  - The one loosening is harmless: rg "terraform apply(" path, which only mentions
    the command, now passes, and the reviewer judges that correct.

  Two critical holes, both in the guard already before this batch and both
  zsh-only (this session's shell is zsh):
  1. =cmd: zsh expands =git, =bash or =rm at the start of a command to the real
     program. The guard sees an unknown word and allows it. That gets around the
     force-push block, the script-location rules, the file-ownership rules and the
     AWS checks.
  2. Glob qualifier: ls *(e:'…':) makes zsh run the quoted code once per matching
     file, and the guard allows it.

  Both conclusions come from reading the code and the zsh manual; nobody has run
  them. I deliberately didn't try them in this session, because that would mean
  using a live guard bypass. You could confirm them in a scratch zsh with harmless
  commands such as =ls and ls *(e:'true':). The live guard is open to both right 
  now.

  Four minor findings, all for factory-engineer:
  - Lock race: two stop hooks firing at once could both take the "one sbt" lock.
  - Crash vs deny: because a crash now counts as a deny, the tests can't tell a
    real deny from a crash.
  - Overstated rule: control rule 6 says only sbt check writes the test marker,
    but sbt markTestRun on its own also writes it.
  - Unsupported claim: limitation 10 claims something about the grep replacement's
    options with no evidence.

  The reviewer also noted that the stop hook itself has no crash-means-deny trap,
  an older gap.

  Decisions I need from you:

  - H1, the two zsh holes: either ratify work order 48 and have me issue a
    follow-up factory-engineer work order with block tests, or require the fix
  - H2: accept or reject the security fixes beyond the brief. Newline checking
    causes more false positives on heredoc text.
  - H3: accept the rg "terraform apply(" loosening.
  - H4: accept limitation 16. An IDE's sbt server will block every stop that has
    stale edits, and a lock with no or reused PID needs removing by hand. Also
    decide whether the lock-race fix is required. 
  - H5: keep the role files' tools: lines and accept limitation 15. The cause is
    in the harness, which the reviewer couldn't verify from the repo.
  - H6: role files still tell agents to "run sbt check", which conflicts with the
    one-sbt practice. Amend them or not?
  - H7: should the guard also check the grep replacement's options that run
    programs, and refuse wildcard characters in command words?
  - H8: accept the v2-decision reuse interpretation and the 14 newly eligible
    pairs (3 in the test split) left unresolved.
  - H9: the work order 47 raw outputs exist only in session tool results, which
    aren't kept. Regenerate and archive them before the headline numbers are
    cited?

  The review is in docs/agent-runs/phase-05/work-order-49-report.md, and
  phase-05-status.md is updated. Nothing has been committed.

  STATUS: BLOCKED-ON (human: rulings H1–H9, then ratification and a fresh session)


