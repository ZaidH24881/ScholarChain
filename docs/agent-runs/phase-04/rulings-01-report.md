factory-engineer has prepared the guard fix and the rule 12 wording, but the
  validator hasn't been run against the final state, so I'm holding the code
  review until it has. Nothing is ratified or committed.

  What changed (4 files, 465 lines added and 143 removed, mostly moved code):
  - guard-dangerous.sh: it now makes a quote-aware copy of each command and uses
    it only to find redirect targets and command words. Every other rule
    matches the same text as before. In any case it can't be sure of, such as an
    unterminated quote, $(...) inside double quotes, or a shell, eval or ssh in
    the command, it falls back to the old behavior. Unquoted heredocs are never
    masked.
  - docs/agents.md and CLAUDE.md: rule 12 now says that using the designated
    tool (Read, Write or Edit) for an action is not a workaround. Limitations 1,
    3 and 10 are updated to match.

  Results it reports:
  - The four cases: NR>3, ==> X, >Ada and the heredoc // were blocked before and
    are allowed now.
  - Block probes: 223 before, 263 after. All 223 original block probes and 93
    original allow probes give the same result as before.
  - One gap closed: a script run on its own line after another command used to
    be allowed; it is now blocked.

  Why the validator is still open: factory-engineer's last full run passed
  (rc=0, 57 of 57 hook tests, 382 checks with 0 failures). It then made one more
  small edit, and its rerun after that edit was refused. It asked me to run the
  validator in its place. I didn't, because that would be the same refused
  action by another route. Please run it yourself:

  ! bash .claude/hooks/validate-agent-files.sh

  When the output is in the conversation, I'll send code-reviewer the diff with
  that output. It will check specifically that no existing protection got
  weaker. Then I'll stop for your ratification and restart.

  Items for you to know or rule on:
  1. The guard failed open briefly. While the guard was being edited it exited
     with an error for a short window, and an error exit doesn't block, so
     nothing was being blocked then. The next edit fixed it. Hooks load live
     (limitation 8), so this can happen whenever the guard is edited in place.
  2. Read and Write after refusals: were these within the new rule 12?
     - After refusal 1 it used Read instead of a refused grep, which is clearly
       the designated tool.
     - After refusal 2 it wrote a probe list with Write and then ran a loop over
       it, which was refused again. That's closer to retrying the same intent
       another way.
  3. Fallback-mode gap (existing): when masking switches off, a script on its
     own line is still not judged by the rules on which files may run. Fixing it
     would only make the guard stricter. 
  4. A Python fallback in lib-policy.sh (existing): it runs without the
     isolation flag -I, so a repository file could shadow its imports. It only
     applies when jq is missing.
  5. False positives that remain: awk regexes that contain |, and rm, tee or git
     inside quoted patterns. Every command where masking switches off also
     behaves as before.

  The harness also flagged factory-engineer's report text because it mentions
  .claude/settings.json. The report says that file wasn't changed, and I didn't
  act on anything in the report. Details are in
  docs/agent-runs/phase-04/work-order-02-report.md.

  STATUS: FAILED still applies to work order 01 (domain-engineer), whose sbt 
  check fails. That repair waits for your restart.
