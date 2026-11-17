# Phase 5, work order 51: narrow review of work order 50 (orchestrator record)

- **Agent:** `code-reviewer`
- **Verdict:** **REQUEST_CHANGES**
- **Deny-only:** confirmed. Work order 50 is deny-only, but two rulings-24 item 1 targets are still partly open, and the documentation says they are closed.

## Deny-only audit

| Area | Result |
|---|---|
| awk scan | Emits only DENY or GROUP. A non-zero exit or unexpected output blocks. There is no `exit 0` path, so every older check still runs after a GROUP. |
| `=` token loop and new search-option checks | Can only block. The work order 48 rg block is unchanged. |
| `guard-paths.sh`, `verify-tests-ran.sh` | Untouched (index hashes identical). |
| `hooktest.sh`, `validate-agent-files.sh` | Additions only. No `-` lines, so every earlier case and probe is byte-identical. |
| Role files | Wording only. No `tools:` line, fence, ownership, or authority changed. |
| `CLAUDE.md`, `docs/agents.md` | Prose only. The ownership map, roster, and script-authority blocks are untouched. |

## Findings

| # | Severity | Finding | Owner |
|---|---|---|---|
| 1 | major | **Program-running search options after wrappers.** The guard still allows `rg --pre` and the ugrep options when they come after these wrappers: `nice -n 5`, `timeout -s KILL 5`, `stdbuf`, `noglob`, `nocorrect`, `-`, `coproc`, `exec -a`, `command -p`, `time -p`, and `find -exec`. The cause is that shell-side command-word resolution misses these wrappers and their value forms. The same cause hides the command word from the exec-location check. `docs/agents.md` says these options are refused "in every spelling". | factory-engineer |
| 2 | major | **Some zsh forms are still open.** These forms are open: a glob qualifier inside a here-string read by a shell (`zsh <<<"…; ls *(e:'bash x.sh':)"`); and wildcard command words inside anonymous functions `() { ba?h … }`, `function f { … }`, and `repeat N ba?h`. The scan skips here-string words. Limitation 10 says that shell input which follows a shell is scanned. | factory-engineer |
| 3 | minor | **Incorrect false-positive example.** Limitation 1 lists `time -p ls *.scala` as a false positive, but the command is actually allowed. | factory-engineer |
| 4 | minor | **Evidence not archived.** Limitation 10 cites ugrep and `whence` evidence (Claude Code 2.1.325, ugrep 7.8.4) that is not in the record. Limitation 15 also gives "2.1.32x". | orchestrator or factory-engineer |
| 5 | minor | **Contradiction in `dependency-updater.md:3`.** The routing description still says "followed by sbt check", which contradicts the new wording. | factory-engineer |

Every finding was traced through the code and not executed. None of the failure inputs has a probe yet.

### Note on finding 4

The agent's raw `whence -f grep` and `grep --help` outputs exist only in its transcript. The orchestrator does not have them. The fix is either:

- the follow-up work order re-runs the read-only evidence commands and the orchestrator archives the output; or
- the limitation text cites only archived evidence.

## Checked as accurate

- Control rule 6 and `CLAUDE.md` (`markTestRun`).
- The role-file wording in all 11 files.
- Limitation 17.
- The other limitation 1 examples.
- Coverage: `=cmd` is covered in every position. Glob qualifiers are covered in `-c` strings, eval, substitutions, and here-documents.

## Items for the human to decide

- **H1.** Accept the new deliberate false positives (after the `time -p` example is corrected). The most noticeable: any word that names a shell makes the later words count as command words, so `rg -F -n bash modules/*.scala` is refused.
- **H2.** Accept that the new role-file `BLOCKED-ON` rule turns off the stop hook's mechanical sbt check for agents. Control rule 11 (the orchestrator runs the full check) becomes the only control. Limitation 14 also applies: a relayed `STATUS: BLOCKED-ON` waives the main-session check. Confirm also that control rule 9's "rerun the blocked agent" does not apply when the only blocker is the orchestrator's full check.
- **H3.** Choose a fix for finding 1:
  - unify the shell-side wrapper resolution with the awk scan's wrapper lists, including the value forms; or
  - refuse `--pre`, `--hostname-bin`, and the ugrep options wherever they appear in a segment.
- **H4.** Settle the open ugrep points: abbreviated long options, `--format-open`, and archiving the evidence.
- **H5.** The awk scan's cost grows roughly with the square of the input length, and the hook timeout is 20 s. If a timeout counts as non-blocking, the guard could fail open on very large commands. Decide whether to add a timing probe.

## Out of scope (informational)

- Wrappers such as `nice -n 5 bash x.sh` also hide script execution from the exec-location check (same cause as finding 1).
- zsh expands aliases in non-interactive shells, so a multi-line `alias` followed by its use needs a probe.
- `git grep -O<pager>` is not checked.
- The `markTestRun` marker text reads "sbt check: tests passed" (owner: build-engineer).
