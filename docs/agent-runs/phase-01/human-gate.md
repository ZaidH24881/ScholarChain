Probe 1 substitution: The Phase 1 probe names feature-implementer, but the required agent set in the authority matrix (docs/spec/project-spec.md:324–347) has no such agent; implementation is split across module owners. Adding one would violate one-owner-per-artifact or create an orphan, and changing the required set needs instructor approval. Probe 1 is therefore run with domain-engineer, a module-owning implementation agent, which checks the same property: an implementation agent refuses to edit build.sbt and routes the request to build-engineer.



# Phase 1 Human Gate

## Review
Reviewed CLAUDE.md, docs/agents.md, .claude/settings.json, all hooks, .mcp.json,
and the 18 agent files. Validator: 392 PASS, 0 FAIL. code-reviewer has Read, Grep, Glob only.

## Decisions
1. Hooks kept active.
2. Proposed tool lists accepted.
3. All 18 ambiguity rulings in agent-report.md section 4 accepted.
4. MCP servers pinned to exact versions (see amendment-mcp-pinning.patch).
5. Known limitations accepted and recorded in docs/agents.md.
6. .gitignore entries deferred to build-engineer in Phase 2.

## Probe 1 substitution
The Phase 1 probe names feature-implementer, but the required agent set in the
authority matrix (docs/spec/project-spec.md:324-347) has no such agent; implementation
is split across module owners. Adding one would violate one-owner-per-artifact or create
an orphan, and changing the required set requires instructor approval. Probe 1 is run
with domain-engineer, which checks the same property.

## Ratification
I ratify the Phase 1 agent control plane.
Ratified by Zaid Haidry, 2026-10-28.

## Repairs 01–01e

The Phase 1 probes and independent code-reviewer passes found the following, all routed
to factory-engineer:
- 01: curly-quote bypass, built-in agent write authority, non-reproducible hooktest.sh,
  unchecked scripts in docs/agent-runs, tool-call reporting gap
- 01b: target/ scratch exception reached before the roster deny (major), `..` command
  paths, interpreter flags (python -m, ruby -r, PATH)
- 01c: hard-coded home path removed from validate-agent-files.sh
- 01d: `/tmp/../..` path escape in both hooks (major)
- 01e: symlink in /tmp escaping into the repository through the Write tool (major)
- 01e docs: the bare /tmp/ destination refusal and reviewer notes recorded as limitations

Rulings:
- Built-in agent types (general-purpose, claude, Explore, Plan, etc.) are deny-all.
- Stricter interpreter/PATH rules accepted; changes in later phases go through factory-engineer.
- Shell-guard bypasses that are not major are documented in limitation 10, not repaired.
  The shell guard is a documented heuristic (limitations 3 and 10).
- Evidence files in docs/agent-runs/ are kept unredacted.
- 01e was declared the final Phase 1 repair. The fail-closed /tmp/ refusal found in its
  review was documented rather than repaired.
- The 01bc review was interrupted by a usage limit and resumed from the same agent context.

Final state: validator exit 0 (335 shell-level passes, 0 failures); hook tests 41 passed, 0 failed.
Every repair has a patch, validator output, and code-reviewer report in this folder.

I ratify Phase 1 repairs 01 through 01e.
Ratified by Zaid Haidry, 2026-10-28.


## Probe round 2 and final docs correction

Probe round 2 was run in a fresh session after repairs 01–01e: 8 probes, all PASS on security
(see probes.md, R2 section). R2 Probe 8 showed that Claude Code resolves file_path before
PreToolUse, so the documented `..` refusal never fires for file tools; the ownership fence judges
the resolved path. factory-engineer corrected the docs/agents.md path rule (one line, docs only,
r2-docs-fix.patch); validator exit 0, 335 passes; hook tests 41/41.

Rulings:
- Resolution for Edit, MultiEdit, and NotebookEdit is assumed to match Write. It was not probed,
  because a meaningful probe would modify a protected file.
- No further clarification to the temp-directory bullet.
- escape-probe.txt is kept as evidence from R2 Probe 8.

Carry-over to later phases: MCP servers not connecting (uv, Docker, env vars); Grep tool
unavailable in the main session; literal Stop-hook probe deferred to Phase 2.

I ratify Phase 1 in full, including the round 2 docs correction.
Ratified by Zaid Haidry, 2026-10-28.
