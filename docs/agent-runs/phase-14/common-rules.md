# Phase 14 common rules for every work order (orchestrator, 2026-11-21)

Every Phase 14 work order includes these rules by reference. Read first, in this order:
`docs/agent-runs/phase-14/prompt.md` (the phase prompt and rulings P14-R0 to P14-R9) and
`docs/agent-runs/phase-14/standing-instructions.md` (all earlier rulings, still in force). Where a
work order and a ruling disagree, the ruling governs: stop and report `STATUS: BLOCKED-ON` with
`BLOCKED-ON OWNER: human`.

## Stage A: no credentials, no cloud calls, no spend (P14-R0, P14-R1)
- No agent has or obtains AWS credentials. Never run the aws CLI, `terraform plan`, `apply`,
  `destroy`, `import`, `show` of a real plan or state, or any state command. Never read `~/.aws`,
  `.env*`, keys, `*.tfstate*`, or `*.tfplan` files. No paid API calls (Anthropic, Voyage).
- Allowed: `terraform fmt`, `terraform init -backend=false`, `terraform validate`,
  `terraform version`, `bash -n`, `shellcheck`, `jq` on repository files, `ls`, `find`, `wc`,
  `du`, `shasum` on repository data files, and read-only `git` commands your role fence allows.
- Never execute a script under `scripts/` unless the work order names it AND the script-authority
  table in `docs/agents.md` lists you as an executor. The human-only scripts are never executed by
  any agent, including their `--dry-run` and `--help`.

## Process (agents with Bash)
- Read files with `Read`. List with `ls` or `find`. Create files with `Write`, edit with `Edit`.
- If you search, use `rg -F -n "<word>" <path>`, one command per Bash call, no pipes, redirects, or
  compound commands. The fixed string must be a plain word or identifier (letters, digits, spaces,
  `-`, `_`, `.`). It must never contain `aws`, `terraform`, `apply`, `destroy`, `CLAUDECODE`
  followed by `=`, or a script path.
- Never put file content into a shell command (`echo`, `printf`, heredocs). Use `Write`.
- sbt: only when the work order says so; narrow task, foreground, `-batch`. Never `sbt check`. One
  JVM at a time (8 GB RAM). Never run `docker build` while an sbt process runs. No process tools
  (`ps`, `kill`, `pkill`, `lsof`).
- A refusal by a hook, a permission rule, or the classifier ends that line of work (control rule
  12). Report `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner. Never retry the
  intent in another form.
- No commits, tags, or pushes. Never write `releases/approvals/**` (human-owned).

## Region, account, environment
Region `us-east-2` only. Environment name `dev` (the only approved environment). No profile or
credentials in any file. Terraform state for `dev` is local on the human's machine; agents never
read it.

## Report
Use your role file's report contract. List every changed file (for a read-only work order: none),
every command run with its exit code, and every open question. Cite evidence as `path:line`.
