Rulings:

Ratify rule 12 and the CLAUDE.md bullet at phase close.
Decline the guard line. Dataset scripts, including the validator, remain human-run; my runs are recorded in human-validate-manifest.txt and human-test-validate-manifest.txt. Use the factory-engineer agent to revert the two dataset-script rows and their explanation from work order 04, and to record in docs/agents.md that dataset validation is a human-run gate. Edit tool only; run the validator.
The temp-directory search false positive is a carry-over; no change now.
Then, license verification: for every dataset in datasets/dataset-manifest.yaml (dblp, OpenAlex, ORCID, Crossref), use WebFetch on the license and source URLs cited in the manifest and confirm that the stated license, the access method, and any restrictions (such as Crossref abstracts) match the official pages. Report each one as VERIFIED, MISMATCH, or NO SOURCE CITED, with the URL. Save the results to docs/agent-runs/phase-03/license-verification.md.
Then use the code-reviewer agent to review the full Phase 3 diff since the phase-02 tag against the Phase 3 work order and gate in docs/agent-runs/phase-03/prompt.md, including license-verification.md. Report major findings as blocking, minor ones separately. Do not commit.
