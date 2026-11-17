# Phase 5 rulings 20 (human, after work order 41; recorded by orchestrator)

These edits complete the single v2 iteration of the adjudication prompt.

1. **Remove the DBLP four-digit suffix guidance.**
   - The human cites a Phase 5 ruling that the DBLP homonym number is never a matching feature.
   - The human's gold labels partly relied on DBLP disambiguation, so the LLM must not be taught to use it.
   - Strip DBLP homonym suffixes from the names in the evidence sent to the LLM, consistent with the rest of the matcher.
   - Add a test that no rendered prompt contains a four-digit homonym suffix.
   - Keep the ORCID guidance.
2. **Balance the evidence-strength wording.**
   - Keep the sentence that missing overlap is weak evidence on its own.
   - Add its counterpart: a shared name and venue alone is also weak evidence, because common names are often shared by different researchers.
   - The accept, reject, and abstain definitions stay balanced.
3. **Bump the prompt hash in the cache key** to match the edited prompt.
4. **Then, in order:** run the full check; run the dry run with the same settings, scope, and a new out-dir; stop for the human's security review.
5. **Do not commit.**

## Orchestrator notes

1. **Consistency question (for the human).** The orchestrator found no ruling in `rulings-01` to `rulings-19` that says the DBLP homonym number is never a matching feature. The current match policy `er-v2` does use it:
   - **Deterministic rules** (work order 17 report, "Policy"):
     - two DBLP mentions with different homonym numbers → REJECTED (`DBLP_HOMONYM_DISTINCT`);
     - the same homonym number with the same name → ACCEPTED.
   - **Feature:** `name.homonym_both_present` is in the feature set.
   - **Consequence:** stripping the suffix from the LLM evidence is consistent with the human's intent for the LLM. It is **not** consistent with the rest of the matcher as built. If the ruling applies to the matcher too, that is a policy change. Under rulings-09 item 4 and rulings-19 item 2, that change would be evaluated against the frozen labels in a later phase.
   - The human's labels partly relied on DBLP disambiguation. That creates possible circularity in the deterministic-path metrics. This is noted as a caveat.
2. **Interpretation applied in work order 42.** "Strip suffixes from names in the evidence" is applied in two places:
   - every name string sent to the LLM, meaning the mention names and the coauthor names;
   - homonym-derived features, which are left out of the feature map sent to the LLM, for example `name.homonym_*`.

   The second part stops the LLM from inferring the suffix through the features. The agent reports exactly which fields it changed.
