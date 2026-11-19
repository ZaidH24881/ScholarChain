package scholarchain.rag.runtime

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.util.control.NonFatal
import scholarchain.core.StableHash
import scholarchain.rag.schema.JsonSchema

// One versioned prompt file: its version (the file name without `.md`, which must equal the
// file's first heading), its text, and the SHA-256 of the text, all recorded in every audit.
final case class PromptTemplate(version: String, path: String, text: String, contentHash: String):
  // The text with `{{KEY}}` placeholders replaced; every placeholder must be filled.
  def render(values: Map[String, String]): Either[String, String] =
    val out  = values.foldLeft(text)((t, kv) => t.replace(s"{{${kv._1}}}", kv._2))
    val left = "\\{\\{[A-Z_]+\\}\\}".r.findFirstIn(out)
    left.fold(Right(out))(p => Left(s"prompt $version leaves placeholder $p unfilled"))

object PromptTemplate:
  def load(promptsDir: Path, rel: String): Either[String, PromptTemplate] =
    val p = promptsDir.resolve(rel)
    try
      val text    = new String(Files.readAllBytes(p), StandardCharsets.UTF_8)
      val version = p.getFileName.toString.stripSuffix(".md")
      val heading = text.linesIterator.nextOption().map(_.stripPrefix("#").trim)
      if !heading.contains(version) then
        Left(s"$rel: the first heading must be '# $version', so the file states its version")
      else Right(PromptTemplate(version, rel, text, StableHash.contentHash(text)))
    catch case NonFatal(e) => Left(s"cannot read prompt $p: ${e.getClass.getSimpleName}")

// Every prompt and schema of the workflow, loaded and checked once.
final case class PromptSet(
    planner: PromptTemplate,
    plannerSchema: JsonSchema,
    synthesis: PromptTemplate,
    synthesisSchema: JsonSchema,
    auditSchema: JsonSchema,
    semanticBlockSchema: JsonSchema
):
  // Versions recorded in the audit: prompt versions with hashes, and schema IDs.
  def versions: Vector[(String, String)] = Vector(
    "plannerPrompt"       -> planner.version,
    "plannerPromptHash"   -> planner.contentHash,
    "plannerSchema"       -> plannerSchema.id,
    "synthesisPrompt"     -> synthesis.version,
    "synthesisPromptHash" -> synthesis.contentHash,
    "synthesisSchema"     -> synthesisSchema.id,
    "auditSchema"         -> auditSchema.id,
    "semanticBlockSchema" -> semanticBlockSchema.id
  )

object PromptSet:
  def load(promptsDir: Path, p: PromptPaths): Either[String, PromptSet] =
    for
      planner   <- PromptTemplate.load(promptsDir, p.planner)
      ps        <- JsonSchema.load(promptsDir.resolve(p.plannerSchema))
      synthesis <- PromptTemplate.load(promptsDir, p.synthesis)
      ss        <- JsonSchema.load(promptsDir.resolve(p.synthesisSchema))
      as        <- JsonSchema.load(promptsDir.resolve(p.auditSchema))
      bs        <- JsonSchema.load(promptsDir.resolve(p.semanticBlockSchema))
    yield PromptSet(planner, ps, synthesis, ss, as, bs)

// Untrusted text inside a prompt: the question and every retrieved text are placed between fixed
// markers, and any marker-like sequence inside them is neutralized first, so data can never close
// its own block and pose as instructions.
object UntrustedText:
  val QuestionOpen: String  = "<<<USER_QUESTION"
  val QuestionClose: String = "USER_QUESTION>>>"
  val ContextOpen: String   = "<<<RETRIEVED_CONTEXT"
  val ContextClose: String  = "RETRIEVED_CONTEXT>>>"

  // `<<<` and `>>>` runs become `< < <` and `> > >`; nothing else changes.
  def neutralize(s: String): String = s.replaceAll("<{3,}", "< < <").replaceAll(">{3,}", "> > >")

  def questionBlock(q: String): String = s"$QuestionOpen\n${neutralize(q)}\n$QuestionClose"

  def contextBlock(json: String): String = s"$ContextOpen\n${neutralize(json)}\n$ContextClose"

// Extracts the single JSON object of a model reply (whitespace around it is tolerated).
object ModelJson:
  def parse(text: String): Either[String, ujson.Value] =
    val t = Option(text).getOrElse("").trim
    if !t.startsWith("{") || !t.endsWith("}") then Left("the reply is not one JSON object")
    else
      try Right(ujson.read(t))
      catch case NonFatal(_) => Left("the reply is not valid JSON")
