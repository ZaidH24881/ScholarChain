package scholarchain.entityresolution.policy

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.security.MessageDigest
import scala.jdk.CollectionConverters.*
import scala.util.Using
import scholarchain.core.*
import scholarchain.entityresolution.{ResearcherFeatures as R, WorkFeatures as W}
import PolicyFixtures.*

/**
 * The default policy `er-v3` (homonym-free) and the `er-v2` reproduction. Synthetic candidates
 * only; no gold label.
 */
class PolicyVariantSuite extends munit.FunSuite:

  private def ok[A](e: Either[String, A]): A = e.fold(x => fail(x), identity)

  private val homonymConflict: Map[String, Double] =
    sameFullName ++ Map(R.HomonymPresent -> 1.0, R.HomonymConflict -> 1.0)

  private val sameHomonym: Map[String, Double] = sameFullName.updated(R.HomonymPresent, 1.0)

  private val positions = Map(SupplementaryFeatures.DistinctPositions -> 1.0)

  private val titles: Map[String, Double] = workFeatures(
    W.TitlesPresent     -> 1.0,
    W.TitleExact        -> 1.0,
    W.TitleTokenJaccard -> 1.0,
    W.TitleLevenshtein  -> 1.0
  )

  private val none: Map[String, Double] = Map.empty

  /** Candidates that cover every homonym rule and term, and pairs without homonym evidence. */
  private def pinned: Vector[(MatchCandidate, Map[String, Double])] = Vector(
    (researcher(sameFullName), none),
    (researcher(homonymConflict), none),
    (researcher(sameHomonym), none),
    (researcher(homonymConflict, SourceType.Crossref, SourceType.Dblp), none),
    (researcher(sameHomonym, SourceType.OpenAlex, SourceType.Dblp), none),
    (researcher(givenNameConflict.updated(R.HomonymConflict, 1.0)), none),
    (researcher(sameFullName.updated(R.SharedResearcherIds, 1.0)), none),
    (researcher(sameFullName.updated(R.SameWork, 1.0)), positions),
    (work(titles), none)
  )

  private def sha256(s: String): String =
    val bytes = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))
    bytes.map(b => String.format("%02x", Byte.box(b))).mkString

  private def line(d: PolicyDecision): String =
    s"${Json.encode(d.decision)}\t${d.path.wire}\t${d.band}\t${d.score}\t${d.exact}"

  private def fingerprint(ds: Vector[PolicyDecision]): String = sha256(ds.map(line).mkString("\n"))

  /**
   * Fingerprint of the `er-v2` decisions of [[pinned]], pinned by work order 43.
   *
   * The `er-v2` reproduction must still produce it byte for byte.
   */
  val PinnedErV2: String = "c5172a1719ffd38ba19c083355a85580b2a65037d1cc453651383b9c98f48cd8"

  /**
   * Fingerprint of the work order 43 ablation (`er-v2-ablate-homonym`) of [[pinned]].
   *
   * The policy-version label is replaced by [[Normalized]].
   *
   * Captured from the ablation code before it was retired (work order 46).
   *
   * `er-v3` must equal it except for the label.
   */
  val PinnedAblationUnlabelled: String =
    "19bd32fa718af8ced7e16c5ed1ff393bc66869a4326290837a1f886ce250b44b"

  private val Normalized = "normalized"

  private def unlabelled(d: PolicyDecision): PolicyDecision =
    val p = d.decision.provenance.copy(policyVersion = Some(Normalized))
    d.copy(decision = d.decision.copy(provenance = p))

  private val V2 = PolicyVariant.ErV2

  private val Rules = MatchPolicy.Rules

  private val HomonymRules = Set(Rules.DblpHomonymDistinct, Rules.DblpPersonKeyEqual)

  private def v3(c: MatchCandidate, s: Map[String, Double] = none): PolicyDecision =
    ok(MatchPolicy.decide(c, s, Cfg, Ctx))

  private def v2(c: MatchCandidate, s: Map[String, Double] = none): PolicyDecision =
    ok(MatchPolicy.decideAs(c, s, Cfg, Ctx, V2))

  private def explicit(c: MatchCandidate, s: Map[String, Double]): PolicyDecision =
    ok(MatchPolicy.decideAs(c, s, Cfg, Ctx, PolicyVariant.Standard))

  private val HomonymKeys = Set(R.HomonymPresent, R.HomonymConflict)

  private def homonymTerm(t: ScoreTerm): Boolean = HomonymKeys.contains(t.name)

  test("re-deciding under er-v2 reproduces the pinned er-v2 fingerprint byte for byte") {
    val ds = pinned.map((c, s) => v2(c, s))
    assertEquals(fingerprint(ds), PinnedErV2)
    assert(ds.forall(_.decision.provenance.policyVersion.contains("er-v2")))
    // The configuration names er-v4; the reproduction still records er-v2.
    assertEquals(Cfg.policyVersion, "er-v4")
  }

  test(
    "er-v4 is the default, records er-v4, and equals the retired ablation on these pairs, but for the label"
  ) {
    // No pinned pair has a generic title or a coauthor collision, so neither er-v4 amendment applies.
    val ds = pinned.map((c, s) => v3(c, s))
    assert(ds.forall(_.decision.provenance.policyVersion.contains("er-v4")), ds.toString)
    assertEquals(fingerprint(ds.map(unlabelled)), PinnedAblationUnlabelled)
    // The explicit standard variant is the default policy, byte for byte.
    assertEquals(fingerprint(pinned.map((c, s) => explicit(c, s))), fingerprint(ds))
    // And it differs from er-v2.
    val old = pinned.map((c, s) => unlabelled(v2(c, s)))
    assertNotEquals(fingerprint(ds.map(unlabelled)), fingerprint(old))
  }

  test("variant names: er-v4 is the default and has no flag; er-v2 is the only named variant") {
    assertEquals(PolicyVariant.Standard.version, ScoringPolicy.Version)
    assertEquals(PolicyVariant.Standard.version, "er-v4")
    assertEquals(V2.version, "er-v2")
    assertEquals(PolicyVariant.ErV2Name, "er-v2")
    assertEquals(PolicyVariant.byName("er-v2"), Right(V2))
    assert(PolicyVariant.byName("er-v3").isLeft)
    assert(PolicyVariant.byName("er-v4").isLeft)
    assert(PolicyVariant.byName("ablate-homonym").isLeft)
    assert(PolicyVariant.byName("").isLeft)
    // The candidate is never changed.
    pinned.foreach((c, s) => assertEquals(v2(c, s).candidate, c))
    pinned.foreach((c, s) => assertEquals(v3(c, s).candidate, c))
  }

  test("er-v3 never fires a homonym rule and never uses a homonym feature") {
    pinned.foreach { (c, s) =>
      val d = v3(c, s)
      assert(!d.decision.rulesFired.exists(HomonymRules.contains), d.toString)
      assert(!d.decision.reasonCodes.exists(HomonymRules.contains), d.toString)
      assert(!d.score.terms.exists(homonymTerm), d.score.terms.toString)
      assert(HomonymKeys.forall(k => !d.decision.features.contains(k)), d.toString)
      assert(!MatchPolicy.deterministic(c, s).exists(f => HomonymRules.contains(f.rule)))
    }
    HomonymRules.foreach(r => assert(!PolicyVariant.Standard.allows(r), r))
    assertEquals(PolicyVariant.Standard.absentFeatures, HomonymKeys)
  }

  test("er-v2 still fires both homonym rules, which er-v3 does not") {
    val distinct = researcher(homonymConflict)
    assertEquals(v2(distinct).decision.rulesFired, Vector(Rules.DblpHomonymDistinct))
    assertEquals(v2(distinct).path, MatchPath.DeterministicBibliographic)
    assertEquals(v3(distinct).path, MatchPath.Probabilistic)
    val finding = Some(DeterministicFinding(false, Rules.DblpHomonymDistinct))
    assertEquals(MatchPolicy.deterministic(distinct, none, V2), finding)
    assertEquals(MatchPolicy.deterministic(distinct, none), None)

    val same = researcher(sameHomonym)
    assertEquals(v2(same).outcome, MatchOutcome.Accepted)
    assertEquals(v2(same).decision.rulesFired, Vector(Rules.DblpPersonKeyEqual))
    assertEquals(v3(same).path, MatchPath.Probabilistic)
    assert(V2.allows(Rules.DblpPersonKeyEqual) && V2.allows(Rules.DblpHomonymDistinct))
  }

  test("other rules, thresholds, and weights are unchanged in er-v3") {
    val sameWork = researcher(sameFullName.updated(R.SameWork, 1.0))
    assertEquals(v3(sameWork, positions).decision.rulesFired, Vector(Rules.SameWork))
    assert(PolicyVariant.Standard.allows(Rules.SameWork))
    assert(PolicyVariant.Standard.allows(Rules.WorkBibliographicEqual))

    val shared = v3(researcher(homonymConflict.updated(R.SharedResearcherIds, 1.0)))
    assertEquals(shared.path, MatchPath.ExactId)
    assertEquals(shared.outcome, MatchOutcome.Accepted)

    // A pair without homonym evidence is decided the same way, with the same score.
    val plain = researcher(sameFullName, SourceType.Crossref, SourceType.Dblp)
    val a     = v3(plain)
    val b     = v2(plain)
    assertEquals((a.outcome, a.path, a.band), (b.outcome, b.path, b.band))
    assertEqualsDouble(a.score.value, b.score.value, 0.0)
    assertEquals(a.score.terms, b.score.terms.filterNot(homonymTerm))
  }

  test("homonym features are absent from the er-v3 score and decision, not scored as 0") {
    // A cross-source pair: no deterministic rule, so the score decides under both policies.
    val c   = researcher(homonymConflict, SourceType.Crossref, SourceType.Dblp)
    val old = v2(c)
    val now = v3(c)
    val t   = old.score.terms.find(_.name == R.HomonymConflict)
    assertEquals(t.map(_.contribution), Some(-4.0))
    assert(!now.score.terms.exists(homonymTerm), now.score.terms.toString)
    assertEqualsDouble(now.score.logit, old.score.logit + 4.0, 1e-12)
    assert(now.score.value > old.score.value)
    assert(HomonymKeys.forall(k => !now.decision.features.contains(k)), now.toString)
    assert(HomonymKeys.forall(old.decision.features.contains))
    assertEqualsDouble(now.decision.features(MatchPolicy.ScoreFeature), now.score.value, 0.0)

    // A value of 0 is a term of value 0 under er-v2; er-v3 has no term at all.
    assert(v2(researcher(sameFullName)).score.terms.exists(t => homonymTerm(t) && t.value == 0.0))
    assert(!v3(researcher(sameFullName)).score.terms.exists(homonymTerm))

    // The scoring functions on their own.
    val am   = MatchEntityType.AuthorMention
    val full = ScoringPolicy.scoreErV2(am, homonymConflict, none)
    val cut  = ScoringPolicy.score(am, homonymConflict, none)
    assertEquals(cut.terms, full.terms.filterNot(homonymTerm))
    val wt = MatchEntityType.Work
    assertEquals(ScoringPolicy.scoreErV2(wt, titles, none), ScoringPolicy.score(wt, titles, none))
  }

  test("a configuration naming er-v2 is refused: no production path can select er-v2") {
    val old = Cfg.copy(policyVersion = "er-v2")
    val r   = MatchPolicy.checkConfig(old)
    assert(r.left.exists(_.contains("er-v4")), r.toString)
    assert(MatchPolicy.decide(researcher(sameFullName), none, old, Ctx).isLeft)
    // The pre-amendment er-v3 is refused too: decisions never misreport the policy.
    assert(MatchPolicy.checkConfig(Cfg.copy(policyVersion = "er-v3")).isLeft)
  }

  private def isScala(p: Path): Boolean = p.toString.endsWith(".scala")

  private def scalaFiles(root: Path): Vector[Path] =
    Using.resource(Files.walk(root))(_.iterator().asScala.toVector).filter(isScala)

  private def read(p: Path): String = Files.readString(p, StandardCharsets.UTF_8)

  private val Roots = Vector(
    Paths.get("modules/entity-resolution/src/main/scala/scholarchain/entityresolution"),
    Paths.get("src/main/scala/scholarchain/entityresolution")
  )

  private val Markers = Vector("PolicyVariant.ErV2", "ErV2Name", "PolicyVariant.byName")

  test("only gold-set code and the variant definition select the er-v2 variant") {
    val root    = Roots.find(Files.isDirectory(_)).getOrElse(fail("no sources"))
    val allowed = Vector("policy/PolicyVariant.scala", "evaluation/EvaluateGoldMain.scala")
    val files   = scalaFiles(root).filterNot(p => allowed.map(root.resolve).contains(p))
    assert(files.exists(_.endsWith("review/ReviewQueueMain.scala")), files.toString)
    val found = files.flatMap(p => Markers.filter(read(p).contains).map(m => s"$p: $m"))
    assertEquals(found, Vector.empty)

    // Only MatchPolicy (standard variant) and the redecide path call decideAs.
    val callers = Vector("policy/MatchPolicy.scala", "evaluation/Predictions.scala")
    val calling = scalaFiles(root).filter(p => read(p).contains("decideAs("))
    assertEquals(calling.toSet, callers.map(root.resolve).toSet)

    // Only the variant calls the er-v2 score; ScoringPolicy defines it.
    val v2Score = scalaFiles(root).filter(p => read(p).contains("scoreErV2("))
    val owners  = Vector("policy/PolicyVariant.scala", "policy/ScoringPolicy.scala")
    assertEquals(v2Score.toSet, owners.map(root.resolve).toSet)

    // Production entry points never name a policy variant or the er-v2 variant.
    Vector("review/ReviewQueueMain.scala", "review/AdjudicationMain.scala").foreach { f =>
      val text = read(root.resolve(f))
      assert(!text.contains("PolicyVariant"), s"$f names a policy variant")
      assert(!text.contains("ErV2"), s"$f names the er-v2 variant")
      assert(!text.contains("decideAs"), s"$f selects a variant")
    }
  }
