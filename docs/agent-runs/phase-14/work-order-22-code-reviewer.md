# Work order 22: code-reviewer, quick review of the ruling C1 script diff only

Scope: only the changes made by work order 20, as the human directed. Read:
- docs/agent-runs/phase-14/human-rulings.md, "Ruling C1" (the requirements);
- docs/agent-runs/phase-14/work-order-20-infra-engineer.md;
- docs/agent-runs/phase-14/work-order-20-report.md.

Changed files:
- scripts/lib/common.sh: `sc_guard_credentials` and its helpers, and the credentials header section;
- scripts/lib/test-credentials.sh (new);
- scripts/check.sh: gate 7c and `--credentials-selftest`;
- scripts/run-bounded-pipeline.sh: its credential block, load_conf and the record;
- scripts/deploy.sh and scripts/rollback.sh: the record and `credential_mode`;
- the header and usage text of plan.sh, smoke-test.sh, cleanup.sh, archive-evidence.sh and run-experiment.sh;
- scripts/README.md;
- scripts/config/bounded-pipeline.dev.example.conf.

Recorded test output from the owner:
- `credential-mode self-test: passed=37 failed=0` on bash 3.2.57;
- records self-test 11/11;
- `bash -n` and `shellcheck -x` clean;
- `/bin/bash scripts/check.sh --skip-sbt` exit 0.

Questions:
1. **Credential leakage.** Can a credential value reach stdout, stderr, a log, a tee, a STEP line, argv, xtrace or a file outside SC_TMP? Check the capture-file mode and cleanup on every exit path, including the error trap, and the redaction of a failed export.
2. **Mode correctness.** In profile mode, are stale env credentials cleared before every aws and terraform call? Does terraform inherit `AWS_PROFILE`? Is env mode unchanged? Do the account check and the Region rule still run in both modes, before any mutating call?
3. **Temporary-only rule.** Is AKIA refused and a session token required in both modes? Is the parsing of the `export-credentials` output safe (no eval) for quoted values?
4. **The CLAUDECODE refusal of profile mode.** Is it sound? Can the self-test exception be reached by an agent run of plan.sh or smoke-test.sh?
5. **Tests.** Would the self-test fail if any of these regressed? Does it read no real ~/.aws and make no AWS call?
6. **Records.** Is the schema bump to `deployment-record/3` and `pipeline-run-record/2` consistent, and do no readers or validators remain on the old names?

Return APPROVE or REQUEST_CHANGES with findings (file:line, severity, owner). Do not review outside this diff.
