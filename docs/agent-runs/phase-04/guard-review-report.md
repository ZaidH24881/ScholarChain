code-reviewer returned REQUEST_CHANGES: the guard fix opens two critical
  bypasses, so please don't ratify work order 02 as it stands. It confirmed that
  the four false positives are fixed and the rule 12 wording opens no new
  route. Its main question, whether any existing protection got weaker, fails.

  Urgent: hooks load live (limitation 8), so the modified guard-dangerous.sh is
  already guarding this session. If the findings are right, these bypasses are
  open right now. I haven't tested them, and I won't run more subagents on it
  until you decide.

  Findings (all owned by factory-engineer). The reviewer traced each one through
  the code by hand, since it has no shell. No existing probe covers any of
  them, so none is confirmed by running it. Every one was blocked by the old
  guard.

  1. Critical: a here-string is mistaken for a heredoc. In cat <<<'EOF' followed
     by a command on the next line and then EOF, the new lexer treats <<'EOF'
     as a quoted heredoc and skips the next line. Bash runs that line as a real
     command, and the guard never checks it. That allows any write or execution,
  2. Critical: a shell name written as a pattern gets past the switch-off. In
     /bin/z?h -c '...', /bin/ba[s]h or /bin/${SHELL##*/} no shell name appears
     literally, so masking stays on and the redirect inside the -c string is
     hidden. The reviewer says any command word that isn't literal must turn
     masking off.
  3. Major: an awk print-to-file is missed when its string contains ; or }. awk 
     'BEGIN{print "a;b" > "CLAUDE.md"}' is allowed. That makes the new
     limitation 3 text, which says awk print > file is still checked, false for
     this form. 
  4. Major: other ways quoted code reaches a shell. Examples are perl
     open(F,"|..."), php passthru, make --eval and pwsh -Command. The new
     limitation 3 text records this loss instead of preventing it, which
     contradicts the work order.
  5. Minor: a '#' in the embedded Python lexer closes and reopens the bash
     quoting. It's harmless now but easy to break in a later edit.
  6. Minor: rule 12 wording. It doesn't state your rulings-02 boundary, that a
     designated tool used as one step of a retry is still a retry. Limitation 1
     also calls Grep a "designated route", while rule 12 lists only Read, Write
     and Edit.

  Your choice:
  - Revert the guard and validator changes now and keep only the rule 12 text
    (with finding 6 fixed). This closes the live bypasses immediately and brings
    back the four false positives. It's my recommendation for this session,
    because the repair is itself a live guard edit, and editing guards on a copy
    is still only a carry-over.
  - Send a repair to factory-engineer. It would add each failure input above as
    a block probe first, then implement the reviewer's safer design: allow a 
    command only when both the masked and unmasked views find nothing. Masking
    would also switch off for here-strings and for command words that aren't
    literal. After that you'd rerun the validator and a fresh code-reviewer pass
    would follow.

  The revert has to go through factory-engineer too, because I can't write
  .claude/hooks/. Alternatively you can restore the files yourself with git 
  checkout -- .claude/hooks/guard-dangerous.sh 
  .claude/hooks/validate-agent-files.sh, which leaves the rule 12 text in
  docs/agents.md and CLAUDE.md for the finding 6 fix.

  The review is saved in docs/agent-runs/phase-04/review-01-report.md. STATUS:
  FAILED still applies to work order 01 (domain-engineer). Nothing is committed.
