package scholarchain.rag.smoke

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.util.control.NonFatal
import scholarchain.core.{SemanticSummary, SummaryKind}
import scholarchain.storage.*

/** How a query is taken from a unit text. */
enum Take(val wire: String):
  /** The quoted value right after the marker. */
  case FirstQuoted extends Take("FIRST_QUOTED")

  /** Every quoted value after the marker, joined with the spec's separator. */
  case AllQuotedJoined extends Take("ALL_QUOTED_JOINED")

final case class QueryCaseSpec(
    name: String,
    summaryKind: SummaryKind,
    after: String,
    take: Take,
    minMembers: Int,
    minPassRate: Double
)

/** The retrieval smoke-test specification (`prompts/smoke/retrieval-smoke-spec-v1.json`). */
final case class SmokeSpec(
    specVersion: String,
    topK: Int,
    maxProviderCalls: Int,
    casesPerKind: Int,
    minQueryCodePoints: Int,
    skipValues: Set[String],
    cases: Vector[QueryCaseSpec],
    joinSeparator: String,
    docSamplesPerIndex: Int,
    docMinPassRate: Double,
    communitySamples: Int,
    minMeanAuc: Double,
    latencyLabel: String
)

object SmokeSpec:
  val Format: String       = "retrieval-smoke-spec-v1"
  val RelativePath: String = "smoke/retrieval-smoke-spec-v1.json"

  def load(promptsDir: Path): Either[String, SmokeSpec] =
    val p = promptsDir.resolve(RelativePath)
    try parse(new String(Files.readAllBytes(p), StandardCharsets.UTF_8))
    catch case NonFatal(e) => Left(s"cannot read $p: ${e.getClass.getSimpleName}")

  def parse(text: String): Either[String, SmokeSpec] =
    try
      val o = ujson.read(text).obj
      if o("format").str != Format then Left(s"unknown smoke spec format ${o("format")}")
      else
        val sel = o("caseSelection").obj
        val doc = o("documentAsQuery").obj
        val com = o("sameCommunity").obj
        val s   = SmokeSpec(
          o("specVersion").str,
          o("topK").num.toInt,
          o("maxProviderCalls").num.toInt,
          sel("casesPerKind").num.toInt,
          sel("minQueryCodePoints").num.toInt,
          sel("skipValues").arr.map(_.str).toSet,
          o("queryCases").arr.toVector.map { c =>
            QueryCaseSpec(
              c("case").str,
              SummaryKind.values
                .find(_.wire == c("summaryKind").str)
                .getOrElse(throw IllegalArgumentException(s"unknown kind ${c("summaryKind")}")),
              c("after").str,
              Take.values
                .find(_.wire == c("take").str)
                .getOrElse(throw IllegalArgumentException(s"unknown take ${c("take")}")),
              c("minMembers").num.toInt,
              c("minPassRate").num
            )
          },
          o("joinSeparator").str,
          doc("samplesPerIndex").num.toInt,
          doc("minPassRate").num,
          com("samples").num.toInt,
          com("minMeanAuc").num,
          o("latency")("label").str
        )
        val calls = s.cases.size * s.casesPerKind
        if s.topK < 1 then Left("topK must be >= 1")
        else if s.maxProviderCalls < 1 || s.maxProviderCalls > 30 then
          Left("maxProviderCalls must be in [1, 30] (work order 05)")
        else if calls > s.maxProviderCalls then
          Left(s"$calls query cases exceed maxProviderCalls ${s.maxProviderCalls}")
        else Right(s)
    catch case NonFatal(e) => Left(s"malformed smoke spec: ${e.getMessage}")

/** One query case: the query text, the unit it came from, and every acceptable answer key. */
final case class SmokeCase(
    name: String,
    summaryKind: SummaryKind,
    query: String,
    sourceKey: String,
    expected: Set[String]
)

