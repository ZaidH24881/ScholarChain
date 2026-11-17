package scholarchain.entityresolution.adjudication

import java.nio.charset.StandardCharsets
import scholarchain.core.StableHash

/** A rendered prompt: the system text and the user text that carries the candidate data. */
final case class RenderedPrompt(system: String, user: String)

// One version of the adjudication prompt template: its module resource and the `sha256` of the
// resource bytes. The hash pins the text, and a test fails when the text changes without a new
// version.
//
// `hidesHomonyms`: the template shows the model the request without DBLP homonym evidence
// ([[AdjudicationRequest.withoutHomonyms]]). It is part of the version: v1 keeps its original
// evidence rendering, so a v1 run stays reproducible.
final case class PromptTemplate(
    version: String,
    resourcePath: String,
    contentHash: String,
    hidesHomonyms: Boolean
):

  /** The request as this template shows it to the model. */
  def evidence(request: AdjudicationRequest): AdjudicationRequest =
    if hidesHomonyms then request.withoutHomonyms else request

  /** The input hash of the evidence this template sends: the cache key's input hash. */
  def inputHash(request: AdjudicationRequest): String = evidence(request).inputHash

  /** The template text, read from the classpath. */
  def template: Either[String, String] =
    Option(getClass.getClassLoader.getResourceAsStream(resourcePath)) match
      case None     => Left(s"prompt resource $resourcePath is missing")
      case Some(in) =>
        try Right(new String(in.readAllBytes(), StandardCharsets.UTF_8))
        finally in.close()

  def templateHash: Either[String, String] = template.map(StableHash.contentHash)

  /** Render the request's [[evidence]] into the template's system and user parts. */
  def render(request: AdjudicationRequest): Either[String, RenderedPrompt] =
    import AdjudicationPrompt.{Placeholder, SystemMarker, UserMarker}
    template.flatMap { t =>
      val s = t.indexOf(SystemMarker)
      val u = t.indexOf(UserMarker)
      if s != 0 || u < 0 || t.indexOf(Placeholder) < u then
        Left(s"prompt resource $resourcePath is malformed")
      else
        val system = t.substring(SystemMarker.length, u).trim
        val json   = evidence(request).canonicalJson
        val user   = t.substring(u + UserMarker.length).trim.replace(Placeholder, json)
        Right(RenderedPrompt(system, user))
    }

// The adjudication prompt templates, versioned with the scoring policy (Phase 5 rulings-01
// item 2).
//
// - `Current` (version `Version`) is the template that runs use, and the prompt version in every
//   cache key, decision, and run ID.
// - Earlier versions stay loadable through `byVersion`, so an earlier run stays reproducible.
// - `er-adj-prompt-v1`: the template of the first adjudication run (work order 40).
// - `er-adj-prompt-v2` (rulings-19): the same security rules, response schema, and evidence JSON.
//   It explains the evidence fields and the three outcomes symmetrically, and drops v1's
//   "abstaining is always safe" default. Edited in place by rulings-20 (the template was never
//   sent): no DBLP homonym guidance, balanced weak-evidence wording, and the evidence is rendered
//   without DBLP homonym numbers or homonym features (`hidesHomonyms`).
object AdjudicationPrompt:
  val SystemMarker: String = "=== SYSTEM ==="
  val UserMarker: String   = "=== USER ==="
  val Placeholder: String  = "{{CANDIDATE_JSON}}"

  private val Dir = "scholarchain/entityresolution/adjudication"

  val V1: PromptTemplate = PromptTemplate(
    "er-adj-prompt-v1",
    s"$Dir/prompt-er-adj-prompt-v1.txt",
    "sha256:d296aa8b0e86240dded440a0a838869b8f6091c922fa790e087029daba8f178b",
    hidesHomonyms = false
  )

  val V2: PromptTemplate = PromptTemplate(
    "er-adj-prompt-v2",
    s"$Dir/prompt-er-adj-prompt-v2.txt",
    "sha256:0712124c6064ce7aa055476a3a8f3abd71f38e44b0e0e322b0771d99d33ecbba",
    hidesHomonyms = true
  )

  /** Every known template, by version. */
  val All: Vector[PromptTemplate] = Vector(V1, V2)

  def byVersion(version: String): Either[String, PromptTemplate] =
    val known = All.map(_.version).mkString(", ")
    All.find(_.version == version).toRight(s"unknown prompt version '$version' (known: $known)")

  /** The template that adjudication runs use. */
  val Current: PromptTemplate = V2

  val Version: String      = Current.version
  val ResourcePath: String = Current.resourcePath
  val ContentHash: String  = Current.contentHash

  /** The text of the current template. */
  def template: Either[String, String] = Current.template

  def templateHash: Either[String, String] = Current.templateHash

  /** The cache-key input hash of the request under the current template. */
  def inputHash(request: AdjudicationRequest): String = Current.inputHash(request)

  /** Render the request with the current template. */
  def render(request: AdjudicationRequest): Either[String, RenderedPrompt] =
    Current.render(request)
