# Agent Run Evidence

This directory is the cross-session memory of the ScholarChain agentic build. It records, for every phase, what the human asked for, what the owning agent reported, what independent checks found, what the human decided, and which commit was accepted.

Ownership (see `docs/agents.md`): `human-gate.md` and `commit.txt` are human-owned. Every other file here is assembled by the orchestrator (the main Claude Code session) from agent final reports and deterministic command output. No subagent writes in this directory, and no one rewrites a human decision after the fact. A correction goes in a new `repair-NN.md`.

## Directory layout

```text
docs/agent-runs/
  README.md                 this file
  versions.md               tool-version record (Claude Code, model, JVM, sbt, Scala, Terraform, AWS CLI, Docker, uv)
  phase-NN/
    prompt.md               exact work order given to the orchestrator (verbatim, human-authored)
    agent-report.md         final report of each owning agent, verbatim
    review-report.md        code-reviewer verdict, when the phase requires review
    test-report.md          test-engineer report, when the phase requires testing
    validation.txt          deterministic command output captured for the gate (optional but recommended)
    repair-01.md            one file per repair loop iteration, when applicable
    human-gate.md           human decision (human-owned)
    commit.txt              accepted commit hash (human-owned)
```

`NN` is a two-digit phase number matching the course specification (`phase-00` through `phase-17`).

## Required contents

### prompt.md

The exact work order, copied verbatim. If the orchestrator received additional human instructions during the phase, append them under `## Mid-phase human instructions`, verbatim and in order.

### agent-report.md

One section per delegated work order, in invocation order. Each section is the agent's final report, copied verbatim, using the report contract in its role file. At minimum it contains:

```text
STATUS: COMPLETE | BLOCKED-ON | FAILED
OWNER:
WORK ORDER:
FILES CREATED:
FILES MODIFIED:
COMMANDS RUN:
TEST RESULTS:
VALIDATION RESULTS:
ASSUMPTIONS:
RISKS:
MANUAL ACTION REQUIRED:
BLOCKED-ON OWNER:
BLOCKED-ON EVIDENCE:
NEXT GATE:
```

A report must never claim a command succeeded unless its output was observed. Where an agent's report includes command output, keep it verbatim.

### review-report.md and test-report.md

The verbatim final reports of `code-reviewer` (with `VERDICT: APPROVE | REQUEST_CHANGES`, and per finding: severity, file and line, failure input, expected impact, owning agent) and `test-engineer` (with exact pass, fail, and skip counts).

### repair-NN.md

For each repair iteration: the findings routed (grouped by owner), the owning agent's repair report, the rerun evidence (tests, validation, re-review), and whether the gate then passed.

### human-gate.md (human-owned)

Written by the human architect. It states:

- What was reviewed.
- What was accepted or rejected.
- Any manual changes, with files and reasons.
- Any remaining risk.
- The accepted commit hash.
- For constitutional phases, an explicit ratification statement and confirmation that the session was restarted.

### commit.txt (human-owned)

A single line with the full 40-character accepted commit hash.

## What is never stored

- **No hidden model reasoning.** Run records never contain chain-of-thought, scratch reasoning, or private deliberation. They store only the work order, the agents' final reports, deterministic command output, review and test findings, and human decisions.
- No secrets, tokens, credentials, or `.env` contents. Redact any that appear in command output before archiving, and record the redaction.
- No edited-after-the-fact agent output. If a report was wrong, keep it and add a repair record.

## Legacy note

`phase-00/report.md` predates this format and combines the agent output, human gate, repairs, and accepted commit in one file. It is left as-is. Phases from `phase-01` onward use the layout above.
