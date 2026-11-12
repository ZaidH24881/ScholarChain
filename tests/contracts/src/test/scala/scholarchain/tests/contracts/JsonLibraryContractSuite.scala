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

/**
 * Tripwire: proves that `sbt check` excludes the `AwsLive` tag. The tagged test fails whenever it
 * runs.
 *
 * The untagged companion test keeps the suite non-empty after tag filtering. Without it, MUnit
 * reports the whole suite as ignored through a suite-level `testIgnored` event. junit-interface
 * 1.3.3 (pulled in by MUnit 1.3.3) throws a NullPointerException on that event, because a suite
 * description has no method name. JUnit then records a "Test mechanism" failure that only its own
 * `Result` sees: the console printed "1 failed, 1 ignored, 0 total" while sbt counted nothing.
 */
class AwsLiveExclusionTripwireSuite extends munit.FunSuite {

  private val tripwireName = "AwsLive tripwire fails if it ever runs"

  test(tripwireName.tag(Tags.AwsLive)) {
    fail("AwsLive test ran; check must exclude AwsLive")
  }

  test("tripwire carries the AwsLive tag whose name the build excludes") {
    // build.sbt passes --exclude-tags=AwsLive; the tag name must match it exactly.
    assertEquals(Tags.AwsLive.value, "AwsLive")
    val tagged = munitTests().filter(_.tags.contains(Tags.AwsLive)).map(_.name).toList
    assertEquals(tagged, List(tripwireName))
  }
}
