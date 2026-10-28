The documentation follow-up is done and checked. Repairs 01 through 01e are complete and ready for you to ratify. Nothing is
  committed.

  Checks (my own runs):

  ┌──────────────────────────────┬──────────────────────────────────────────────────────────────────────────────────────────────┐
  │            Check             │                                            Result                                            │
  ├──────────────────────────────┼──────────────────────────────────────────────────────────────────────────────────────────────┤
  │ Files changed since my       │ only docs/agents.md. No hook, agent file, CLAUDE.md, settings.json or .mcp.json changed, so  │
  │ post-01e snapshot            │ there are no code changes.                                                                   │
  ├──────────────────────────────┼──────────────────────────────────────────────────────────────────────────────────────────────┤
  │ docs/agents.md sha256        │ 25620d34…, matching what the agent reported                                                  │
  ├──────────────────────────────┼──────────────────────────────────────────────────────────────────────────────────────────────┤
  │ Validator                    │ exit 0, 624 top-level PASS, 0 FAIL, "335 shell-level passes, 0 shell-level failures". The    │
  │                              │ agent's count of 665 also includes the indented hook-test PASS lines.                        │
  ├──────────────────────────────┼──────────────────────────────────────────────────────────────────────────────────────────────┤
  │ Hook tests                   │ 41 passed, 0 failed                                                                          │
  └──────────────────────────────┴──────────────────────────────────────────────────────────────────────────────────────────────┘

  The diff (docs/agent-runs/phase-01/repair-01e-docs.patch, 24 lines). Four places changed in docs/agents.md:

  1. Temp-folder path rule (line 68). Your sentence was added word for word after the existing cp/mv/install/ln sentence. The cd
     clause became its own sentence, with the same meaning:
  ▎ … cp, mv, install, and ln into an existing temporary directory are also checked for the entry they create inside it.
  cp/mv/install/ln with a bare temp-root destination such as /tmp/ is refused; name the file instead. Redirects in a segment that
  follows cd are checked against the new directory.
  2. Limitation 10, the rsync and ln -T bullet:
  ▎ rsync into the temporary directory is checked for the destination only, not for the entry it creates inside it; cp -R or mv of a
  directory into an existing temporary directory is checked for the destination and its direct entry; neither form is checked for
  links deeper inside an existing destination tree; … Because commands are lowercased, ln -T becomes -t and is refused everywhere,
  including inside the repository, as part of the ln -t refusal;
  3. Limitation 10, a new bullet:
  ▎ symbolic links made by cp: GNU cp -s can create symbolic links into the temporary directory without going through the ln source
  check;
  4. Limitation 10, added to the case-insensitive bullet:
  ▎ in sc_phys_path this case-insensitive lookup does not follow a symbolically linked start directory (for example Linux setups 
  where /tmp is a link), and the case-sensitive branch has not been run on Linux: all testing was on macOS (APFS, case-insensitive, 
  bash 3.2);

  One more observation from the agent: the guard refused two of its read-only commands. One redirected input from a temp file with
  <, which the guard read as running that file; the other used a $F variable. Both blocked safe commands, so they fall under the
  false-positive limitation you've already accepted. Nothing was changed for them.

  For your ratification:
  - The control-plane changes: 18 agent files, CLAUDE.md, docs/agents.md, four modified hooks and the new
    .claude/hooks/tests/hooktest.sh.
  - The evidence: a patch, validator output and review for each repair, all in docs/agent-runs/phase-01/.
  - Files I didn't write: several untracked files there, for example repair-01-rulings.md, repair-01bc-review.md and the *-prompt.md
    files. I assume they're yours; they'll be included if you commit the folder as a whole.
  - What's left is yours: record ratification in docs/agent-runs/phase-01/human-gate.md, make the commit, and start a fresh session,
    which is when the new hooks count as constitutional.


