 Nothing else in the file changed. Each pinned version is the newest stable release that's at least two weeks old. I also confirmed that each one still supports the read-only setting
  the config relies on.

  docs/agents.md diff

  - MCP table: the four trust-boundary cells now show the pinned image or package.
  - New "Version pinning" paragraph: it lists the four versions and says any version or digest change is a constitutional change. The existing sentences "no MCP server has cloud-write
    authority" and "consoles are not an implementation path" moved into this paragraph, with the same wording.
  - New ## Known limitations section, dated 2026-10-28, with nine items:
    a. Text matching blocks harmless mentions; for example, grep 'terraform apply' is blocked.
    b. Edits made only through the shell don't mark tests as out of date.
    c. The shell ownership checks are heuristic.
    d. Directories named secrets/ and .secrets/ are treated as secret material.
    e. The main session can only write to docs/agent-runs/**, and not human-gate.md or commit.txt.

    The agent added four more from its Phase 1 report:

    f. The test-currency check relies on file timestamps.
    g. The per-agent restrictions depend on the agent_type field in hook input; if it's missing, the hook applies the stricter main-session limits.
    h. Hooks take effect as soon as they're written, before ratification.
    i. code-reviewer relies on test output pasted into its instructions.

  To see every line of both diffs:
  git diff --no-index /private/tmp/claude-501/-Users-zaidhaidry-ScholarChain/762659dc-6de8-4ffe-ab1b-41cf9f8c78b5/scratchpad/pre/.mcp.json .mcp.json
  git diff --no-index /private/tmp/claude-501/-Users-zaidhaidry-ScholarChain/762659dc-6de8-4ffe-ab1b-41cf9f8c78b5/scratchpad/pre/agents.md docs/agents.md

  Validation (my own re-run)

  - python3 -m json.tool .mcp.json passes.
  - validate-agent-files.sh exits 0 with 392 PASS and 0 FAIL.
  - During my check, the guard blocked one of my commands because it wrote output through an unresolved $SP/... path. That's limitation 3 working as intended, so I re-ran without writing
    to a file.

  Two things for you

  - An empty file named open is at the repo root. It was created at 00:46 today, and neither agent reports making it. It may be from a mistyped open command. I haven't deleted it, so
    remove it yourself or tell me to.
  - git status shows a rename, from phase-00/report.md to phase-00/agent-report.md. I assume you made it when you copied the drafts in.

  Stopping here. The remaining steps are yours: review the diffs, ratify in human-gate.md and record the commit hash, then restart the session and run the probes.
