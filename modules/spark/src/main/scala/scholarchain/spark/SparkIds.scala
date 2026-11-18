package scholarchain.spark

import java.nio.charset.StandardCharsets
import org.apache.spark.sql.{Column, functions as F}
import scholarchain.core.{
  CoauthorEdgeId,
  EdgeType,
  GraphEdgeId,
  PathResultId,
  ResearcherId,
  SemanticSummaryId,
  StableHash,
  SummaryKind
}

/**
 * Spark-expression forms of the core identifier formulas, so IDs are computed inside the DataFrame
 * plan (no UDF, no driver round trip). Each function reproduces the core formula exactly; the
 * module tests check them against `scholarchain.core` on known values.
 *
 * [[idHash]] is `StableHash.idHash`: SHA-256 (lower-case hex) over the length-prefixed encoding
 * `<n>#<len_1>:<part_1>...<len_n>:<part_n>` of `domain +: parts`, where `len_i` is the UTF-8 byte
 * length (`octet_length`), truncated to `StableHash.IdHexLength` characters. A null part makes the
 * whole ID null, which callers count as an invariant failure.
 */
object SparkIds:

  /** `StableHash.idHash(domain, parts*)` as a Spark expression. */
  def idHash(domain: String, parts: Column*): Column =
    val n          = parts.size + 1
    val domainLen  = domain.getBytes(StandardCharsets.UTF_8).length
    val head       = F.lit(s"$n#$domainLen:$domain")
    val encodedArg = parts.flatMap(p => Seq(F.octet_length(p).cast("string"), F.lit(":"), p))
    F.substring(F.sha2(F.concat((head +: encodedArg)*), 256), 1, StableHash.IdHexLength)

  /** `ResearcherId.scholarChain(members)` given the anchor (the minimum member mention ID). */
  def scholarChainResearcherId(anchorMentionId: Column): Column =
    F.concat(F.lit(ResearcherId.ScholarChainPrefix), idHash(ResearcherId.Domain, anchorMentionId))

  /**
   * `CoauthorEdgeId.derive(a, b, window, policyVersion)` for an already canonical pair (`a < b`).
   */
  def coauthorEdgeId(a: Column, b: Column, start: Column, end: Column, policy: Column): Column =
    F.concat(
      F.lit(CoauthorEdgeId.Prefix),
      idHash(CoauthorEdgeId.Domain, a, b, start.cast("string"), end.cast("string"), policy)
    )

  /**
   * `PathResultId.derive(source, target, window, maxDepth, frontierCap, policyVersion)`; the pair
   * is directed (source first).
   */
  def pathResultId(
      source: Column,
      target: Column,
      start: Column,
      end: Column,
      maxDepth: Column,
      frontierCap: Column,
      policy: Column
  ): Column =
    F.concat(
      F.lit(PathResultId.Prefix),
      idHash(
        PathResultId.Domain,
        source,
        target,
        start.cast("string"),
        end.cast("string"),
        maxDepth.cast("string"),
        frontierCap.cast("string"),
        policy
      )
    )

  /**
   * `SemanticSummaryId.derive(kind, subjectIds, window, templateVersion)` for a fixed number of
   * subject columns; `window` is `None` for a summary without a window (`opt(None) = "0"`).
   */
  def semanticSummaryId(
      kind: SummaryKind,
      subjects: Seq[Column],
      window: Option[(Column, Column)],
      templateVersion: String
  ): Column =
    val windowParts =
      window.fold(Seq(F.lit("0")))((s, e) => Seq(F.lit("1"), s.cast("string"), e.cast("string")))
    val parts =
      Seq(F.lit(kind.wire), F.lit(subjects.size.toString)) ++ subjects ++ windowParts :+
        F.lit(templateVersion)
    F.concat(F.lit(SemanticSummaryId.Prefix), idHash(SemanticSummaryId.Domain, parts*))

  /**
   * `GraphEdgeId.derive(edgeType, from, to, policyVersion, evidence)` for endpoints already in the
   * stored order (canonical for undirected types): the evidence array is de-duplicated and sorted,
   * and its count and elements follow the fixed parts.
   */
  def graphEdgeId(
      edgeType: EdgeType,
      from: Column,
      to: Column,
      policy: Column,
      evidence: Column
  ): Column =
    val ev                      = F.array_sort(F.array_distinct(evidence))
    val domain                  = GraphEdgeId.Domain
    val domainLen               = domain.getBytes(StandardCharsets.UTF_8).length
    def part(c: Column): Column = F.concat(F.octet_length(c).cast("string"), F.lit(":"), c)
    val fixed = Seq(F.lit(edgeType.wire), from, to, policy, F.size(ev).cast("string")).map(part)
    val tail  = F.array_join(F.transform(ev, x => part(x)), "")
    val enc   = F.concat(
      (Seq((F.size(ev) + 6).cast("string"), F.lit(s"#$domainLen:$domain")) ++ fixed :+ tail)*
    )
    F.concat(
      F.lit(GraphEdgeId.Prefix),
      F.substring(F.sha2(enc, 256), 1, StableHash.IdHexLength)
    )

  /** `StableHash.contentHash(text)`: `sha256:` + SHA-256 hex of the UTF-8 text. */
  def contentHash(text: Column): Column =
    F.when(text.isNull, F.lit(null).cast("string"))
      .otherwise(F.concat(F.lit(StableHash.ContentHashPrefix), F.sha2(text, 256)))

  /** `openalex:A<digits>`: the form `ResearcherId.validate` accepts for OpenAlex authors. */
  def isOpenAlexAuthorId(id: Column): Column = id.rlike("^openalex:A[0-9]+$")

  /**
   * `orcid:<iD>` in the form `ResearcherId.validate` accepts, for the column named `name`: the
   * `0000-0000-0000-000X` pattern and the ISO 7064 Mod 11-2 check character (core
   * `Orcid.checkCharacter`: `total = fold((acc + d) * 2)` over the first 15 digits, `result = (12 -
   * total % 11) % 11`, `X` for 10) equal to the last character. SQL higher-order functions, no UDF.
   */
  def isOrcidId(name: String): Column =
    val body   = s"regexp_replace(substring($name, 7, 19), '-', '')"
    val digits = s"transform(sequence(1, 15), i -> try_cast(substring($body, i, 1) as int))"
    val total  = s"aggregate($digits, 0, (acc, d) -> (acc + d) * 2)"
    val result = s"((12 - ($total) % 11) % 11)"
    val check  = s"(CASE WHEN $result = 10 THEN 'X' ELSE cast($result as string) END)"
    // CASE guards the arithmetic: it only runs on values that already have the ORCID pattern.
    F.expr(
      s"(CASE WHEN $name IS NOT NULL AND " +
        s"$name rlike '^orcid:[0-9]{4}-[0-9]{4}-[0-9]{4}-[0-9]{3}[0-9X]$$' " +
        s"THEN substring($body, 16, 1) = $check ELSE false END)"
    )
