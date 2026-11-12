package scholarchain.tests.contracts

import upickle.default.{ReadWriter, read, write}

/**
 * Contract: the project-wide JSON library is uPickle, and its wire format for a plain Scala 3 case
 * class is a JSON object with fields in declaration order, no whitespace, and exact numeric and
 * string encoding. Later core contracts rely on this.
 */
class JsonLibraryContractSuite extends munit.FunSuite {

  final case class Probe(id: String, year: Int, weight: Double, tags: List[String])
      derives ReadWriter

  private val value    = Probe("dblp:conf/x/A01", 2021, 0.5, List("a", "b\"c"))
  private val expected = """{"id":"dblp:conf/x/A01","year":2021,"weight":0.5,"tags":["a","b\"c"]}"""

  test("uPickle writes a case class to the exact expected JSON string") {
    assertEquals(write(value), expected)
  }

  test("uPickle reads the exact JSON string back to an equal value") {
    assertEquals(read[Probe](expected), value)
  }

  test("uPickle rejects JSON missing a required field") {
    val e = intercept[upickle.core.TraceVisitor.TraceException] {
      read[Probe]("""{"id":"x","year":1,"weight":0.0}""")
    }
    val cause = e.getCause
    assert(cause.isInstanceOf[upickle.core.AbortException], s"unexpected cause: $cause")
    assert(
      cause.getMessage.contains("missing keys in dictionary: tags"),
      s"unexpected message: ${cause.getMessage}"
    )
  }
}

/** Tripwire: proves that `sbt check` excludes the `AwsLive` tag. It fails whenever it runs. */
class AwsLiveExclusionTripwireSuite extends munit.FunSuite {

  test("AwsLive tripwire fails if it ever runs".tag(Tags.AwsLive)) {
    fail("AwsLive test ran; check must exclude AwsLive")
  }
}
