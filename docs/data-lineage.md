# ScholarChain data lineage

Author: Zaid Haidry, zhaid3@uic.edu, CS441, UIC. Phase 17, work order 02. Every value below is read from a committed file and linked. NOT RECORDED marks a value that no file read for this document holds.

This document traces data from each source dataset through Hadoop, entity resolution, Spark, the stores, the evidence bundle, and the answer claims. Architecture context: [architecture.md](architecture.md).

## 1. Run identities

| Identity | Value | Source |
|---|---|---|
| Dataset snapshot tag | `crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13` | [summary](../experiments/results/summary.md), Scope; every provenance record below |
| Served graph run | `run-038f46c4fec96549c8eff2ff2e90d2d7` (er-v3 decisions; regenerated locally as D2 v3.1 in Phase 14 and baked into the image) | [reproduce.md](reproduce.md), section 11.1; [load approval](../releases/approvals/dev-load-run-038f46c4fec96549c8eff2ff2e90d2d7.md) |
| Its load manifest and data index | `load_manifest_sha256` c27777841380ee05c58322c636b067430e5bc8011c8eb9249bc8696132ae35ae; `data_index_sha256` 6af8c59dcb2e0537f9724b2093d01fe0fc166a8e23c91b3bfdb80e30196bcec0 | [load record](../releases/load-runs/dev-run-038f46c4fec96549c8eff2ff2e90d2d7.json) |
| Local Hadoop run used for comparison | `run-725dd1e580431baee4b60d47c123bb71` (`target/local-pipeline/`, not in Git) | [summary](../experiments/results/summary.md), experiment A |
| EMR Hadoop run (exp-a-hadoop-002, proven) | `run-0a8c9d7d27edc29d44b2ac28e6a78691`, cluster j-00669301O8IPXHD4P6OM | [pipeline record](../releases/pipeline-runs/dev-exp-a-hadoop-002.json) |
| EMR Hadoop run (exp-a-hadoop-001) | **FAILED**: VALIDATION_ERROR, no step ran (missing security-group egress) | [pipeline record](../releases/pipeline-runs/dev-exp-a-hadoop-001.json) |
| EMR Spark run (exp-a-spark-001, proven) | `run-385436a37a11a715761d802b20c3f01d`, cluster j-04566492Z5B95SQSMUF2, er-v4 decisions | [pipeline record](../releases/pipeline-runs/dev-exp-a-spark-001.json) |

The EMR runs are experiment A. They are **not the served data**: the stores and the image hold run-038f..., built with er-v3 (deploy 03 report, section 8, [releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md](../releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md)).

## 2. Sources

From [datasets/dataset-manifest.yaml](../datasets/dataset-manifest.yaml) (manifest version 2.2.0, updated 2026-11-12):

| Dataset | Snapshot | License (manifest `license.id`) | Access |
|---|---|---|---|
| DBLP XML dump | 2026-11-01 (`dblp.xml.2026-11-01`, DOI 10.4230/dblp.xml.2026-11-01) | CC0-1.0 (secondary ODC-BY 1.0) | pinned monthly DROPS snapshot; bounded slice of 44,564,216 bytes used ([summary](../experiments/results/summary.md)) |
| OpenAlex | no snapshot pinned (live API); retrieval date in the tag is 2026-11-12 | CC0-1.0 | API with a free key, subset DOIs only |
| ORCID Public Data File | 2026-10-13 (ORCID_2026_10, figshare 34697766 v1) | CC0-1.0 with ORCID community norms | record summaries only; email and address dropped |
| Crossref REST API | no snapshot pinned (live API); retrieval date 2026-11-12 | "facts-not-copyrightable; Crossref-generated data CC0-1.0; abstracts excluded" | REST API, subset DOIs |

Semantic Scholar was excluded by human ruling (manifest `excluded_datasets`). Committed samples and cross-dataset links are under [datasets/samples/](../datasets/samples/) and listed in the manifest's `sample_links`.

