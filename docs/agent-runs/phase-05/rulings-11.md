# Phase 5 rulings 11 (human, after the work order 24 approval; recorded by orchestrator)

1. **Queue v4 is frozen.**
   - The human's checksums are in `docs/agent-runs/phase-05/human-queue-v4-sha256.txt`:
     - `review-queue-v4.tsv` `e73d670a…7813`
     - `review-queue-v4.labeling.tsv` `fa96ea7e…3c`
     - `review-queue-v4.provenance.json` `1d8ce48e…642e`
   - The first two match the provenance values.
   - No queue file may change.
2. **Definition of "same work", added to `LABELING-GUIDE.md` only, before labelling.**
   - "Same work" means the same publication in different versions: a preprint and its published version, or duplicate records of one publication.
   - Distinct publications are different works. This includes:
     - same-titled panel statements by different authors;
     - same-titled papers with different author lists, unless the evidence shows one publication with a recording error;
     - a short or late-breaking paper versus its later full paper.
3. **Instructor guidance (recorded here for later).**
   - **Where the human records it.** The human saves it in `docs/spec/instructor-approvals.md`. That path is human-owned (`docs/spec/**`), so no agent or orchestrator writes it.
   - **Scheduling.** Schedule this with the post-labelling repairs.
   - **The adjudication workflow must run.** The LLM adjudication workflow must actually run, not just abstain.
   - **Two providers.** The adjudication client must be configurable between Amazon Bedrock and the Anthropic API. The Anthropic API is the approved fallback while the human's Bedrock quota is pending.
   - **API key.**
     - The key reaches the process only through an environment variable that the human sets in their own shell.
     - No agent reads it.
     - It never appears in the repository, logs, or reports.
   - **Limits and cost.**
     - Add a hard call limit and a cost estimate per run.
     - API costs count toward the $25 cap.
4. **After labelling.** Proceed with the post-labelling plan, and do not commit. The plan:
   1. `entity-resolution-engineer` repairs:
      - per-split weights;
      - checksum verification in `LabelJoin`;
      - refusal to regenerate a frozen version;
      - golden pair-ID tests.
   2. The adjudication client work from item 3.
   3. The full check.
   4. The label join and the gold-set evaluation on the test split.
   5. The phase-close factory-engineer batch.
