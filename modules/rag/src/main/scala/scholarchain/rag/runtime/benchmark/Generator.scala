package scholarchain.rag.runtime.benchmark

import scholarchain.core.*
import scholarchain.rag.runtime.*
import scholarchain.storage.TemporalComparison

// One semantic unit of the run that the generator may draw on.
final case class ProfileUnit(summaryId: String, researcherId: String)

final case class TopicUnit(summaryId: String, name: String)

// The subject S of the researcher questions, a coauthor C, and a researcher T two hops away.
final case class Subject(
    id: String,
    name: String,
    coauthor: String,
    coauthorName: String,
    target: String,
    targetName: String,
    profileKey: String
)

final case class EdgeFacts(jointPublicationCount: Long, weight: Double)

// One expected ranking: (researcher ID, ranked value), best first; the rank is the 1-based
// position.
type ExpectedRanking = Vector[(String, Double)]

// Everything the question templates need, read once from the run.
final case class GeneratorFacts(
    s: Subject,
    ambiguous: Vector[(String, Vector[String])],
    rankWeighted: ExpectedRanking,
    rankCoauthors: ExpectedRanking,
    rankBridges: ExpectedRanking,
    rankTeams: ExpectedRanking,
    allYears: ResearcherMetrics,
    primary: ResearcherMetrics,
    edge: EdgeFacts,
    coauthorJoints: Vector[Long],
    pathLength: Option[Int],
    componentSize: Option[Long],
    communitySize: Option[Long],
    bridge: Option[ResearcherBridge],
    comparison: TemporalComparison,
    topic: TopicUnit
)

// The generator's own identity and ranking rules over the exported records (M4): no
// `ResearcherResolver`, no rank index, no workflow code.
//   - Name key of a researcher: its exported `normalizedName` with a trailing DBLP homonym number
//     (" NNNN") removed. Two researchers are namesakes when their keys are equal.
//   - A name is expected to RESOLVE to `id` when `id` is the only researcher with its key and its
//     display name carries no DBLP homonym number (the question then uses that display name).
//   - A name is expected to be AMBIGUOUS when two to `resolver.max-candidates` researchers share
//     its key; the expected candidates are exactly those researchers (the question uses the
//     display name without its homonym number).
//   - A ranking is every exported row of the window that has the attribute, sorted by value,
//     highest first, ties by researcher ID in descending string order (the documented storage
//     tie rule), cut at `rankLimit`; the rank is the 1-based position.
final class ExpectedRules(researchers: Vector[ExportedResearcher], maxCandidates: Int):
  private val Numbered = "^(.*\\S) [0-9]{4}$".r

  def base(s: String): String = s match
    case Numbered(b) => b
    case _           => s

  def numbered(s: String): Boolean = Numbered.matches(s)

  private val byId: Map[String, ExportedResearcher] = researchers.map(r => (r.id, r)).toMap

  def keyOf(r: ExportedResearcher): Option[String] = r.normalizedName.map(base)

  private val groups: Map[String, Vector[String]] =
    researchers.flatMap(r => keyOf(r).map(k => (k, r.id))).groupMap(_._1)(_._2)

  def nameOf(id: String): Option[String] = byId.get(id).flatMap(_.name)

  def namesakes(id: String): Vector[String] =
    byId.get(id).flatMap(keyOf).flatMap(groups.get).getOrElse(Vector.empty).sorted

  def uniqueName(id: String): Option[String] =
    nameOf(id).filter(n => !numbered(n) && namesakes(id) == Vector(id))

  // The question name and expected candidates of `id`'s name, when it is ambiguous.
  def ambiguous(id: String): Option[(String, Vector[String])] =
    val ns = namesakes(id)
    val ok = ns.size >= 2 && ns.size <= maxCandidates
    nameOf(id).filter(_ => ok).map(n => (base(n), ns))

  def key(id: String): Option[String] = byId.get(id).flatMap(keyOf)

object ExpectedRules:
  // Value desc, then researcher ID desc; at most `limit` rows.
  def ranking(rows: Vector[ExportedRow], attribute: String, limit: Int): ExpectedRanking =
    val xs = rows.flatMap(r => r.values.get(attribute).map(v => (r.researcherId, v)))
    xs.sortWith((a, b) => if a._2 != b._2 then a._2 > b._2 else a._1 > b._1).take(limit)

  // The exported attribute of each ranked metric (the Spark record field names).
  val WeightedDegree: String             = "weightedDegree"
  val DistinctCoauthorCount: String      = "distinctCoauthorCount"
  val MaximumCoauthorsOnOnePaper: String = "maximumCoauthorsOnOnePaper"
  val ParticipationCoefficient: String   = "participationCoefficient"

