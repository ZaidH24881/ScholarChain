# Phase 11, work orders 02b and 03b: supplementary reviews of the coverage gaps

Owner: `code-reviewer`, two fresh contexts. Shared instructions: `work-order-02-code-reviewer-template.md` (binding). Read-only. Use Read, Grep, and Glob.

Read the first-pass report for your area first and do not repeat its findings. Cite a first-pass finding when a new finding extends it. Apply all twelve review items to the files listed.

## WO 02b (ids `B02b-<n>`): the gaps from `work-order-02-report.md`
- core: Ids.scala, Json.scala, AnalyticsRecords, ExportIds, ExportEnums, LoadManifest, LoadableAttributes, LogicalTableHash, SchemaVersions, ConfigLoader, RuntimeConfig, RuntimeConfigValidation.
- hadoop: the OpenAlex, Crossref and ORCID normalizers, Builders, CandidateFeatures, HadoopPipeline, HadoopPipelineMain, RunIdentity, Settings, Rejects, Counters, Model, Support.
- entity-resolution: ResearcherBlocking, BlockingKey, TextFold, Similarity, NameNormalizer, ExactIdentifiers, FeatureCatalog, evaluation/*, review/*, and the adjudication runner, cost, overlay and main classes.
- datasets: dataset-manifest.yaml, fetch-dblp.sh, fetch-crossref.sh, fetch-orcid.sh, make-samples.sh, prepare-dblp-slice.sh, validate-manifest.sh, schemas, samples.
- Item 10 on the test sources of core, hadoop and entity-resolution.

## WO 03b (ids `B03b-<n>`): the gaps from `work-order-03-report.md`
- spark: CanonicalBuilder, ClusterResolution, CollaborationMetrics, ComponentAnalysis, CommunityDetection, BridgeMeasures, PathAnalysis, TemporalAnalysis, TemporalJob, SemanticSummaries, Export.scala, ExportWriter, LogicalHash, ContractRows, Inputs, RunResolution, and GraphMeasures outside lines 480 to 620. Check every metric definition (distinct degree, components, shortest paths, bridges, k-core) against `docs/spec/project-spec.md`.
- storage: AnalyticsItems, S3Vectors.scala (filter compiler), VectorUnits, Embedding, EmbeddingWork, IdentityEvidence, Ranking, OpenSearch, local/*, fake/*, and the parts of NeptuneLoad.scala, RuntimeReads.scala, Items.scala, VectorLoader.scala and GraphVectorAdapters.scala the first pass did not read.
- Item 10 on the test sources of spark and storage. Pay attention to fakes whose semantics differ from the real service they stand in for.
