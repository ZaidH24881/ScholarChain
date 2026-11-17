Edit v2 before the dry run (this remains the single v2 iteration):

Remove the DBLP four-digit suffix guidance. Per the Phase 5 ruling that the DBLP homonym number is never a matching feature, and because my gold labels partly relied on DBLP disambiguation, the LLM must not be taught to use it. Strip DBLP homonym suffixes from names in the evidence sent to the LLM, consistent with the rest of the matcher, and add a test that no rendered prompt contains a four-digit homonym suffix. Keep the ORCID guidance.
Balance the evidence-strength wording: keep the sentence that missing overlap is weak evidence on its own, and add its counterpart, that a shared name and venue alone is also weak evidence, because common names are often shared by different researchers. The accept, reject, and abstain definitions stay balanced.
Bump the prompt hash in the cache key accordingly. Then the full check, then the dry run with the same settings, scope, and a new out-dir, and stop for my security review.
Do not commit.
