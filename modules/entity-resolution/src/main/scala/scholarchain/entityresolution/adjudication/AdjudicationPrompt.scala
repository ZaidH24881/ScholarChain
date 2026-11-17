package scholarchain.entityresolution.adjudication

import java.nio.charset.StandardCharsets
import scholarchain.core.StableHash

/** A rendered prompt: the system text and the user text that carries the candidate data. */
final case class RenderedPrompt(system: String, user: String)

/**
 * The adjudication prompt template, version [[Version]], kept as the module resource
 * [[ResourcePath]] and versioned with the scoring policy (Phase 5 rulings-01 item 2). Any change to
 * the template text needs a new version: [[ContentHash]] pins the text, and a test fails when it
 * changes without a version bump.
 */
object AdjudicationPrompt:
  val Version: String      = "er-adj-prompt-v1"
  val ResourcePath: String =
    "scholarchain/entityresolution/adjudication/prompt-er-adj-prompt-v1.txt"

  /** `sha256` of the template resource bytes for [[Version]]. */
  val ContentHash: String =
    "sha256:d296aa8b0e86240dded440a0a838869b8f6091c922fa790e087029daba8f178b"

  /** Output-token bound of one adjudication call; the response object is small. */
  val MaxOutputTokens: Int = 256

  val SystemMarker: String = "=== SYSTEM ==="
  val UserMarker: String   = "=== USER ==="
  val Placeholder: String  = "{{CANDIDATE_JSON}}"

  /** The template text, read from the classpath. */
  def template: Either[String, String] =
    Option(getClass.getClassLoader.getResourceAsStream(ResourcePath)) match
      case None     => Left(s"prompt resource $ResourcePath is missing")
      case Some(in) =>
        try Right(new String(in.readAllBytes(), StandardCharsets.UTF_8))
        finally in.close()

  def templateHash: Either[String, String] = template.map(StableHash.contentHash)

  /** Render the request into the template's system and user parts. */
  def render(request: AdjudicationRequest): Either[String, RenderedPrompt] =
    template.flatMap { t =>
      val s = t.indexOf(SystemMarker)
      val u = t.indexOf(UserMarker)
      if s != 0 || u < 0 || t.indexOf(Placeholder) < u then
        Left(s"prompt resource $ResourcePath is malformed")
      else
        val system = t.substring(SystemMarker.length, u).trim
        val user   =
          t.substring(u + UserMarker.length).trim.replace(Placeholder, request.canonicalJson)
        Right(RenderedPrompt(system, user))
    }
