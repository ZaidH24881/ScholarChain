# Phase 15 common rules for every work order (orchestrator, 2026-11-23)

Every Phase 15 work order includes these rules by reference. Read first:
- `docs/agent-runs/phase-15/prompt.md` (the phase prompt and rulings P15-R0 to P15-R8);
- the parts of `docs/agent-runs/phase-14/standing-instructions.md` and `docs/agent-runs/phase-14/human-rulings.md` that your work order names (all earlier rulings stay in force);
- `docs/agent-runs/phase-14/common-rules.md`: its sections "no credentials", "Process", "Region, account, environment" and "Report" apply unchanged, with "Phase 15" for "Phase 14" and "Stage A" meaning the whole phase.

Reminders that were violated before, and Phase 15 additions:
- Agents hold no AWS credentials and make no AWS, Anthropic or Voyage call. No `terraform plan/apply/state/show`. Never read `terraform.tfstate*`, `*.tfplan`, `.env*`, keys, `~/.aws`, or `~/scholarchain-secrets`.
- Searches name specific files or file types. No recursive search under `infra/terraform` (interim rule, incident I-12) even after the guard changes.
- A refusal ends that line of work (control rule 12). Report it verbatim. Never reword, split, re-quote, or switch tools to get the same result. Reading with `Read` and writing with `Write`/`Edit` are the designated tools.
- Shell write targets: none, except what your work order names. Use `Write` and `Edit` for files; absolute paths always.
- 8 GB RAM: one sbt OR one docker at a time across the whole session. Run sbt ONLY when your work order grants the sbt slot, narrow tasks only, foreground, `-batch`. Never `sbt check`, never `sbt markTestRun`.
- Do not edit files outside your ownership. Parallel work orders are running: touch only the files your work order lists.
- Determinism, bounds, typed errors, provenance, and a feature test for each behavior change (CLAUDE.md) apply.
- No commit, tag, push. Never write `releases/approvals/**`.
- No tuning of results: experiments report what happened (P15-R5). No text may claim a result that has no recorded evidence.
- Time is short (phase target 2026-11-24 12:00 CST). Choose the minimal correct change; do not refactor. Stop and report when you pass your time-box by more than 50%.
- Report: your role's contract, concise (aim for 150 lines or fewer), with changed files, commands with exit codes, tests added, risks, and open questions.