// Derives the question set from the run's own records: subjects, pairs, homonyms, and topics are
// selected by fixed rules over the run's semantic units (in summary ID order), graph reads, and the
// exported records, so the same run and spec always give the same file. Expected identities and
// rankings come from [[ExpectedRules]] over the exported records; expected metric, edge, path,
// component, and community values are copied from direct key reads of the stored records.
final class BenchmarkGenerator(
    spec: BenchmarkSpec,
    cfg: RuntimeConfig,
    reads: RuntimeReads,
    records: RunRecords,
    profiles: Vector[ProfileUnit],
    topics: Vector[TopicUnit]
):
  private type E[A] = Either[String, A]

  private type Pool = E[Vector[String]]

  private val limit = cfg.retrieval.coauthorLimit

  private val emptyPool: Pool = Right(Vector.empty)

  private lazy val rules: E[ExpectedRules] =
    records.researchers.map(ExpectedRules(_, cfg.resolver.maxCandidates))

  private def win(n: String): E[NamedWindow] =
    cfg.window(n).toRight(s"window $n is not configured")

  private def se[A](e: Read[A]): E[A] = e.left.map(_.message)

  def uniqueName(id: String): E[Option[String]] = rules.map(_.uniqueName(id))

  private def firstSome[A, B](xs: Vector[A])(f: A => E[Option[B]]): E[Option[B]] =
    val start: E[Option[B]] = Right(None)
    xs.foldLeft(start)((acc, x) => acc.flatMap(found => if found.isDefined then acc else f(x)))

  private def coauthorsOf(id: String, w: NamedWindow): E[Vector[String]] =
    se(reads.directCoauthors(id, w.window, limit)).map(_.map(_.link.researcherId))

  // Rows in the primary window (with coreness and a community) and in both comparison windows.
  private def eligible(id: String, w: NamedWindow, c1: NamedWindow, c2: NamedWindow) =
    for
      m  <- se(reads.metrics(id, w.window))
      a  <- se(reads.metrics(id, c1.window))
      b  <- se(reads.metrics(id, c2.window))
      cm <- se(reads.membership(id, w.window))
    yield m.exists(_.coreness.isDefined) && a.isDefined && b.isDefined && cm.isDefined

  private def pathsOf(s: String, t: String, w: NamedWindow) =
    se(reads.shortestPaths(s, t, w.window, cfg.retrieval.pathDepth, 1))

  // A unique-named researcher two hops from `s` through `c`, with no direct edge to `s`.
  private def targetOf(s: String, c: String, w: NamedWindow): E[Option[(String, String)]] =
    coauthorsOf(c, w).flatMap { ts =>
      firstSome(ts.filter(t => t != s && t != c)) { t =>
        for
          tn    <- uniqueName(t)
          edge  <- se(reads.pairEdge(s, t, w.window))
          paths <- if tn.isEmpty || edge.nonEmpty then Right(Vector.empty) else pathsOf(s, t, w)
        yield Option.when(paths.nonEmpty)((t, tn.get))
      }
    }

  private def pairOf(s: String, w: NamedWindow): E[Option[(String, String, String, String)]] =
    coauthorsOf(s, w).flatMap { cs =>
      firstSome(cs.filter(_ != s)) { c =>
        uniqueName(c).flatMap {
          case None     => Right(None)
          case Some(cn) => targetOf(s, c, w).map(_.map((t, tn) => (c, cn, t, tn)))
        }
      }
    }

  private def subjectFrom(p: ProfileUnit, w: NamedWindow, c1: NamedWindow, c2: NamedWindow) =
    val id = p.researcherId
    for
      name <- uniqueName(id)
      ok   <- if name.isEmpty then Right(false) else eligible(id, w, c1, c2)
      pair <- if ok then pairOf(id, w) else Right(None)
    yield pair.map((c, cn, t, tn) => Subject(id, name.get, c, cn, t, tn, p.summaryId))

  def subject: E[Subject] =
    val probes = profiles.sortBy(_.summaryId).take(spec.maxSubjectProbes)
    val none   = s"no subject among the first ${spec.maxSubjectProbes} profiles meets the rules"
    for
      w  <- win(spec.primary)
      c1 <- win(spec.compareFirst)
      c2 <- win(spec.compareSecond)
      s  <- firstSome(probes)(subjectFrom(_, w, c1, c2))
      ok <- s.toRight(none)
    yield ok

  private def poolOf(p: ProfileUnit, a: NamedWindow): Pool =
    se(reads.directCoauthors(p.researcherId, a.window, limit)).map { ls =>
      p.researcherId +: ls.map(_.link.researcherId)
    }

  private def addPool(a: NamedWindow)(acc: Pool, p: ProfileUnit): Pool =
    acc.flatMap { v =>
      if v.size >= spec.maxAmbiguousProbes then Right(v) else poolOf(p, a).map(v ++ _)
    }

  // Names shared by two or more researchers ([[ExpectedRules.ambiguous]]). Pool: each
  // researcher-profile subject (in summary ID order) followed by its all-years coauthors, at most
  // `maxAmbiguousProbes` researchers. Researchers whose display name carries a DBLP homonym number
  // are tried first, then the others, each name key once; the first `ambiguousNames` ambiguous
  // names are kept, with their namesakes from the exported records as the expected candidates.
  def ambiguous: E[Vector[(String, Vector[String])]] =
    for
      r    <- rules
      a    <- win(spec.profile)
      pool <- profiles.sortBy(_.summaryId).foldLeft(emptyPool)(addPool(a))
    yield
      val ids      = pool.distinct.take(spec.maxAmbiguousProbes)
      val isNumber = (id: String) => r.nameOf(id).exists(r.numbered)
      val ordered  = ids.filter(isNumber) ++ ids.filterNot(isNumber)
      val keyed    = ordered.flatMap(id => r.key(id).map((id, _))).distinctBy(_._2)
      keyed.flatMap((id, _) => r.ambiguous(id)).take(spec.ambiguousNames)

  private def need[A](o: Option[A], what: String): E[A] = o.toRight(s"the subject has no $what")

  private def rankBy(rows: E[Vector[ExportedRow]], attribute: String): E[ExpectedRanking] =
    rows.map(ExpectedRules.ranking(_, attribute, spec.rankLimit))

  def facts: E[GeneratorFacts] =
    import ExpectedRules.*
    for
      s      <- subject
      amb    <- ambiguous
      _      <- Either.cond(amb.size >= spec.ambiguousNames, (), s"${amb.size} ambiguous names")
      w      <- win(spec.primary)
      a      <- win(spec.profile)
      c1     <- win(spec.compareFirst)
      c2     <- win(spec.compareSecond)
      rankWd <- rankBy(records.metrics(w.name), WeightedDegree)
      rankDc <- rankBy(records.metrics(a.name), DistinctCoauthorCount)
      rankBr <- rankBy(records.bridges(w.name), ParticipationCoefficient)
      rankMx <- rankBy(records.metrics(w.name), MaximumCoauthorsOnOnePaper)
      mA     <- se(reads.metrics(s.id, a.window)).flatMap(need(_, "all-years metrics"))
      mW     <- se(reads.metrics(s.id, w.window)).flatMap(need(_, "primary metrics"))
      edge   <- se(reads.pairEdge(s.id, s.coauthor, w.window)).flatMap(need(_, "coauthor edge"))
      links  <- se(reads.directCoauthors(s.id, w.window, limit))
      paths  <- pathsOf(s.id, s.target, w)
      comp   <- se(reads.component(mW.componentId, w.window))
      mem    <- se(reads.membership(s.id, w.window))
      br     <- se(reads.bridge(s.id, w.window))
      cmp    <- se(reads.compareWindows(s.id, c1.window, c2.window))
      topic  <- topics.sortBy(_.summaryId).headOption.toRight("the run has no topic unit")
    yield GeneratorFacts(
      s,
      amb,
      rankWd,
      rankDc,
      rankBr,
      rankMx,
      mA,
      mW,
      EdgeFacts(edge.evidence.jointPublicationCount, edge.evidence.weight),
      links.take(3).map(_.evidence.jointPublicationCount),
      paths.headOption.map(_.path.pathLength),
      comp.map(_.componentSize),
      mem.map(_.communitySize),
      br,
      cmp,
      topic
    )

  def generate(runId: String, snapshot: String): E[QuestionSet] =
    for
      f <- facts
      w <- win(spec.primary)
      a <- win(spec.profile)
      c <- win(spec.compareFirst)
      d <- win(spec.compareSecond)
    yield QuestionSet(
      spec.questionSetFormat,
      spec.specVersion,
      spec.generatorVersion,
      runId,
      snapshot,
      QuestionTemplates(spec, cfg, f, w.name, a.name, c.name, d.name).all
    )