/** Deterministic case derivation from the run's own records (never hand-picked IDs). */
object SmokeCases:
  private val Quoted = "\"([^\"]*)\"".r

  /** The query of `text` under `c` and its member count, when the marker is present. */
  def extract(c: QueryCaseSpec, text: String, separator: String): Option[(String, Int)] =
    val i = text.indexOf(c.after)
    if i < 0 then None
    else
      val rest = text.substring(i + c.after.length)
      c.take match
        case Take.FirstQuoted =>
          Quoted.findPrefixMatchOf(rest).map(m => (m.group(1), 1))
        case Take.AllQuotedJoined =>
          val all = Quoted.findAllMatchIn(rest).map(_.group(1)).toVector
          Option.when(all.nonEmpty)((all.mkString(separator), all.size))

  def derive(spec: SmokeSpec, units: Vector[SemanticSummary]): Vector[SmokeCase] =
    spec.cases.flatMap { c =>
      val eligible = units
        .filter(_.summaryKind == c.summaryKind)
        .sortBy(_.summaryId)
        .flatMap(u => extract(c, u.text, spec.joinSeparator).map((q, m) => (u, q, m)))
        .filter((_, q, m) =>
          q.codePointCount(0, q.length) >= spec.minQueryCodePoints &&
            !spec.skipValues.contains(q) && m >= c.minMembers
        )
      val byQuery = eligible.groupBy(_._2).view.mapValues(_.map(_._1.summaryId).toSet).toMap
      eligible
        .foldLeft(Vector.empty[(SemanticSummary, String)]) { case (acc, (u, q, _)) =>
          if acc.exists(_._2 == q) then acc else acc :+ (u -> q)
        }
        .take(spec.casesPerKind)
        .map((u, q) => SmokeCase(c.name, c.summaryKind, q, u.summaryId, byQuery(q)))
    }

/** The 1-based rank of the first expected key among `hitKeys`, if any. */
object ExpectedNeighbors:
  def rank(hitKeys: Vector[String], expected: Set[String]): Option[Int] =
    hitKeys.indexWhere(expected.contains) match
      case -1 => None
      case i  => Some(i + 1)

  def passes(rank: Option[Int], topK: Int): Boolean = rank.exists(_ <= topK)

  /** Pass rate of a kind's cases; a kind with no case fails (nothing was checked). */
  def kindPasses(passed: Vector[Boolean], minPassRate: Double): (Double, Boolean) =
    if passed.isEmpty then (0.0, false)
    else
      val rate = passed.count(identity).toDouble / passed.size
      (rate, rate >= minPassRate)

  /**
   * AUC of one query: share of (same, other) pairs where the same-group item is closer; ties count
   * one half. `None` when either side is empty.
   */
  def auc(same: Vector[Double], other: Vector[Double]): Option[Double] =
    if same.isEmpty || other.isEmpty then None
    else
      val wins =
        same.map(s => other.map(o => if s < o then 1.0 else if s == o then 0.5 else 0.0).sum).sum
      Some(wins / (same.size.toDouble * other.size))

  /** Nearest-rank percentile of `xs` (p in (0, 100]). */
  def percentile(xs: Vector[Double], p: Int): Double =
    if xs.isEmpty then 0.0
    else
      val s = xs.sorted
      s(math.min(s.size - 1, math.max(0, math.ceil(p / 100.0 * s.size).toInt - 1)))

/**
 * An [[EmbeddingPort]] that refuses after `limit` requests (retries included, since a retried
 * request calls [[embedBatch]] again). The refusal is final, never retried.
 */
final class CallLimitedPort(underlying: EmbeddingPort, limit: Int) extends EmbeddingPort:
  private var used          = 0
  def calls: Int            = synchronized(used)
  val model: EmbeddingModel = underlying.model

  def embedBatch(
      texts: Vector[String],
      inputType: EmbeddingInputType
  ): Either[StorageError, EmbeddingResult] =
    val allowed = synchronized {
      if used >= limit then false
      else
        used += 1
        true
    }
    if allowed then underlying.embedBatch(texts, inputType)
    else
      Left(
        StorageError.ValidationFailed(
          Service.Embedding,
          "CallLimit",
          s"smoke-test call limit $limit reached; no further provider request"
        )
      )
