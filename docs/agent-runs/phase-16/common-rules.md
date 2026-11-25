# Phase 16 common rules for every work order

Read first: docs/agent-runs/phase-16/prompt.md (rulings P16-R0 to R8), plan.md, human-rulings.md, and docs/agent-runs/phase-15/common-rules.md (applies with "Phase 16").

- A refusal ends that line of work: stop it, report it verbatim, never reword, split, retry or switch tools. List and search only named directories without Terraform state (docs/agent-runs, datasets, modules, tests, prompts, experiments, target, releases). Never the repository root or infra/terraform.
- Create and change files only with Write and Edit, absolute paths. No shell redirects or heredoc files into the repository.
- No AWS, no LLM, no network, no credentials. No sbt unless the orchestrator grants you the slot; narrow tasks, foreground, `-batch`; never `sbt check` or `markTestRun`.
- Python under experiments/scripts/ is written by you and run by the human. You never run it and never inline its computation. Plain inline counting or reading is fine.
- Scripts: Python 3.9+, standard library only, deterministic (sorted output, seed 20261124), no network, read only named inputs, `--self-test` with small hand-checkable cases, print sha256 of every input and output and greppable STEP lines. Bootstrap: 1000 resamples, percentile 95% CI. No repeats: print "single run". Zero denominators print n/a with the counts. Self-contained files (no shared module).
- **Manifest location is experiments/evaluation/p16-evaluation.json (human ruling 6); every mention of experiments/manifests/p16-evaluation.json in a work order means that path.** It is produced by the human-run experiments/scripts/p16_freeze.py (ruling 5).
- Avoid the refused shapes seen so far: `find` or `ls -R` on a variable path, a `$VAR` beside a file path in a loop, awk or jq programs with `$`, inline Python or a shell line that names a `.py` or `.json` file as a program argument. If a guard refuses, that line ends: report it. Use Read for files. Do not take an equivalent route to the same data.
- Every script first checks experiments/evaluation/p16-evaluation.json: it exists, and each listed file the script reads matches its sha256; else exit 4. Refuse to overwrite existing raw output.
- Raw output: experiments/p16-<group>/raw/<UTC-label>/. Derived tables: experiments/results/p16-*.csv.
- No production code (P16-R8). No tuning. Negative results stay. No claim without recorded evidence; separate read facts from inference.
- Touch only the files your work order names; others run in parallel. No commit, tag or push.
- Report under 120 lines: files, commands with exit codes, findings, risks, open questions, and the exact human commands (unwrapped, literal values, one per block). Stop and report at +50% of the estimate.