## 3. Provenance fields at every hop

The shared record is `Provenance` in [Records.scala](../modules/core/src/main/scala/scholarchain/core/Records.scala) (line 44): `sourceDataset`, `snapshot`, `sourceRecordId`, `runId`, `policyVersion`, `contentHash`, `schemaVersion`. It is carried by `AuthorMention`, `CoauthorEdge` (with `representativeWorkIds`), `MatchDecision` (with `features`, `rulesFired`, `modelVersion`, `promptVersion`, `reasonCodes`) and `EvidenceItem` (with `sourceUri`, `graphPath`, `score`).

| Hop | Output | Provenance carried | Evidence that the hop ran |
|---|---|---|---|
| Hadoop J01 to J07 | source works, mentions, identifiers, blocks, candidate pairs, team pairs, export tables; counters and reject outputs | source dataset, snapshot, source record ID (for example a DBLP key), run ID | EMR exp-a-hadoop-002 counters: J01 85,636 input, 5,417 accepted, 1 rejected; J07 241,321 input, 235,908 accepted ([summary](../experiments/results/summary.md), job table) |
| Entity resolution | `MatchDecision` per pair: ACCEPTED, REJECTED, UNRESOLVED, CONFLICT | policy version (er-v3 or er-v4), features, rules fired, adjudication model and prompt version when used | er-v4 on the EMR slice: 102,900 author mentions (13,222 accepted, 63,057 rejected, 26,621 unresolved, 0 conflict) and 2,505 works, all rejected ([summary](../experiments/results/summary.md)) |
| Spark | canonical researchers and works, coauthor edges per window, metrics, components, communities, bridge measure, k-core; Neptune CSV, DynamoDB JSON, load manifest | policy version `graph-v1+er-v3+scholarchain-spark-graph-v3` on the served run; `sourceRecordId` names the coauthor-pair record | exp-a-spark-001: 15,541 researchers, 5,421 works, 41,162 all-years edges, 0 invariant failures ([summary](../experiments/results/summary.md)) |
| Stores | Neptune vertices and edges, DynamoDB analytics items, S3 Vectors keys with source-pointer metadata | run ID and load manifest sha256 per load | load rerun 2026-11-24T08:05:11Z to 08:17:09Z, COMPLETE: Neptune 129,068 of 129,068, DynamoDB 184,161 of 184,161, S3 Vectors 6,039 of 6,039, 0 rejected ([load record](../releases/load-runs/dev-run-038f46c4fec96549c8eff2ff2e90d2d7.json)); verified twice ([verify 082112Z](../releases/load-runs/dev-run-038f46c4fec96549c8eff2ff2e90d2d7.verify-20261124T082112Z.json)) |
| Evidence bundle | evidence items with IDs `ev:<hash>` | `sourceRecord` and `provenance` per item, `contentHash`, `schemaVersion evidence-v1` | smoke 03: 8 evidence IDs, all resolved through `/v1/evidence` ([smoke-resolve-03.txt](agent-runs/phase-15/smoke-resolve-03.txt)) |
| Answer claims | `answer-claim-v2` claims, each citing evidence IDs, verified or removed | provenance with `policyVersion answer-synthesis-v4`, `contentHash` of the claim text, run ID and snapshot | [smoke-answer-03.json](agent-runs/phase-15/smoke-answer-03.json) |

**Store load 01 failed first**: S3 Vectors 0 of 6,039 with 322 rejects; Neptune and DynamoDB COMPLETE. The reject reason was not logged; the cause (empty filterable lists) is inferred. The rerun above is the load the stores hold ([summary](../experiments/results/summary.md), Track 2).

## 4. A traced example: one coauthor edge of Mengying Zhao

Subject: Mengying Zhao, researcher ID `sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c` (smoke 03 plan, [smoke-explain-03.json](agent-runs/phase-15/smoke-explain-03.json)). Edge: Mengying Zhao and Zhiping Jia, window 2015-2026.

