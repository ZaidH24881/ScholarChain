# Work order 21 report (documentation-engineer): docs/reproduce.md for ruling C1, recorded by the orchestrator

STATUS: COMPLETE. Only docs/reproduce.md changed (+238/-37).

## Changes
- **New section 3.1, "AWS credential modes (human ruling C1)"** (lines 135-290). It covers:
  - env mode and its 15-minute lifetime;
  - why profile mode is required: Neptune takes 15-25 minutes, and role chaining was denied;
  - the credential_process profile shape;
  - the name rule;
  - why exported keys are cleared;
  - the safety checks, log lines and exit codes;
  - the `credential_mode` field (`deployment-record/3`, `pipeline-run-record/2`);
  - the self-test;
  - the profile-mode preamble.
- **Profile-mode notes** in the plan, deploy, rollback and cleanup steps, in section 6 and in section 13. Every schema mention is updated, which closes review finding P14-C-4.
- **Checks:** the link check passed. `scripts/check.sh --help` was replayed and lists `--credentials-selftest`.

## Unverified items (disclosed on the page)
- The Terraform provider's renewal of credential_process credentials rests on the ruling; the CLI half is cited from the AWS CLI User Guide.
- The live profile path has not run yet; plan 03 is the first live check.
- The step 2 gate list in reproduce.md does not yet name `record-parsing` or `credential-modes`. Carried to Phase 15.

Refusal: row 31.
