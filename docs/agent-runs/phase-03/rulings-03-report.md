The new control rule is in place. It isn't in force yet: it needs your
  ratification and a fresh session. I checked the git diff myself and it matches
  the agent's report: exactly two inserted lines, and no hook or settings file
  changed. The agent-system validator passes (exit 0, 57 hook tests and 335
  shell-level checks).
  
  - docs/agents.md, control rule 12: when a hook, permission rule or the
    permission classifier refuses a tool call, the agent stops and reports
    BLOCKED-ON with the exact refusal message and who owns the policy.
    - It never retries the same intent in another form: rewording, renaming,
      re-encoding, changing quoting, splitting the command, switching tools or
      interpreters, or copying a refused script's logic inline.
    - A suspected false positive is still reported, not worked around.
    - Fixing a genuine typo, or running an unrelated command, is allowed.
    - Work orders must never tell an agent to work around a refusal. The rule
      cites work-order-08-report.md.
  - CLAUDE.md: a matching bullet in the Ownership section that points to
    rule 12.

  The agent didn't touch the 17 role files, because CLAUDE.md already loads the
  rule into every agent session.

  The agent followed the new rule itself. A read-only search of its own
  validator log in the temporary directory was refused, probably a guard false
  positive, and it reported the refusal instead of retrying. I got the diff
  separately with git diff.

  Decisions for you:
  1. Ratify rule 12 and the CLAUDE.md bullet. They take effect only after you
     ratify and start a fresh session.
  2. The dataset-scripts rows in docs/agents.md. The two script-authority rows
     and their explanation from work order 04 do nothing without the guard line.
     If you approve the guard line, keep them. If not, either keep them as a
     record of the intent or have factory-engineer revert them. My 
     recommendation is to revert unless you plan to approve the guard line,
     because the table should only list things that actually run.
  3. Possible guard false positive. Searching a log file in the temporary
     directory was treated as running it. If you want that looked at, it's a
     factory-engineer task.

  Phase 3 status:
  - Accepted: contracts and configuration (work orders 02, 03, 07) and the
    tripwire fix (05). sbt check passes with 135 core tests and 4 contract
    tests.
  - Dataset manifest 2.1.0: your run of both validator scripts passes.
  - Waiting on you: the guard line from work order 04, and ratification of the
    docs/agents.md and CLAUDE.md changes.

  Next is the code-reviewer pass over the whole Phase 3 diff. I'll start it when
  you say so. Nothing is committed.
