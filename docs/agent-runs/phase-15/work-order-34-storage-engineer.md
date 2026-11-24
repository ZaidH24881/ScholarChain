# Work order 34: storage-engineer, P15-5-1 to P15-5-3

Read common-rules.md, review-report.md (round 5), work-order-33-report.md. modules/storage only; no sbt (the slot is granted by the orchestrator later); report STATUS: BLOCKED-ON. Time-box 20 minutes.
1. P15-5-1: after decoding, require researcherIds non-empty for RESEARCHER_PROFILE and COLLABORATION_PATH and topicIds non-empty for TOPIC (what `of` guarantees); one negative test per kind; a baked vector written by the old code must still pass.
2. P15-5-2: make the scan-reject failure line say the reasons that are available, or correct the doc comment.
3. P15-5-3: apply the '=' replacement to every LOAD_DETAIL detail, keeping load-stores.sh parsing; test with hostile text.
