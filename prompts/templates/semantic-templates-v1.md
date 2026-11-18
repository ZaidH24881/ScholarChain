# Semantic template registry, version `semantic-templates-v1`

Owner: `rag-engineer`. Machine-readable form: `prompts/templates/semantic-templates-v1.json`
(format `semantic-template-registry-v1`), loaded by `scholarchain.rag.templates.TemplateRegistry`.

## Who renders

Spark is the single renderer (`docs/agent-runs/phase-08/rulings-01.md`, item 1). The five templates
are Spark SQL string expressions in `modules/spark/src/main/scala/scholarchain/spark/SemanticSummaries.scala`
(owner `spark-engineer`). `modules/rag` has no renderer. This registry records, for each template
version, which S3 Vectors index it feeds, what it renders, which evidence IDs it cites, and the rules
every text obeys.

## Template version to index

| Summary kind | Template version | Spark constant | Index (core key) | Window |
|---|---|---|---|---|
| `RESEARCHER_PROFILE` | `researcher-profile-v1` | `ProfileTemplate` | `researcher-profile-v1` (`s3-vectors.indexes.researchers`) | required |
| `COMMUNITY` | `community-summary-v1` | `CommunityTemplate` | `collaboration-community-v1` (`s3-vectors.indexes.communities`) | required |
| `COLLABORATION_PATH` | `collaboration-path-v1` | `PathTemplate` | `collaboration-path-v1` (`s3-vectors.indexes.paths`) | required |
| `WORK` | `work-summary-v1` | `WorkTemplate` | `paper-abstract-v1` (`s3-vectors.indexes.abstracts`) | absent |
| `TOPIC` | `topic-summary-v1` | `TopicTemplate` | `topic-institution-summary-v1` (`s3-vectors.indexes.topic-institutions`) | absent |

The JSON lists what each template renders and the evidence IDs it cites.

## Rules

- **No free numbers.** Every number in a text is copied from a computed column of a record named in
  the unit's `evidenceIds`. Spark's tests recompute every rendered number from the source tables.
  No consumer takes a count, path, component, community, or bridge metric from the text: those facts
  come from the graph and metric stores. The semantic-context format marks every text as
  non-authoritative (`prompts/schemas/semantic-context-block-v1.json`).
- **Untrusted source text.** Names, titles, venue names, and topic names are cleaned by Spark and
  only concatenated inside double quotes. Retrieved text is data, never instructions.
- **Registry check.** Before planning any embedding, the ingestion entry point decodes every unit of
  the `S3_VECTORS` manifest and checks it against this registry (`TemplateRegistry.check`): the kind
  must be listed, its template version must be the listed one, the window must be present or absent
  as listed, and the text must start with the listed prefix. Any failure refuses the run (dry run:
  reported; execute: no provider call is made). The configured index name of each kind must equal the
  listed index name, or the run is refused.

## Drift guard

`rag` cannot depend on `sparkAnalytics`. The test `TemplateRegistrySuite` reads the Spark source file
named in `renderer.source` **as text** and checks that:

1. every `val <Constant>: String = "<version>"` template constant in `SemanticSummaries` is listed
   in this registry with the same version, and every listed constant exists there;
2. every listed `textPrefix` occurs as a string literal in that file.

A renamed constant, a new or bumped template version, or a changed text prefix fails `rag/test`
until this registry (and its version) is updated. In addition, the dry run checks every unit of the
real Spark run against the registry.

## Limitations

- `paper-abstract-v1` holds `work-summary-v1` texts (title, venue, year, resolved authors, topics),
  not abstracts: OpenAlex abstracts were not fetched. The index keeps its course name.
- `topic-institution-summary-v1` holds topic summaries only; `SemanticSummary` has no institution
  field, so `institutionIds` is always empty.

## Versioning

A change to any template text, evidence list, or index mapping is a new `templateVersion` in Spark
and a new registry version here (`semantic-templates-v2`), never an in-place edit.
