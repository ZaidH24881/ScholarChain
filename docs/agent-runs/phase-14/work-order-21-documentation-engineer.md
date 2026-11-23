# Work order 21: documentation-engineer, docs/reproduce.md for credential profile mode (ruling C1)

Authority: docs/agent-runs/phase-14/human-rulings.md, "Ruling C1". The facts come from docs/agent-runs/phase-14/work-order-20-report.md and the scripts' own header and usage text (scripts/lib/common.sh, the credentials header section; scripts/README.md). Read them with `Read`.

## Tasks (docs/reproduce.md only)
1. Add a subsection on AWS credential modes where the human-run scripts' credentials are introduced, and cross-reference it from the deploy and Stage C sections. It must cover:
   - **Env mode:** the `aws configure export-credentials --format env` export. Its credentials last about 15 minutes (observed 01:47:02Z to 02:01:56Z on 2026-11-23).
   - **Why profile mode is required for long runs:** the full apply creates Neptune (15-25 minutes), so env credentials would expire mid-apply. Role chaining was denied.
   - **Profile mode:** `SC_AWS_PROFILE=<name>`, with a credential_process profile that the human creates in their own AWS config. Describe the shape only (`credential_process = aws configure export-credentials --profile <login-profile> --format process`, plus the region). The aws CLI and the Terraform AWS provider re-run it on expiry. The scripts clear exported keys because env credentials take precedence over `AWS_PROFILE`. The name rule is `^[A-Za-z0-9_.-]{1,64}$`.
   - **Safety checks kept:** the account check, us-east-2 only, temporary credentials only (AKIA refused, session token required), and values never printed. Profile mode is refused under CLAUDECODE.
   - **Log lines and exit codes:** from the work order 20 report.
   - **Record field:** `credential_mode`. Update the record schema names: `deployment-record/2` becomes `/3` at about lines 675, 982, 1853 and 1881, and the pipeline record becomes `/2`.
   - **The session preamble for profile mode**, as in docs/agent-runs/phase-14/stage-b-commands.md, section "Stage C from ruling C1 onward".
2. Wherever reproduce.md shows the env export before a long-running script (plan, deploy, rollback), add a note that profile mode is required for a full apply.
3. Do not touch any other file. Do not run any script under scripts/ other than `bash -n`, and do not run any AWS command. A hook refusal ends that line of work (control rule 12).
4. Report: STATUS, the sections changed with line ranges, and the commands run.
