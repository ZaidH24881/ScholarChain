STATUS: COMPLETE for the Phase 4 Hadoop chain. The final narrow re-review
  returned APPROVE: the remaining major is resolved, with no critical or major
  regressions. Nothing is committed.

  My verification
  - sbt check: run plain, exit 0. All 604 tests pass: entity resolution 101,
    core 348, hadoop 106, adversarial 45, contracts 4. The marker is
    2026-11-16T05:31:56Z, and no source file is newer.
  - Local bounded pipeline: succeeded. I read the _run-manifest.json,
    _run-summary.json and label-index files with Read, and they are complete.

  What the Phase 4 work order asks to be reported
  - Job graph: J01 DBLP extract → J02 source normalize → J03 identifier extract
    → J04 blocking → J05 candidate features → J06 team expansion → J07 export.
    Spark reads only j07-export/.
  - Key-value contracts:

  ┌──────┬─────────────────────────────────────────┬────────────────────────┐
  │ Job  │             Map output key              │        Produces        │
  ├──────┼─────────────────────────────────────────┼────────────────────────┤
  │ J01, │                                         │ source envelopes       │
  │  J02 │ <SOURCE>\t<recordId>                    │ (including work-topic  │
  │      │                                         │ links)                 │
  ├──────┼─────────────────────────────────────────┼────────────────────────┤
  │ J03  │ L\t<linkId>, J\t<joinKey>, S\t…         │ identifier links, join │
  │      │                                         │  keys, conflicts       │
  ├──────┼─────────────────────────────────────────┼────────────────────────┤
  │      │ block key, then a count marker or a     │ candidate blocks,      │
  │ J04  │ member ID, sorted within the block      │ written one sub-block  │
  │      │                                         │ at a time              │
  ├──────┼─────────────────────────────────────────┼────────────────────────┤
  │      │                                         │ compact pair           │
  │ J05  │ <entityType>\t<leftId>\t<rightId>       │ observations →         │
  │      │                                         │ MatchCandidate         │
  ├──────┼─────────────────────────────────────────┼────────────────────────┤
  │      │                                         │ mention teams,         │
  │ J06  │ T…, A…, P…                              │ author-paper records,  │
  │      │                                         │ all n(n−1)/2 mention   │
  │      │                                         │ pairs                  │
  ├──────┼─────────────────────────────────────────┼────────────────────────┤
  │ J07  │ <type>\t<entityKey>                     │ core-contract export   │
  │      │                                         │ files                  │
  └──────┴─────────────────────────────────────────┴────────────────────────┘

  - Partition counts (map splits / reducers): J01 2/4, J02 5/4, J03 6/4, J04
    5/8, J05 8/8, J06 5/8, J07 55/4.
  - Counters: every required pipeline counter is reported. In every job the
    exclusive outcome counters (accepted, duplicate, conflict, rejected, out of
    scope) sum exactly to the input count.
  - Rejected records: none in the samples. Rejecting malformed records, counting
    each rejected record once, is covered by tests.
  - Output paths: <output-root>/run_id=<id>/dataset_snapshot=<tag>/<job>/, with
    the run manifest and summary at the run root, plus a label index.
    - Local run ID: run-5ac532a0065fe7e6214f1f5590b6ea1d.
    - Snapshot:
      crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13.
  - Maximum team size: 17, on doi:10.1201/9781420011296.ch29.
  - Largest pair expansion: 136.
  - Largest blocking group: 4, before and after splitting. Separate tests cover
    25-member and 60,000-member common-name blocks; the 60,000-member test runs
    on a 64 MB heap.

  Still needs you
  1. Script syntax check: run bash -n scripts/run-bounded-pipeline.sh, and
     record it as docs/agent-runs/phase-04/human-bash-n-smoke-script-3.txt. The
     script has changed since your last check, and no check has been recorded
     for this version.
  2. Smoke-script success conditions: confirm them. A run counts as successful
     only if the manifest exists and the run ID came from the index.
     - Also decide whether a manifest commit that differs from the current HEAD,
       or a dirty-tree build, should block success. Today it only warns
       (review-28 minor 1).
  3. Phase gate and commit. The run ID is the same as last round's because the
     tree is still dirty at commit f575642. After you commit, new runs will
     carry the new commit.

  The review's two minors are carry-overs under your ruling. The other is the
  missing test for refusing an existing label-index entry (hadoop-engineer). One
  more risk is unverified until a real EMR run: on the EMR 7.x fallback,
  folder-marker objects could make the script see two index entries and fail.
  All carry-overs and incidents are listed in the summary.

  Files are in docs/agent-runs/phase-04/:
  - phase-04-hadoop-summary.md
  - work-order-28-report.md
  - work-order-28-evidence-check.txt

