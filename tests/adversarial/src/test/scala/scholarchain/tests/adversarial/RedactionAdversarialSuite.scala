package scholarchain.tests.adversarial

import java.nio.charset.StandardCharsets
import scholarchain.core.SourceType
import scholarchain.core.config.AuthConfig
import scholarchain.hadoop.{
  NormalizeFailure,
  RawInput,
  RawInputs,
  RejectFactory,
  RejectReason,
  Stage
}
import scholarchain.hadoop.normalize.OrcidNormalizer
import scholarchain.services.*
import SvcAdv.*

/**
 * Work order 08, category 20: logging redaction. The API key, Secrets Manager failures, the
 * question text, and model text must never reach log lines, metrics, responses other than the
 * answer, the explain record, or the query-audit record. B02b-1 (`work-order-02b-report.md`): ORCID
 * emails and addresses must not persist in reject or origin excerpts when the excerpt limit is
 * raised through configuration.
 */
class RedactionAdversarialSuite extends munit.FunSuite:

  private val Arn = "arn:aws:secretsmanager:us-east-2:000000000000:secret:adv-redact-Q1w2E3"

  private def leaks(where: String, text: String, needles: Vector[String]): Vector[String] =
    needles.filter(n => text.contains(n)).map(n => s"$where contains '$n'")

  // ------------------------------------------------------------------ API key

  test("20. the API key never reaches logs, metrics, or responses, whatever the request") {
    using(harness()) { h =>
      val keyQuestion = s"Is $ApiKeyValue the key of Ada Lovelace in 2015-2026?"
      val reqs        = Vector(
        request("GET", "/v1/jobs/job-x"),
        request("GET", "/v1/jobs/job-x", key = Some(ApiKeyValue + "-wrong")),
        request("GET", "/v1/jobs/job-x", key = Some(ApiKeyValue.reverse)),
        request("GET", "/v1/no-route", headers = Map("Authorization" -> s"Bearer $ApiKeyValue")),
        request("POST", "/v1/query", Some(queryBody("async", keyQuestion))),
        request("POST", "/v1/query", Some(s"""{"question": "$ApiKeyValue", "x": 1}""")),
        request("GET", s"/v1/evidence/$ApiKeyValue")
      )
      val outs = reqs.map(h.app.handle)
      val m    = h.app.handle(request("GET", "/metrics"))
      val all  = (h.log.lines ++ outs.map(_.body) ++ outs.flatMap(_.headers.map(_._2)) :+ m.body)
        .mkString("\n")
      // The evidence route echoes a path ID in its 404 details; that is the caller's own path.
      val needles = Vector(ApiKeyValue + "-wrong", ApiKeyValue.reverse, "Bearer")
      assertEquals(leaks("output", all, needles), Vector.empty[String])
      val logsAndMetrics = (h.log.lines :+ m.body).mkString("\n")
      assertEquals(leaks("logs or metrics", logsAndMetrics, Vector(ApiKeyValue)), Vector.empty)
      assert(h.log.lines.nonEmpty)
    }
  }

  // ------------------------------------------------------------------ Secrets Manager failures

  test("20. a Secrets Manager failure message never reaches logs, responses, or startup errors") {
    val leak                                    = "sk-LEAKED-secret-in-exception-91f"
    val fetch: String => Either[String, String] =
      _ => throw IllegalStateException(s"AccessDenied for $Arn: value was $leak")
    val src = SecretsManagerKeySource(Arn, 300000L, fetch, StepClock(1L))
    using(harness(keys = src)) { h =>
      val outs = Vector(
        h.app.handle(request("GET", "/v1/jobs/job-x")),
        h.app.handle(request("GET", "/readyz", key = None)),
        h.app.handle(request("GET", "/metrics"))
      )
      outs.foreach(o => assertEquals(o.status, 503, o.body))
      val text = (h.log.lines ++ outs.map(_.body)).mkString("\n")
      assertEquals(leaks("output", text, Vector(leak, Arn, "AccessDenied")), Vector.empty[String])
    }
    val auth    = AuthConfig("X-Api-Key", "SCHOLARCHAIN_API_KEY", Some(Arn), 300000L)
    val startup = ApiKeySources.fromConfig(auth, _ => None, fetch, StepClock(1L))
    assert(startup.isLeft)
    assertEquals(
      leaks("startup error", startup.left.toOption.get, Vector(leak, Arn)),
      Vector.empty[String]
    )
    // An SDK-side Left with a message is reduced the same way.
    val sdkLeft =
      ApiKeySources.fromConfig(auth, _ => None, _ => Left(s"denied: $leak"), StepClock(1L))
    assertEquals(
      leaks("startup error", sdkLeft.left.toOption.get, Vector(leak)),
      Vector.empty[String]
    )
  }

  // ------------------------------------------------------------------ model text and question text

  private val Marker   = "MODEL-REASONING-ADV-5c1e"
  private val Question =
    "What is the collaboration profile of Ada Lovelace in 2015-2026? QTOKEN-91c2"

  test("20. model reasoning text and question text never reach logs, metrics, explain, or audit") {
    val badClaim = RagAdv.claim(
      "c2",
      "METRIC_VALUE",
      s"Let me think step by step: $Marker so she wrote 12 papers.",
      Vector("ev:not-in-bundle"),
      researchers = Vector(RagAdv.Ada.id)
    )
    val planner: Int => String = n =>
      if n == 0 then s"Thinking aloud: $Marker. {\"decision\": \"PLAN\", \"$Marker\": 1"
      else RagAdv.plan("RESEARCHER_PROFILE", Vector("Ada Lovelace"))
    val audit = CapturingAudit()
    val wf    = ragWorkflow(adaTransport(planner, Vector(badClaim)), audit)
    using(harness(workflow = Some(wf))) { h =>
      val r = h.app.handle(post(queryBody(question = Question)))
      assertEquals(r.status, 200, r.body)
      val queryId = json(r)("queryId").str
      val explain = h.app.handle(request("GET", s"/v1/explain/$queryId"))
      assertEquals(explain.status, 200, explain.body)
      // The fixture really produced model text: one rejected planner reply and a removed claim.
      val ex = json(explain)
      assertEquals(ex("counters")("plannerAttempts").num, 2.0, explain.body)
      val c2 = ex("verification")("claims").arr.find(_("claimId").str == "c2")
      assertEquals(c2.map(_("kept").bool), Some(false), explain.body)
      val metrics = h.app.handle(request("GET", "/metrics")).body
      assertEquals(audit.audits.size, 1, "one audit record per query")
      val needles = Vector(Marker, "QTOKEN-91c2", "Let me think", "Thinking aloud")
      val found   =
        leaks("log", h.log.lines.mkString("\n"), needles) ++
          leaks("metrics", metrics, needles) ++
          leaks("explain", explain.body, needles) ++
          leaks("audit", audit.audits.mkString("\n"), needles)
      assertEquals(found, Vector.empty[String])
      // The rejected claim is not in the answer either.
      assert(!r.body.contains(Marker), r.body)
    }
  }

  // ------------------------------------------------------------------ B02b-1 (hadoop rejects)

  private val Email   = "person.private@example.org"
  private val Street  = "ZZ-PRIVATE-STREET-42"
  private val Padding = "x" * 700 // places the private elements past the default 512 characters

  private def orcidDoc(withId: Boolean): String =
    val id = if withId then
      "<c:orcid-identifier><c:path>0000-0001-5022-4000</c:path></c:orcid-identifier>"
    else ""
    s"""<?xml version="1.0" encoding="UTF-8"?>
       |<r:record xmlns:r="http://www.orcid.org/ns/record" xmlns:c="http://www.orcid.org/ns/common"
       |  xmlns:p="http://www.orcid.org/ns/person" xmlns:m="http://www.orcid.org/ns/email"
       |  xmlns:a="http://www.orcid.org/ns/address" xmlns:h="http://www.orcid.org/ns/history"
       |  xmlns:pd="http://www.orcid.org/ns/personal-details">
       |  <!-- $Padding -->
       |  $id
       |  <p:person>
       |    <p:name><pd:given-names>Q</pd:given-names></p:name>
       |    <m:emails><m:email><m:email>$Email</m:email></m:email></m:emails>
       |    <a:addresses><a:address><a:country>$Street</a:country></a:address></a:addresses>
       |  </p:person>
       |</r:record>""".stripMargin

  private val raised = Adv.settings(Adv.hadoopConfig("hadoop.rejects.max-excerpt-chars = 65536"))

  private def raw(doc: String): RawInput = RawInput.utf8("orcid/adv.xml", Some(0L), doc)

  test("20. B02b-1 fixture: with the default limit (512) the private elements are cut off") {
    val s = Adv.settings()
    assertEquals(s.hadoop.rejects.maxExcerptChars, 512)
    val failure = new OrcidNormalizer(s).normalize(raw(orcidDoc(withId = false))).result
    assertEquals(failure.left.toOption.map(_.reason), Some(RejectReason.MissingKey))
    val rej = RejectFactory(s, Stage.SourceNormalize).build(
      SourceType.Orcid,
      raw(orcidDoc(withId = false)),
      failure.left.toOption.get
    )
    assert(!rej.excerpt.exists(_.contains(Email)), rej.excerpt)
    assertEquals(raised.hadoop.rejects.maxExcerptChars, 65536)
  }

  test("20. B02b-1: a rejected ORCID summary's reject excerpt holds no email or address") {
    val doc     = orcidDoc(withId = false)
    val failure = new OrcidNormalizer(raised).normalize(raw(doc)).result.left.toOption.get
    assertEquals(failure.reason, RejectReason.MissingKey)
    val rej =
      RejectFactory(raised, Stage.SourceNormalize).build(SourceType.Orcid, raw(doc), failure)
    val excerpt = rej.excerpt.getOrElse("")
    assert(excerpt.nonEmpty)
    assertEquals(
      leaks("reject excerpt", excerpt, Vector(Email, Street)),
      Vector.empty[String],
      "the ORCID ingestion drops do not apply to reject excerpts"
    )
  }

  test(
    "20. B02b-1: an accepted ORCID summary's origin excerpt, copied into conflict rejects, holds no email or address"
  ) {
    val doc = orcidDoc(withId = true)
    val env = new OrcidNormalizer(raised).normalize(raw(doc)).result.toOption.get
    // The payload itself is clean (the module test covers this) ...
    assert(!scholarchain.hadoop.Codec.encode(env.payload).contains(Email))
    // ... but the origin excerpt travels with the envelope and becomes the excerpt of a
    // CONFLICTING_DUPLICATE reject (NormalizedRecordReducer, RawInputs.fromOrigin).
    val conflict = RejectFactory(raised, Stage.SourceNormalize).build(
      SourceType.Orcid,
      RawInputs.fromOrigin(env.origin),
      NormalizeFailure(
        RejectReason.ConflictingDuplicate,
        "another copy differs",
        Some(env.sourceRecordId)
      )
    )
    val text = env.origin.excerpt + "\n" + conflict.excerpt.getOrElse("")
    assertEquals(
      leaks("origin or conflict excerpt", text, Vector(Email, Street)),
      Vector.empty[String]
    )
  }
