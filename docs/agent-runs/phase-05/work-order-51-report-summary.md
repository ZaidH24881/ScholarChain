 The narrow review (work order 51) came back REQUEST_CHANGES, so I've stopped for
  your rulings. Work order 50 is confirmed deny-only, but two of the bypasses you
  asked to close are still partly open.

  Deny-only check (your requirement): passed.
  - The new guard code can only block. If the new scan fails or prints anything
    unexpected, the command is refused, and every older check still runs.
  - Nothing was weakened: the stop hook and the file guard are untouched, and the
    test files only gained lines, so every existing block test is unchanged.
  - Role files changed wording only: no tool list, fence, ownership or authority
    changed.
  - Text fixes are accurate: the control rule 6 and CLAUDE.md statements about the
    test marker, the wording in all 11 role files, and limitation 17 all match.

  Two major findings: both come from reading the code; nothing was run, and no
  test covers them yet. Both belong to factory-engineer.
  1. Wrappers hide the program-running search options. rg --pre and the grep
     options that run programs still get through behind wrappers the guard doesn't
     fully understand: nice -n 5, timeout -s KILL 5, stdbuf, noglob, nocorrect,
     coproc, exec -a, command -p, time -p and find -exec. The same gap lets a
     wrapper hide a script from the script-location rules. docs/agents.md claims
     these options are refused "in every spelling".
  2. Some zsh forms are still open:
     - a glob qualifier inside a here-string fed to a shell, e.g. zsh <<<"… ls
       *(e:'bash x.sh':)", because the scan skips here-strings;
     - wildcard command words inside () { ba?h … }, function f { … } and repeat N
       ba?h.

  Three minor findings:
  - Wrong example: limitation 1 lists time -p ls *.scala as a false positive, but
    that command is actually allowed. 
  - Uncited evidence: limitation 10 cites ugrep and whence evidence that isn't in
    the record. I don't have the raw output, so it would need re-running read-only
    and archiving, or the text should cite only archived evidence.
  - Self-contradiction: dependency-updater.md line 3 still says "followed by sbt
    check".

  Decisions I need from you:
  - H1: accept the new deliberate false positives. The most noticeable: any word
    naming a shell makes later words count as command words, so rg -F -n bash 
    modules/*.scala is now refused.
  - H2: confirm that agents reporting BLOCKED-ON after source changes turns off
    the stop hook's sbt check for them. My full check becomes the only test gate,
    and quoting a BLOCKED-ON in my own reply also waives the session-end check.
    Also confirm that "rerun the blocked agent" (control rule 9) doesn't apply
    when the only thing blocking is my full check.
  - H3: pick a fix for finding 1. One option is to teach the guard every wrapper
    form, including value forms like nice -n N. The other is to refuse --pre,
    --hostname-bin and the grep program options wherever they appear in a command,
    which is simpler and more robust.
  - H4: the unconfirmed grep-replacement points: whether it accepts abbreviated
    options, what --format-open does, and whether to archive the evidence.
  - H5: the new scan's run time grows quickly with command length and the hook
    timeout is 20 seconds. If a timeout counts as "allow", a huge command could
    get through. Should a timing test be added?

  The reviewer also noted, outside the scope of this review:
  - the script-location rules miss the same wrapper forms;
  - zsh expands aliases even in non-interactive shells;
  - git grep -O (which runs a program) isn't checked;
  - the test marker's text says "sbt check" even when markTestRun runs alone
    (build-engineer's file).

  I'd suggest one more deny-only factory-engineer work order (work order 52) for
  both major findings and the three minor ones, using the "refuse anywhere in the
  command" fix for finding 1. Then a validator run, a narrow re-review, and
  ratification of work orders 45 to 52 together. I'll wait for your rulings before
  starting it.

  Someone pasted my previous reply into
  docs/agent-runs/phase-05/work-order-50-report.md; I've left it there. The review
  is in docs/agent-runs/phase-05/work-order-51-report.md and phase-05-status.md
  is updated. Nothing has been committed.

  STATUS: BLOCKED-ON (human: rulings H1–H5 on work order 51)

✻ Churned for 2h 47m 10s · done 3:55 PM

