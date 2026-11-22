# Work order 15 report (factory-engineer, repair round 2), as returned (condensed)

STATUS: BLOCKED-ON human: ratification of the text changes, then a fresh session. No privilege delta.

Validator: `bash .claude/hooks/validate-agent-files.sh` exit 0; 555 shell-level passes, 0 failures; hooktest 334 passed, 0 failed.

**P13-2-3.** Both texts now name both writers of `evidence/**`:
- the `lib-policy.sh:348` refusal message for `generated` paths;
- the comment at `validate-agent-files.sh:271`.

No probe matched the old message text, so no probe changed. Diff of the message:
```
-  ... evidence/** by scripts/collect-evidence.sh."
+  ... evidence/<utc>-<sha12>/ by scripts/collect-evidence.sh, and evidence/<name>-cloudwatch/ by the human-run scripts/archive-evidence.sh."
```

**P13-2-4.** Outputs-file sentences now say "after every successful apply" in:
- `deploy-engineer.md:28` and `incident-responder.md:18`;
- `deploy.md:55`, `incident.md:17`, and `rollback.md:36`;
- `docs/agents.md:351` (changelog item 8).

A search found no other outputs-file sentence. State-backup sentences are unchanged.

**Changelog:** item (9) added for repair round 2, work order 15.

**Files:**
- `.claude/hooks/lib-policy.sh`, `.claude/hooks/validate-agent-files.sh`
- `.claude/agents/deploy-engineer.md`, `.claude/agents/incident-responder.md`
- `.claude/commands/deploy.md`, `incident.md`, `rollback.md`
- `docs/agents.md`

The cumulative uncommitted Phase 13 control-plane diff is 8 files, +148 and -50.

**Refusal (not retried):** an awk PASS counter on the validator output was refused: "Blocked: Executing '/^pass/{s++}' is denied: it is outside the approved script locations." (limitation 1). The validator's own summary lines give the counts.
