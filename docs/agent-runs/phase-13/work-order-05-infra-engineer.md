# Work order 05: infra-engineer (run package.sh once, P13-R5)

Owner: infra-engineer. Phase 13. Orchestrator, 2026-11-21. Common rules: `docs/agent-runs/phase-13/common-rules.md`.

The orchestrator's full check has finished (`check-evidence.txt`). No other sbt or docker job is running from this session, so this is the only heavy job (8 GB RAM, P13-R5).

1. Run exactly once, foreground, from `/Users/zaidhaidry/ScholarChain`: `scripts/package.sh --env dev`. You are a listed executor. Allow a long timeout (up to 600000 ms). If the Bash tool timeout is too short for the whole build, run it with `run_in_background` and wait for the completion notification. Never start a second copy.
2. If Docker is not running, the script must fail with exit 3 and `STEP tools FAIL docker daemon not running`. Report that verbatim and stop; do not try to start Docker.
3. The tree is dirty (Phase 13 is uncommitted), so the expected result is a `<git-sha>-dirty` tag and `"releasable": false`.
4. Report:
   - the full STEP and RESULT lines;
   - the exit code;
   - the manifest path and its sha256;
   - the manifest content: use `Read` on the manifest file, which is JSON with no secrets.
   - Do not modify anything.

No source change, so the stop-hook sbt rule does not apply. Report `STATUS: COMPLETE` or `FAILED` with evidence.
