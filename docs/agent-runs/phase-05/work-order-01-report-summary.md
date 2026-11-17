Phase 5 is stopped, as your standing instructions say: the repository samples
  can't produce 250 candidate pairs. The entity-resolution-engineer changed no
  files and wrote no queue or labels.

  Pair count. The agent's fresh count was refused by the guard, so the number
  comes from the recorded Phase 4 run in
  docs/agent-runs/phase-04/work-order-09-orchestrator-pipeline-run.txt. I
  re-read that file and the figures match:
  - Researcher pairs: 41 (MATCH_CANDIDATES_AUTHOR_MENTION = 41).
  - Work pairs: 0. Works that share a DOI get the same work ID, so they never
    become candidates (SAME_ENTITY_ID_PAIRS_SKIPPED = 12).
  - Thin source: only 76 author mentions in total, and just 6 from DBLP. Most of
    the DBLP excerpt is incollection records, which the record-type filter
    removes.

  So it's 41 against the 250 required, and work resolution can't be evaluated at
  all yet. That run used the older key set rbk-v1. The agent expects rbk-v2 to
  give the same count, but that hasn't been checked.

  Guard refusal. The agent ran sbt with its output piped into grep. The guard
  read the word source after a | in the grep pattern as a source command reading
  from a pipe. That's probably a text-matching false positive of the kind
  already accepted as known limitation 1. The agent stopped and didn't retry,
  which is correct. Piping into grep also went past "Bash only for sbt", so
  future work orders will say to run sbt with no pipes.

  Proposed handling of the carry-overs (not implemented yet):
  - Missing ORCID/OpenAlex profile names: treated as absent, never as a match or
    a mismatch. A profile can link to a researcher only through a shared ORCID
    or OpenAlex ID.
  - 0.93 boundary: a score of exactly 0.93 is accepted and never sent to the
    LLM. The LLM only sees scores from 0.65 up to but not including 0.93.
    Exactly 0.35 is unresolved, not rejected.
  - TRUNCATE: stays unsupported. When large blocks are split, pairs that end up
    in different sub-blocks are counted against coverage.

  What I need from you:
  1. Fetch: run the bounded fetch scripts. You need enough mentions for 250 or
     more pairs, plus works that don't share a DOI so work pairs exist. The DBLP
     refresh with real article/inproceedings records is already on the
     carry-over list.
  2. Prompt ownership: should the adjudication prompt and its schema live in
     modules/entity-resolution resources, or in prompts/** under rag-engineer?
  3. Guard refusal: do you accept it as a known false positive? If not, the fix
     goes to factory-engineer.

  Work I'll route when we resume:
  - domain-engineer: the core config has no setting for the LLM call limit or
    the adjudication model ID. It also can't load just the entity-resolution
    settings without cloud keys, which a local queue or evaluation run won't
    have. This has to land before the entity-resolution work is re-issued.
  - build-engineer (later): the Bedrock SDK dependency, only once you approve
    real calls.
  - factory-engineer: the role file lists Grep and Glob, but neither the agent
    nor I had those tools this session. Directory listing only worked through
    sbt.

  I wrote the report record to docs/agent-runs/phase-05/work-order-01-report.md.
  Once you've fetched the data and answered the questions above, I'll send the
  domain-engineer config work first, then re-issue work order 01 in a fresh
  context. Nothing has been committed.
