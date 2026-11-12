# Phase 03 — Human rulings, round 4 (relayed to the orchestrator on 2026-11-12)

1. **Ratification timing:** rule 12 and the CLAUDE.md bullet (work order 09) are ratified at phase close.
2. **Guard line declined:** the guard-dangerous.sh line from work order 04 is DECLINED. Dataset scripts, including the validator and its test, remain human-run. The human's runs are recorded in `human-validate-manifest.txt` and `human-test-validate-manifest.txt`.
3. **docs/agents.md cleanup:** factory-engineer reverts the two dataset-script rows and their explanation from work order 04, and records in docs/agents.md that dataset validation is a human-run gate. Edit tool only; run the validator.
4. **Carry-over:** the temp-directory search false positive (work order 09) is a carry-over, with no change now.
5. **License verification:** the orchestrator uses WebFetch on the license and source URLs cited in the manifest for dblp, OpenAlex, ORCID, and Crossref. It confirms that the license, the access method, and any restrictions match the official pages, reporting each as VERIFIED, MISMATCH, or NO SOURCE CITED, with the URL. Results go in `license-verification.md`.
6. **Code review:** code-reviewer reviews the full Phase 3 diff since the phase-02 tag, against the Phase 3 work order and gate in `prompt.md`, including `license-verification.md`. Major findings are blocking; minor findings are reported separately.
7. **Do not commit.**
