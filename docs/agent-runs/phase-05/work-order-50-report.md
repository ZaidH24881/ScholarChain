
# Phase 5, work order 50: deny-only guard follow-up and text fixes (orchestrator record)

- **Agent:** `factory-engineer`
- **Status:** `BLOCKED-ON` (owner: human, for ratification)
- No refusals, no sbt runs, no commit.

## Orchestrator checks

**Validator.** The orchestrator ran the validator itself; the output is in `work-order-50-validator.txt`. It exited 0:

```
    == hooktest summary: 296 passed, 0 failed
== summary: 449 shell-level passes, 0 shell-level failures (structural results above)
```

Compared with work order 48: shell-level passes went from 345 to 449, and hook tests from 158 to 296.

**Diff.** The cumulative control-plane diff against HEAD `59ec7df` is in `work-order-50-cumulative-diff.patch`. It includes the work order 48 changes. Work order 48 alone is in `work-order-48-diff.patch`.

## Changes, as reported by the agent

### A. Guard denials

A raw-text zsh scan (awk) runs before `split_segs`. It follows quoting and recurses into substitutions, `-c` strings, eval, and here-documents read by a shell. It refuses:

| Rule | What it refuses |
|---|---|
| A1 | Command words that begin with `=`, and any `=`-prefixed token in any segment |
| A2 | An unquoted `(` directly after word or glob text, and `(#` everywhere. Also `${(...)}`, `${~...}`, `$~`, `setopt`/`unsetopt`/`emulate`, and `GLOB_SUBST` |
| A3 | Glob characters in command words, including after wrappers. `[`/`[[` are exempt |
| A4 | The rg options `--pre*` (except `--pretty`), `--hostname-bin`, `--search-zip`, and `-z` clusters. For the grep family, ugrep's `--filter`, `--pager`, `--view`, `--config`, `---`, `--save-config`, `--query`, and `-Q`, including prefixes. `ug` and its variants are refused outright |

### B. Probes and tests

| Location | Added |
|---|---|
| Validator probes | 79 block, 25 allow |
| `hooktest.sh` | 59 refusal cases (each checked for rc=2 **and** the refusal message), 20 allow cases |

No existing block probe or test was removed or changed.

### C. Text fixes

- **Role files.** 11 role files now say that agents run narrow sbt tasks and the orchestrator runs the full `sbt check`. An agent reports a source change as `BLOCKED-ON` with owner `orchestrator`. No tool lists or fences changed.
- **Control rule 6 and `CLAUDE.md`.** Both now state that `sbt markTestRun` on its own also writes the marker.
- **Limitation 10.** The ugrep claim was replaced with evidence: `whence -f grep` and the ugrep 7.8.4 help topics.
- **Limitation 1.** New deliberate false positives added: function definitions, array assignments, `=(cmd)`, and `=`-prefixed words even inside quotes.
- **New limitation 17.** Lists the carry-overs: the lock race, crash-vs-deny distinguishability, and the missing crash trap in the Stop hook.

## Open points from the agent

1. **New false positives.** These need the human's acceptance.
2. **Stop hook and the new `BLOCKED-ON` wording.** Because agents now report `BLOCKED-ON` after a source change, the Stop hook's escape applies, so the hook no longer runs `sbt check` for those agents. Control rule 11 (the orchestrator runs the full check) is now the control. This matches rulings-24 item 2, but the human should confirm it.
3. **Unchanged routing description.** The `dependency-updater` routing description still says "followed by sbt check".
4. **Unconfirmed ugrep behaviour.** Whether ugrep accepts option abbreviations, and what `--format-open` does, are both unconfirmed.
5. **Agent deviations (none refused).** Some rg patterns used characters outside the allowed set, and some long outputs were read straight from tool results.

Work order 50 (the deny-only guard follow-up and text fixes) is finished with no
  refusals. My own validator run passed: 449 checks with 0 failures, and all 296
  hook tests passed (up from 345 and 158).

  New refusals:
  - = commands: command words starting with =.
  - zsh glob qualifiers: forms like *(e:…:), *(+…) and foo(.), plus other ways zsh
    can get there, such as ${(…)}, ${~…}, setopt and GLOB_SUBST.
  - Wildcards in command words: including after wrappers like env or time.
  - Search options that run programs: every rg --pre form, --hostname-bin,
    --search-zip and -z. The grep replacement's options that run programs or load
    config are also refused (--filter, --pager, --view, --config, --query, -Q),
    and ug is refused entirely.

  Tests: 79 new block probes and 25 allow probes, plus 59 refusal cases and 20
  allow cases in the hook tests. Each new refusal test now checks the refusal
  message as well as the exit code, which partly answers your crash-vs-deny
  carry-over. The agent reports that no existing block test was removed or
  relaxed.

  Text:
  - Role files: 11 now tell agents to run narrow sbt tasks and leave the full
    check to me. An agent that changes source reports BLOCKED-ON (owner:
    orchestrator).
  - Test marker: control rule 6 and CLAUDE.md now say sbt markTestRun on its own
    also writes the marker.
  - Limitation 10: the unsupported grep claim was replaced with evidence from the
    actual grep function and ugrep 7.8.4's help.
  - Limitation 17 (new): records your three carry-overs.

  Points for you:
  1. New deliberate false positives: shell function definitions f() {, array
     assignments a=(x y), =(cmd), and =-prefixed words even inside quotes are now
     refused. None of these appear in the project's normal workflows.
  2. Stop hook stops running sbt for agents: because agents now report BLOCKED-ON
     after source changes, the stop hook takes its escape and no longer runs sbt
     check for them. My full check (control rule 11) becomes the only test gate
     for agent changes. Your ruling implies this; please confirm.
  3. One stale description: dependency-updater's routing description still says
     "followed by sbt check". The agent left it because it describes routing, not
     an instruction.
  4. Unconfirmed ugrep details: whether ugrep accepts abbreviated options, and
     what --format-open does. Every prefix of a refused option name is refused, to
     be safe.

  The narrow code-reviewer pass (work order 51) is running. It only checks that
  work order 50 is deny-only and its text is accurate. When it reports, I'll
  update phase-05-status.md and stop for you to ratify work orders 45 to 50
  together. Nothing has been committed.

  STATUS: BLOCKED-ON (work order 51 is running; then your ratification)
