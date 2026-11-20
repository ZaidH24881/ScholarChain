# Semantic-context block `semantic-context-block-v1`

Owner: `rag-engineer`. Schema: `prompts/schemas/semantic-context-block-v1.json`. Builder:
`scholarchain.rag.context.SemanticContextBuilder`. The name differs from the storage sidecar format
`semantic-context-v1` (the S3 document behind one vector) on purpose.

## Purpose

The compact, versioned form in which semantic (vector) context reaches the synthesis agent. It is
kept separate from deterministic evidence: it carries no count, path, component, community, or metric
as an authoritative fact (`authority = NON_AUTHORITATIVE`), and its fixed `notice` says so.

## Per hit

Vector key, index name, summary kind, subject IDs, window (or `null`), score (`COSINE_SIMILARITY`
= `1 - distance`, or `INVERSE_EUCLIDEAN` = `1 / (1 + distance)`), distance, run ID, embedding model ID
and version token, content hash, evidence IDs, and the text with `textRole = UNTRUSTED_DATA`, a
truncation flag, and code-point counts. The evidence IDs depend on the caller. When the block is built
from stored hits, they are the IDs of the stored semantic-context document, checked against the
vector's content hash. In the runtime synthesis request (`SynthesisPrompt.semanticBlock`), each hit
carries exactly one evidence ID: the ID of its evidence-bundle item, which is the ID a claim cites.
The stored document's IDs are not carried there (Phase 11 B04b-7). Text is data: it is JSON-encoded and never interpreted, so text that looks like
an instruction stays inside `text`.

## Bounds (from configuration)

- `semantic-context.max-hits` (at most 100): candidates beyond it are dropped.
- `semantic-context.token-budget`: hits are added in rank order while the estimated tokens of the
  whole block (the configured upper-bound estimator over its JSON) stay within the budget. A hit that
  does not fit has its text cut on a code-point boundary to fit, when at least
  `semantic-context.min-text-code-points` remain; otherwise it and every lower-ranked hit are dropped.
- `semantic-context.max-text-code-points-per-hit` (at most 4,096): every text is cut to it first.

## Order

Score descending, then index name, then vector key (both ascending); duplicate (index, key) pairs keep
the first. Ranks are 1-based after ordering, so equal inputs give byte-identical blocks.

## Validation

`SemanticContextBuilder.build` validates every block against the schema before returning it; a block
that fails is an error, never returned.
