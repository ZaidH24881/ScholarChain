Everything you ruled on is done. From a clean state, sbt check now runs the first
  real tests: 3 passed, 0 failed, and 1 was skipped, which is the AwsLive test. The
  marker updated, and nothing has been committed or sent to code-reviewer.
     
  Placeholders: all 13 owners added empty .gitkeep files only, covering every module
  source root, prompts/, datasets/, infra/terraform/, scripts/, releases/,
  experiments/, load-tests/, reports/ and docs/incidents/. The seven module owners
  and rag-engineer each ran sbt check afterwards, and every run passed.
  
  First tests (test-engineer): both are in tests/contracts.
  - Contract test: checks that the JSON library (uPickle) writes an exact expected
    string, reads it back unchanged, and rejects a record missing a required field.
  - AwsLive test: fails unconditionally if it ever runs. Under sbt check it is
    skipped. When test-engineer turned the skip off for one session-only run, it
    failed with its message, which proves the skip is what keeps it out.

  Clean-state rerun (my own check): I ran sbt clean (no compiled classes remain),
  then sbt check:
  [info] Passed: Total 3, Failed 0, Errors 0, Passed 3, Ignored 1
  [info] markTestRun: updated /Users/zaidhaidry/ScholarChain/.claude/.last-test-run
  [success] Total time: 1 s, completed Nov 11, 2026, 10:31:40 PM
  The marker changed from 04:30:58Z to 2026-11-12T04:31:40.566474Z sbt check: tests
  passed. sbt clean leaves empty target/ folders behind, but they're ignored by git.

  .gitignore:
  # --- Secrets and local environment (never commit) ---
  .env
  .env*
  *.pem
  *.key

  # --- Claude Code local and generated state ---
  .claude/.last-test-run
  .claude/settings.local.json

  # --- Terraform state and caches ---
  *.tfstate
  *.tfstate*
  .terraform/
  *.tfplan
  crash.log

  # --- sbt / Scala build output and IDE caches ---
  target/
  project/target/
  project/project/target/
  project/project/project/
  .bsp/
  .bloop/
  .metals/
  .scala-build/
  .idea/
  .vscode/
  metals.sbt

  # --- OS noise ---
  .DS_Store

  Things the agents raised:
  - Spark ruling is a phase decision, not yet a project rule. It's recorded in
    docs/agent-runs/phase-02/rulings-01.md. Making it binding in CLAUDE.md is a
    constitutional change: factory-engineer would prepare it, then it needs your
    ratification and a fresh session. Say if you want that.
  - No way to run AwsLive tests yet. Adding --include-tags=AwsLive on the command
    line does not override the build's exclusion. A future live-AWS test run needs a
    build-engineer setting.
  - The AwsLive tag only works in tests/contracts. The other test projects need it
    moved to a shared place, which is a build-engineer decision.
  - scripts/check.sh doesn't exist yet. It's in the script-authority table, and
    infra-engineer owns it.
  - The aws-docs and aws-api servers can't start because uvx isn't installed. The
    github and terraform servers also failed to connect this session.
  - dockerLocal is still unverified because Docker isn't running.
  
  All reports and my checks are saved in
  docs/agent-runs/phase-02/work-order-02-03-report.md, next to the earlier work
  orders and rulings. I left your own files, orchestrator-summary.md and
  rulings-01-prompt.md, unchanged.
