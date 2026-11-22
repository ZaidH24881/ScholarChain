# Phase 13 common rules for every work order (orchestrator, 2026-11-21)

Every Phase 13 work order includes these rules by reference. Read first, in this order:
`docs/agent-runs/phase-13/prompt.md` (the phase prompt and rulings P13-R1 to P13-R14),
`docs/agent-runs/phase-13/human-rulings.md` (dialog rulings Q1 to Q4; binding), and
`docs/agent-runs/phase-13/standing-instructions.md`. Where a work order and a ruling disagree, the
ruling governs: stop and report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: human`.

## No credentials, no cloud calls, no spend (P13-R1)
- No agent has or obtains AWS credentials. Never run the aws CLI, `terraform plan`, `apply`,
  `destroy`, `import`, `show` of a real plan or state, or any state command. Never read `~/.aws`,
  `.env*`, keys, `*.tfstate*`, or `*.tfplan` files.
- Allowed: `terraform fmt`, `terraform fmt -check -recursive`, `terraform init -backend=false`,
  `terraform validate`, `terraform version`, `bash -n`, `shellcheck`, `jq` on repository files you
  wrote or on fixtures, and `git` read-only commands that your role fence allows.
- Use `terraform -chdir=<dir> ...` instead of `cd <dir> && ...`.
- Never execute a script under `scripts/` unless the work order names it AND the script-authority
  table in `docs/agents.md` lists you as an executor. The human-only scripts (`deploy.sh`,
  `rollback.sh`, `run-bounded-pipeline.sh`, `run-experiment.sh`, `archive-evidence.sh`,
  `cleanup.sh`) are never executed by any agent, including their `--dry-run` and `--help`; only
  `bash -n` and `shellcheck` read them. If a hook refuses `bash -n` on one of them, report the
  verbatim refusal and rely on `shellcheck`.
- No network beyond dependency resolution (sbt, Terraform provider registry) and the local Docker
  daemon.

## Process (agents with Bash)
- Read files with `Read`. List with `ls` or `find`. Create files with `Write`, edit with `Edit`.
- If you search, use `rg -F -n "<word>" <path>`, one command per Bash call, no pipes, redirects, or
  compound commands. The fixed string must be a plain word or identifier (letters, digits, spaces,
  `-`, `_`, `.`). It must never contain `aws`, `terraform`, `apply`, `destroy`, `CLAUDECODE`
  followed by `=`, or a script path.
- Never put file content into a shell command (`echo`, `printf`, heredocs). Use `Write`.
- sbt: only when the work order says so; narrow task, foreground, `-batch`, from
  `/Users/zaidhaidry/ScholarChain`. Never `sbt check`. One JVM at a time (8 GB RAM). Never run
  `docker build` while an sbt process runs (P13-R5). No process tools (`ps`, `kill`, `pkill`,
  `lsof`).
- A refusal by a hook, a permission rule, or the classifier ends that line of work (control rule
  12). Report `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner. Never retry the
  intent in another form.
- No commits, tags, or pushes. Never write `releases/approvals/**` (human-owned, P13-R3).

## Region, account, environment
Region `us-east-2` only. Environment name `dev` (the only approved environment). No profile or
credentials in any file. Terraform state for `dev` is LOCAL on the human's machine for the whole
course window (human ruling Q3); it stays gitignored and agents never read it.

## Report
Use your role file's report contract. List every changed file, every command run with its exit
code, and every open question. If you changed source or build files (`*.scala`, `*.sbt`,
`modules/**`, `tests/**`, `prompts/**`, `project/**`, `build.sbt`), report
`STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator` for the full `sbt check`.
