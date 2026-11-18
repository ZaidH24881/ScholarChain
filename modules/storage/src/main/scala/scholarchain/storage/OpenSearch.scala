package scholarchain.storage

import scholarchain.core.config.OpenSearchConfig

/**
 * '''OpenSearch decision (Phase 7, work order 05, prompt item 5): not implemented.'''
 *
 * ScholarChain plans no hybrid lexical retrieval and has no measured need for a hot tier, so an
 * OpenSearch domain would be an undocumented second source of truth beside the stores that each
 * serve one access pattern: Neptune (traversals), DynamoDB (key lookups of computed metrics), S3
 * Vectors (semantic similarity), and ordinary S3 (text, evidence, and every durable artifact).
 *
 * It would be added only when all of these hold, through a new work order and the human gate for
 * expensive scale changes (`docs/agents.md`):
 *   - a retrieval evaluation (rag-engineer, experiment-engineer) measures a groundedness or recall
 *     gain from lexical or hybrid retrieval that S3 Vectors filters cannot give, or a latency need
 *     that S3 Vectors cannot meet;
 *   - infra-engineer defines the domain in Terraform, with its cost estimate approved;
 *   - it is a derived index only: synchronized solely from the durable data in ordinary S3 and S3
 *     Vectors (the semantic-context documents and the vector metadata), rebuildable from them, and
 *     never written by runtime requests or used as the source of a deterministic graph fact.
 *
 * Until then `opensearch.enabled` must stay `false`; [[OpenSearchGate.check]] fails fast otherwise.
 */
object OpenSearchGate:
  def check(c: OpenSearchConfig): Either[String, Unit] =
    Either.cond(
      !c.enabled,
      (),
      "opensearch.enabled is true, but OpenSearch is not implemented (see OpenSearchGate); " +
        "set it to false"
    )