1. **Sources.** The two works on the edge are `doi:10.1109/dac18072.2020.9218638` ("PattPIM: A Practical ReRAM-Based DNN Accelerator by Reusing Weight Pattern Repetitions.") and `doi:10.1145/2897937.2898110` ("Write-back aware shared last-level cache management for hybrid main memory.") ([p16-graph-mengying-zhao-coauthors.csv](../experiments/results/p16-graph-mengying-zhao-coauthors.csv), row 6). Both are DAC papers by their DOI prefixes; the DBLP keys of these two works are NOT RECORDED in the files read for this document.
2. **Hadoop.** The works and their author mentions come from the J01 to J07 export of the bounded slice. The per-record Hadoop output for these two works was not read (it is under `target/`, outside Git): NOT RECORDED.
3. **Entity resolution.** Both researcher IDs are canonical IDs of the er-v3 decisions of run-038f.... Smoke 03 cites the subject's identity through a `MATCH_DECISION` evidence item, `ev:5476c862e063b73ad04dac7bbdec4626` ([smoke-explain-03.json](agent-runs/phase-15/smoke-explain-03.json), scoreComponents).
4. **Spark.** Coauthor edge `ce:a9af81dc4c30c34e732e60e8892f586e`, graph edge `ge:f0d8897b20557cb6958de2decd9507af`, JOINT_PUBLICATION_COUNT 2, EDGE_WEIGHT 2, first year 2016, last year 2020. Provenance: `sourceRecordId` `coauthor-pair-works/researcherA=sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c/researcherB=sc:r:v1:80024bb4e9328675f0ac867de5185065`, `runId` run-038f..., `policyVersion` `graph-v1+er-v3+scholarchain-spark-graph-v3`, `schemaVersion coauthor-edge-v1` ([evidence record](agent-runs/phase-15/smoke-evidence-deploy/f32e96968d6d9c032294bd4a7d7ab522.json)).
5. **Independent recomputation.** Phase 16 recomputed the subject's coauthors from authored works: Zhiping Jia has 2 joint publications in 2015-2026 with the same two works, tied at rank 2 ([p16-graph-mengying-zhao-coauthors.csv](../experiments/results/p16-graph-mengying-zhao-coauthors.csv)).
6. **Store.** The evidence item's `sourceUri` is `dynamodb://coauthor-edges/ce:a9af81dc4c30c34e732e60e8892f586e`. This record comes from smoke 6g on deploy 01, where serving was image-standin, so the URI is a source label and not proof of a DynamoDB read ([summary](../experiments/results/summary.md), "What semanticItems=1 shows").
7. **Evidence.** Evidence ID `ev:f32e96968d6d9c032294bd4a7d7ab522`, `contentHash` sha256:8cec7a9786d4628d9464951594729390eb58da76d889e3d74fb856a84b685d7c, `schemaVersion evidence-v1`. The same ID is in the smoke 03 bundle on deploy 03, so the ID is stable across deploys for the same run ([smoke-explain-03.json](agent-runs/phase-15/smoke-explain-03.json)).
8. **Answer.** In smoke 03, claim c7 (PUBLICATION) cites this evidence and was **removed** by the verifier under rule R10 ("work doi:10.1109/dac18072.2020.9218638 is not a PUBLICATION work of each of its researchers and is not on a cited pairwise fact whose ends are all its researchers"). The only verified claim of smoke 03 is c2, "Mengying Zhao's direct coauthor count in the 2015-2026 window is 30 distinct coauthors.", citing METRIC_RECORD `ev:5d926f6bf07c5bc9255cb255bc4b90fb` with `sourceUri` `dynamodb://researcher-metrics/2015-2026/sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c` ([deploy 03 report](../releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md), section 6; [evidence record](agent-runs/phase-15/smoke-evidence-deploy/5d926f6bf07c5bc9255cb255bc4b90fb.json)). The recomputation agrees on 30 coauthors (30 rows in the coauthor CSV).

