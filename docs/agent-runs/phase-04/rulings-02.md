# Phase 4 rulings 02 (human, on work order 02; recorded by orchestrator)

Validator: the human ran `bash .claude/hooks/validate-agent-files.sh` after factory-engineer's final edit. Output: `human-validate-agent-files.txt` (383 shell-level passes, 0 failures; hooktest 57 passed, 0 failed).

1. **Fail-open window.** The guard's rc=1 window during live editing is recorded under known limitation 8. Carry-over: edit guards on a copy and swap them in.
2. **Rule 12 use.** The Read after refusal 1 was the designated tool and is allowed. The Write-plus-loop after refusal 2 was a retry of the refused intent and is recorded as a **rule 12 incident** (factory-engineer, work order 02, refusals 2 and 3 in `work-order-02-report.md`).
3. **Carry-overs:** fallback-mode newline gap in executable-location checks; `sc_json_get` python3 fallback without `-I` in `lib-policy.sh`; remaining false positives (awk with `|` in a regex; `rm`, `tee`, `git` inside quoted patterns; commands where masking is off).
4. Next: code-reviewer pass on the work order 02 diff, scoped to no weakened protection, the four false positives, and the rule 12 wording. Stop after the review for ratification.
