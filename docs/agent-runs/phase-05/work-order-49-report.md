# Phase 5, work order 49: final review (orchestrator record)

- **Agent:** `code-reviewer`
- **Verdict:** **REQUEST_CHANGES**. The two critical findings already existed before work order 48, and both are zsh-only.

## Part A: er-v3 (work orders 45 to 47)

Clean. There are no findings above informational.

| Area | Result |
|---|---|
| Production paths | Decide only under er-v3. A config set to er-v2 is refused. |
| er-v2 | Reachable for evaluation only, and pinned to `c5172a17…8cd8`. |
| Reuse | Sound. Duplicate, foreign, and mismatched decisions are refused or counted, never accepted silently. |
| Gold-label leakage | None. |
| Version bumps | None to `rft` or the blocking key sets. |
| Work order 47 arithmetic | Reproduced. 14 queue-wide versus 3 in the test split is consistent. |

## Part B: control-plane batch (work order 48)

- **Block-probe audit (rulings-23).** The diff of `validate-agent-files.sh` and `hooktest.sh` contains only added lines. No existing deny probe or test was weakened.
- **Relaxation.** The one relaxation is `rg "terraform apply(" path` (a text-only mention), which now passes. The reviewer judges it correct.
- **`plain_search_parens` fast path.** The reviewer tried to bypass it under bash 3.2 and zsh 5.9 and found no bypass.
- **Other changes.** The traps, newline segments, literal system-binary paths, and `rg` option checks are all stricter than before.

## Findings

| # | Severity | Finding | Owner |
|---|---|---|---|
| 1 | critical (already existed; zsh only) | **`=cmd` expansion.** zsh's EQUALS option turns `=git`, `=bash`, `=rm`, `=aws`, or `=rg` in command position into the real program's path. The guard treats such a word as an unknown command and allows it. This bypasses the force-push floor, AWS checks, exec-location checks, write ownership, sudo, and `rg --pre`. | factory-engineer |
| 2 | critical (already existed; zsh only) | **zsh glob qualifier `*(e:'code':)`.** The qualifier runs code. `split_segs` turns the parentheses into segments, and the resulting command word `e:bash` is allowed. | factory-engineer |
| 3 | minor | **Lock-takeover race in `verify-tests-ran.sh`.** A stale lock is replaced with `rm` then `mkdir`, and the EXIT trap removes the lock unconditionally. Two hooks firing at once could both hold the lock. | factory-engineer |
| 4 | minor | **Crash and deny are indistinguishable.** Because a crash now becomes rc=2, block probes cannot tell a crash from a policy deny. The argument-less probes pass through the crash path. | factory-engineer |
| 5 | minor | **Control rule 6 is overstated.** It says "only `sbt check` writes the marker", but a direct `sbt markTestRun` also writes it. | factory-engineer |
| 6 | minor | **Unsupported claim in limitation 10.** The claim about ugrep `--filter`, `--pager`, and `--view` has no evidence behind it. | factory-engineer |

Neither critical finding has been confirmed by execution. Both come from code tracing and the zsh manual. The orchestrator did **not** try to reproduce them, because doing so would mean exercising a guard bypass in the live session.

## Items for the human to decide

- **H1.** Choose how to handle the zsh criticals:
  - (a) ratify work order 48 and issue a follow-up `factory-engineer` work order with block probes; or
  - (b) fix them inside this batch before ratification.

  Either way, the live guard is open to them now.
- **H2.** Accept or reject the strengthenings beyond the brief.
- **H3.** Accept the `apply(` relaxation.
- **H4.** Accept limitation 16, and decide whether to require the lock-race fix.
- **H5.** Keep the `tools:` lines, and accept limitation 15.
- **H6.** Role files still say "run `sbt check`". Decide whether to amend them.
- **H7.** Decide whether to check ugrep options that run programs, and whether to refuse glob characters in command words.
- **H8.** Accept the er-v3 reuse interpretation, and the 14 queue-wide (3 test-split) newly eligible pairs that stay unresolved.
- **H9.** The work order 47 raw outputs exist only in session tool-results. Decide whether to regenerate and archive them before citing them.

## Further risk raised by the reviewer

`verify-tests-ran.sh` (the Stop hook) has no fail-closed trap. If it errors internally, it exits 1 and the stop is allowed. This already existed before work order 48.