So the edge is traceable from two DOIs to a Spark edge, to an evidence ID and a claim, but in this answer the claim built on it did not survive verification. The chain from evidence ID back to a single DBLP record is NOT RECORDED for this edge.

### Audited edges (sampled, not including the subject)

The Phase 16 provenance audit sampled 40 all-years coauthor edges (seed 20261124). 40 of 40 pass; both source names were found in the DBLP record for 38 of 39; one sampled edge has no DBLP source searched ([p16-graph-provenance.csv](../experiments/results/p16-graph-provenance.csv); [evaluation](../experiments/results/evaluation.md), section 2). Example row: edge `ce:00735e9ddae147716a352579fbcb5658`, work `doi:10.1145/2593069.2602972`, source record `DBLP:conf/dac/Rodriguez-NavasSHNLL14`, DBLP key found, year equal, both names in the record, PASS. None of the 40 sampled edges involves the subject.

## 5. The question and the answer path

Smoke 03 asked the question built by [scripts/smoke-test.sh](../scripts/smoke-test.sh) line 403 with `--researcher "Mengying Zhao"`: "Who are the five most frequent direct coauthors of Mengying Zhao, and how many joint publications does each share with them?" (this text is the script template filled with the researcher; the recorded answer holds only `questionHash` sha256:289874f0eb0333c3f66682a4d1191cd043ca26489c7f53f7ac3cedd15cac0a16). Plan: operation NEIGHBORS, window 2015-2026, limit 5, bounds graphLimit 100, vectorLimit 5, maxPathDepth 4. Prompts: `query-planner-v1` and `answer-synthesis-v4` with their hashes; model `claude-haiku-5-5`; templates `researchers-by-name`, `researcher-metrics`, `coauthors-in-window` ([smoke-explain-03.json](agent-runs/phase-15/smoke-explain-03.json)).

The explain record stores no reasoning: `"reasoning":"not recorded: model thinking is disabled and no reasoning is stored"`. Its audit reference is `s3://local-reports/...`, so no S3 audit object of this query is shown ([deploy 03 report](../releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md), section 9).

## 6. Hashes that tie the chain together

- Upload of the local export: `target/spark-graph-p14` matches the upload record in 259 of 259 files; the data index hash equals the approval ([p16-graph-identity.csv](../experiments/results/p16-graph-identity.csv)).
- Image: package manifest sha256 c730b3a56b73a6665449d003fc4aa5126112a442255edc8d510a5c80fdc6e94a, image digest sha256:57c44467413c738f4b384a6a2fa4d1fb01cf65dda900e02085798b8fe78e9d01 with labels equal to the load approval ([deploy 03 report](../releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md), sections 1 and 3).
- Evidence directories with `SHA256SUMS`: [evidence/20261122T005935Z-7fcb210ff858](../evidence/20261122T005935Z-7fcb210ff858/), [evidence/20261123T092545Z-5302d996b9b0](../evidence/20261123T092545Z-5302d996b9b0/), [evidence/20261124T210242Z-582e1623fb6a](../evidence/20261124T210242Z-582e1623fb6a/) (330 files, SHA256SUMS sha256 cf5a62946ef53ac8a1157b7cfdd96f5e0b4bea1992663361534e7c56b3bd86c6, [Phase 15 gate](agent-runs/phase-15/human-gate.md)).

## 7. Gaps

- The served run's er-v3 cannot be reproduced by the current code; the EMR Spark run differs from it in 42 of 46 tables, labelled policy difference ([summary](../experiments/results/summary.md), Policy N7).
- Parquet tables (integrity violations, coauthor-pair works, mention-to-researcher) were not read in Phase 16 ([p16-graph README](../experiments/p16-graph/README.md)).
- Institutions: 25 of 25 institution nodes are unconnected in this export ([evaluation](../experiments/results/evaluation.md), section 2).
