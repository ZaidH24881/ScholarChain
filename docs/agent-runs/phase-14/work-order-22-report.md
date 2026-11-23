# Work order 22 report (code-reviewer): ruling C1 script diff, recorded by the orchestrator

VERDICT: APPROVE, with no critical or major findings.

- **Leakage: none.** xtrace is off while credentials are handled; captures go to 0600 mktemp files under the mode-700 SC_TMP; values are parsed with `read` and no eval; only the key prefix and the presence flags are kept; files and variables are removed before any refusal; SC_TMP is removed on every exit path; failed-export stderr is redacted; `sc_on_err` prints the unexpanded command text only.
- **Modes: correct.** Profile mode clears five variables, then exports AWS_PROFILE. Terraform inherits it, and no provider block sets profile, access keys or a credentials file. In every script the order is region, then credentials, then the account check, then any aws call. Env mode is structurally unchanged, plus the AKIA refusal.
- **Temporary-only rule:** enforced in both modes.
- **The CLAUDECODE refusal: sound.** The exception needs the run's own fresh, randomly named SC_TMP, which an agent cannot know in advance.
- **Tests:** they catch every specified regression, make no AWS call and do not read ~/.aws.
- **Records:** `deployment-record/3` and `pipeline-run-record/2` are consistent, and no reader uses the old names.

## Minor findings
| ID | Finding | Disposition |
|---|---|---|
| P14-C-1 | No test covers quoted values or the `set ` prefix in the export output. The parser is safe as written. | Carried to Phase 15 (infra-engineer). |
| P14-C-2 | A pipeline config `SC_AWS_PROFILE` line is ignored without a WARN when the environment value is set. The environment value correctly wins. | Carried to Phase 15 (infra-engineer). |
| P14-C-3 | The mode-600 check does not detect removal of the `chmod 600`, because mktemp already creates 0600 files. | Carried to Phase 15 (infra-engineer). |
| P14-C-4 | docs/reproduce.md still says `deployment-record/2`. | Covered by work order 21. |

Residual risks noted by the reviewer, none of them new:
- Env mode under `bash -x` would print values; the scripts never set xtrace.
- In env mode the aws CLI can still read ~/.aws/config under an agent.
- Exporting SC_AWS_PROFILE in the shell that starts Claude Code makes agent smoke and plan runs exit 4.
- The live credential_process path is first exercised by plan 03.
