package scholarchain.rag.templates

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.util.control.NonFatal
import scholarchain.core.{SemanticSummary, SummaryKind}
import scholarchain.core.config.VectorIndexes

/** Whether a template's summaries carry a window. */
enum WindowRule(val wire: String):
  case Required extends WindowRule("REQUIRED")
  case Absent   extends WindowRule("ABSENT")

/** One registered template (`prompts/templates/semantic-templates-v1.json`). */
final case class TemplateEntry(
    summaryKind: SummaryKind,
    templateVersion: String,
    sparkConstant: String,
    indexConfigKey: String,
    indexName: String,
    window: WindowRule,
    textPrefix: String
)

/**
 * The template version registry: which Spark template version feeds which S3 Vectors index. Spark
 * renders (rulings-01 item 1); rag only checks units against this registry before embedding them.
 */
final case class TemplateRegistry(
    registryVersion: String,
    rendererSource: String,
    entries: Vector[TemplateEntry]
):
  def forKind(k: SummaryKind): Option[TemplateEntry] = entries.find(_.summaryKind == k)

  /**
   * The rag-side unit check: the kind is registered, its template version is the registered one,
   * the window is present or absent as registered, and the text starts with the registered prefix.
   */
  def check(s: SemanticSummary): Either[String, TemplateEntry] =
    for
      e <- forKind(s.summaryKind).toRight(
        s"summary kind ${s.summaryKind.wire} is not in registry $registryVersion"
      )
      _ <- Either.cond(
        s.templateVersion == e.templateVersion,
        (),
        s"${s.summaryKind.wire} template version '${s.templateVersion}' is not registered " +
          s"(registry $registryVersion has '${e.templateVersion}')"
      )
      _ <- Either.cond(
        (e.window == WindowRule.Required) == s.window.isDefined,
        (),
        s"a ${e.templateVersion} summary must ${
            if e.window == WindowRule.Required then "have" else "not have"
          } a window"
      )
      _ <- Either.cond(
        s.text != null && s.text.startsWith(e.textPrefix),
        (),
        s"a ${e.templateVersion} text must start with '${e.textPrefix}'"
      )
    yield e

  /** Differences between the configured index names and the registered ones (empty: they agree). */
  def indexErrors(ix: VectorIndexes): Vector[String] =
    val configured = Map(
      SummaryKind.ResearcherProfile -> ix.researchers,
      SummaryKind.Community         -> ix.communities,
      SummaryKind.Work              -> ix.abstracts,
      SummaryKind.CollaborationPath -> ix.paths,
      SummaryKind.Topic             -> ix.topicInstitutions
    )
    entries.flatMap(e =>
      Option.when(configured(e.summaryKind) != e.indexName)(
        s"${e.indexConfigKey} is '${configured(e.summaryKind)}'; registry $registryVersion maps " +
          s"${e.templateVersion} to '${e.indexName}'"
      )
    )

  /**
   * Drift between this registry and the Spark renderer's source text (rag cannot depend on
   * `sparkAnalytics`, so the source is read as text): every `val <Name>Template: String = "<v>"`
   * constant must be registered under that name with that version and vice versa, and every
   * registered text prefix must occur as a string literal. Empty when they agree.
   */
  def driftAgainst(sparkSource: String): Vector[String] =
    val constants = TemplateRegistry.TemplateConstant
      .findAllMatchIn(sparkSource)
      .map(m => m.group(1) -> m.group(2))
      .toMap
    val registered = entries.map(e => e.sparkConstant -> e.templateVersion).toMap
    val missing    = registered.toVector.sorted.flatMap((c, v) =>
      constants.get(c) match
        case None              => Some(s"Spark has no template constant $c (registry: '$v')")
        case Some(x) if x != v => Some(s"Spark $c is '$x'; registry $registryVersion says '$v'")
        case Some(_)           => None
    )
    val extra = constants.keySet
      .diff(registered.keySet)
      .toVector
      .sorted
      .map(c =>
        s"Spark template constant $c ('${constants(c)}') is not in registry $registryVersion"
      )
    val prefixes = entries.flatMap(e =>
      Option.when(!sparkSource.contains("\"" + e.textPrefix + "\""))(
        s"text prefix '${e.textPrefix}' of ${e.templateVersion} is not a literal in the Spark source"
      )
    )
    missing ++ extra ++ prefixes

object TemplateRegistry:
  val Format: String       = "semantic-template-registry-v1"
  val RelativePath: String = "templates/semantic-templates-v1.json"

  /** `val <Name>Template: String = "<version>"` in the Spark source. */
  val TemplateConstant: scala.util.matching.Regex =
    "val\\s+(\\w+Template)\\s*:\\s*String\\s*=\\s*\"([^\"]+)\"".r

  def load(promptsDir: Path): Either[String, TemplateRegistry] =
    val p = promptsDir.resolve(RelativePath)
    try parse(new String(Files.readAllBytes(p), StandardCharsets.UTF_8))
    catch case NonFatal(e) => Left(s"cannot read $p: ${e.getClass.getSimpleName}")

  def parse(text: String): Either[String, TemplateRegistry] =
    try
      val o = ujson.read(text).obj
      if o("format").str != Format then Left(s"unknown registry format ${o("format")}")
      else
        val entries = o("templates").arr.toVector.map { t =>
          TemplateEntry(
            SummaryKind.values
              .find(_.wire == t("summaryKind").str)
              .getOrElse(throw IllegalArgumentException(s"unknown kind ${t("summaryKind")}")),
            t("templateVersion").str,
            t("sparkConstant").str,
            t("indexConfigKey").str,
            t("indexName").str,
            WindowRule.values
              .find(_.wire == t("window").str)
              .getOrElse(throw IllegalArgumentException(s"unknown window rule ${t("window")}")),
            t("textPrefix").str
          )
        }
        val kinds = entries.map(_.summaryKind)
        if kinds.distinct.size != kinds.size then Left("a summary kind is registered twice")
        else if kinds.toSet != SummaryKind.values.toSet then
          Left("every summary kind must be registered exactly once")
        else if entries.map(_.indexName).distinct.size != entries.size then
          Left("two templates feed the same index")
        else
          Right(
            TemplateRegistry(o("registryVersion").str, o("renderer")("source").str, entries)
          )
    catch case NonFatal(e) => Left(s"malformed template registry: ${e.getMessage}")
