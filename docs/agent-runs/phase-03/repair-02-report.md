Work order 11b is done, and I've stopped as you asked. The agent hit no
  refusals and didn't re-fetch any page or run any script beyond bash -n.

  I checked a few things myself:
  - All 8 sample checksums are unchanged.
  - The unsourced sentence about the OpenAlex licence is gone from both the
    manifest and the OpenAlex schema note.
  - The OpenAlex licence now points to the overview page, notes that the
    verification was my WebFetch result as accepted by you, and the manifest is
    at version 2.2.0.
  - Nothing was written outside datasets/.

  What changed:
  - Licence: the overview page ("However you get it, all the data is free and
    open under CC0.") is the main citation and the pricing page is the second.
    The CC0 legal-text file stays as the licence text, but the notes say it
    isn't what establishes the licence's scope.
  - Minor 7: fetch-dblp.sh and fetch-orcid.sh now refuse --full without approval
    before creating any directory or making any network call. The OpenAlex and
    Crossref scripts already did.
  - Minor 8: the environment can only lower the download time limit, to a whole
    number from 1 to 60 seconds. Anything else is refused with exit 2. The
    full-download limits are now named constants, usable only after the approval
    check passes.
  - Tests: 12 new offline cases, using a stub curl that logs any call. One case
    proves the stub actually intercepts calls. Others check that --full exits
    with code 3 and makes no calls in all four fetch scripts, and that invalid
    time limits are refused.

  Please run in your own shell:
  bash datasets/scripts/validate-manifest.sh
  bash datasets/scripts/test-validate-manifest.sh
  Expected output:
  - OK: 4 datasets, 8 samples, 199067 bytes of samples, 10 sample links
  - 45 passed, 0 failed

  No one has parsed the manifest since this edit, so your run is the first check
  of its YAML and of the new tests. If you save the output under
  docs/agent-runs/phase-03/ as before, I'll check it and then start the scoped
  code-reviewer re-review of M1 and the minor fixes. The report is in
  docs/agent-runs/phase-03/work-order-11b-report.md. Nothing is committed.
