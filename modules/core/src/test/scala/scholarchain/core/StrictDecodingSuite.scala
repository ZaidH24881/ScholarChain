package scholarchain.core

import upickle.default.{ReadWriter, macroRW}
import Fixtures.*

/** A probe with a derived codec and no strictness annotation: shows uPickle's own default. */
final case class UnannotatedProbe(a: Int)

object UnannotatedProbe:
  given ReadWriter[UnannotatedProbe] = macroRW

/**
 * Decoding rejects JSON keys that are not part of a record's schema, at every nesting level. A v1
 * decoder must not silently drop an extra or future field (for example a `reasoning` field).
 */
class StrictDecodingSuite extends munit.FunSuite:

  private def withKey(json: String, key: String): String =
    val js = ujson.read(json)
    js.obj(key) = ujson.Str("injected")
    ujson.write(js)

  private def assertUnknownKey[A](result: Either[String, A], key: String)(using
      munit.Location
  ): Unit =
    assert(result.isLeft, s"expected decoding to fail on unknown key '$key', got $result")
    assert(result.left.exists(_.contains(key)), result)

  test("uPickle 4.4.3 default: an unannotated derived codec ignores unknown keys") {
    assertEquals(
      Json.decode[UnannotatedProbe]("""{"a": 1, "reasoning": "x"}"""),
      Right(UnannotatedProbe(1))
    )
  }

  test("an extra top-level key such as 'reasoning' is rejected") {
    assertUnknownKey(
      Json.decode[AnswerResponse](withKey(Json.encode(Response), "reasoning")),
      "reasoning"
    )
    assertUnknownKey(Json.decode[WorkRecord](withKey(Json.encode(Work), "reasoning")), "reasoning")
    assertUnknownKey(Json.decode[RunManifest](withKey(Json.encode(Manifest), "extra")), "extra")
  }

  test("an extra key inside nested provenance is rejected") {
    val js = ujson.read(Json.encode(Work))
    js("provenance").obj("modelReasoning") = ujson.Str("injected")
    assertUnknownKey(Json.decode[WorkRecord](ujson.write(js)), "modelReasoning")
    assertUnknownKey(
      Json.decode[Provenance](withKey(Json.encode(Work.provenance), "extra")),
      "extra"
    )
  }

  test("an extra key inside a nested AuthorMention is rejected") {
    val js = ujson.read(Json.encode(Work))
    js("authors")(1).obj("orcidGuess") = ujson.Str("injected")
    assertUnknownKey(Json.decode[WorkRecord](ujson.write(js)), "orcidGuess")
    val deeper = ujson.read(Json.encode(Work))
    deeper("authors")(0)("provenance").obj("extra") = ujson.Str("injected")
    assertUnknownKey(Json.decode[WorkRecord](ujson.write(deeper)), "extra")
  }

  test("extra keys inside other nested helper records are rejected") {
    val window = ujson.read(Json.encode(Edge))
    window("window").obj("extra") = ujson.Num(1)
    assertUnknownKey(Json.decode[CoauthorEdge](ujson.write(window)), "extra")
    val row = ujson.read(Json.encode(Response))
    row("researchers")(0).obj("extra") = ujson.Num(1)
    assertUnknownKey(Json.decode[AnswerResponse](ujson.write(row)), "extra")
    val bridge = ujson.read(Json.encode(Metrics))
    bridge("bridge").obj("extra") = ujson.Num(1)
    assertUnknownKey(Json.decode[ResearcherMetrics](ujson.write(bridge)), "extra")
    val bounds = ujson.read(Json.encode(Plan))
    bounds("bounds").obj("extra") = ujson.Num(1)
    assertUnknownKey(Json.decode[QueryPlan](ujson.write(bounds)), "extra")
    val claim = ujson.read(Json.encode(Response))
    claim("claims")(0).obj("reasoning") = ujson.Str("injected")
    assertUnknownKey(Json.decode[AnswerResponse](ujson.write(claim)), "reasoning")
    val item = ujson.read(Json.encode(Bundle))
    item("semanticContext")(0).obj("extra") = ujson.Num(1)
    assertUnknownKey(Json.decode[EvidenceBundle](ujson.write(item)), "extra")
  }

  test("free-form string maps still accept any key") {
    val js = ujson.read(Json.encode(Node))
    js("properties").obj("anyNewProperty") = ujson.Str("v")
    assertEquals(
      Json.decode[GraphNode](ujson.write(js)).map(_.properties.get("anyNewProperty")),
      Right(Some("v"))
    )
  }
