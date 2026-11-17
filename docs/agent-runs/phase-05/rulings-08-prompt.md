Rulings on work order 18:

Fix the SAME_WORK_DISTINCT_POSITIONS bug now: it applies only to two mentions from the same source dataset with different author positions on the same work. Add tests, including the OpenAlex–Crossref same-person case. Regenerate the queue as v3 if any strata change; keep the seed, pair IDs where possible, and the er-split-v1 rule; labels stay empty.
Yes: domain-engineer bumps entity-resolution.policy-version to er-v2, then entity-resolution-engineer matches it, before the freeze.
Then send work orders 17, 18, and these fixes to code-reviewer as one review of the final queue.
Once the review approves, the queue is frozen. After I label, no policy change regenerates it; later changes are evaluated against the frozen labels.
One sbt at a time; narrow tasks for agents, full check by you. Do not commit.
