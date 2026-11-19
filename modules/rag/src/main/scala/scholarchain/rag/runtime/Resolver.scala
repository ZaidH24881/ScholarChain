package scholarchain.rag.runtime

import scholarchain.core.*
import scholarchain.storage.ResearcherNode

// ---------------------------------------------------------------------------------------------
// Stage 2, ResearcherResolverAgent (deterministic). A name maps to canonical researcher IDs only
// through the graph templates `researcher-by-id` and `researchers-by-name` (exact match on the
// Spark `normalizedName`, see [[NameFold]]), never through the model or vector similarity.
//
// Candidate set of a name (at most `resolver.max-candidates`):
//   - a researcher ID written as the name (`orcid:`, `openalex:A`, `sc:r:v1:`): that node only;
//   - a name the user typed WITH a DBLP homonym number (`Wei Wang 0003`): the nodes whose
//     normalized name is the numbered name, plus the nodes of the base name (`wei wang`) whose
//     display name folds to exactly the numbered name (the Spark run strips the number from
//     `normalizedName`, so both encodings are looked up);
//   - a bare name: the exact matches of the folded name, plus the exact matches of the probes
//     `<name> 0001` .. `<name> NNNN` (N = `resolver.homonym-probe-limit`).
// Choice rule (rulings-03 item 2, rulings-04 item 2):
//   - a numbered name or an ID resolves only when its candidate set has exactly one member;
//   - a bare name is AMBIGUOUS whenever any homonym probe finds a researcher, or any candidate's
//     display name carries a DBLP homonym number (DBLP numbers a name only when namesakes exist),
//     even when only one candidate was found; otherwise it resolves only when exactly one
//     researcher has the name. There is no margin rule: mention counts and coauthor context do not
//     say which person the user meant, and per-researcher ER confidence is unavailable.
// The probe bound and the candidate limit are stated in every identity disclosure and candidate
// list ([[ResolverDisclosures.bound]]): a namesake numbered beyond the probe bound, or beyond the
// candidate limit, is not seen. Evidence per candidate: ID and namespace, the matched normalized
// name, the mention count, the top direct coauthors in the plan's window, and the ER decisions
// that name the ID, where any exist. No affiliation data exists in the run.
// ---------------------------------------------------------------------------------------------

object ResolverDisclosures:
  val NoErConfidence: String =
    "Per-researcher entity-resolution match confidence is not available in this run; identity " +
      "rests on an exact normalized-name match, the identifier namespace, mention counts, and " +
      "coauthor context."

  val NoAffiliations: String =
    "No affiliation or institution data exists in this run, so affiliations were not used to " +
      "disambiguate."

  // The search bound of every name lookup, stated in disclosures and candidate lists.
  def bound(s: ResolverSettings): String =
    val last = f"${s.homonymProbeLimit}%04d"
    s"Name lookups probe the DBLP homonym numbers 0001 to $last and return at most " +
      s"${s.maxCandidates} candidates; a namesake numbered beyond $last or beyond that limit " +
      "would not be seen, so a candidate list may be incomplete."

final class ResearcherResolver(reads: RuntimeReads, cfg: ResolverSettings):
  private type Found = Vector[(ResearcherNode, String)]

  private val IdLike = "^(orcid:|openalex:A|sc:r:v)".r

  private val Numbered = "^(.*\\S) ([0-9]{4})$".r

  private val noCandidates: Read[Vector[Candidate]] = Right(Vector.empty)

  val ProbeHit: String = "homonym-probe"

  def namespaceOf(id: String): String =
    if id.startsWith("orcid:") then "orcid"
    else if id.startsWith("openalex:") then "openalex"
    else "scholarchain"

  private def candidate(n: ResearcherNode, how: String, w: YearWindow): Read[Candidate] =
    for
      links <- reads.directCoauthors(n.researcherId, w, cfg.coauthorContext)
      ds    <- reads.decisionsFor(n.researcherId, cfg.decisionLimit)
    yield
      val ns      = namespaceOf(n.researcherId)
      val sources = if ns == "scholarchain" then Vector.empty else Vector(n.researcherId)
      val context = links.map(l => l.link.researcherId -> l.link.name.getOrElse(""))
      val name    = n.name.getOrElse(n.researcherId)
      Candidate(
        n.researcherId,
        name,
        n.normalizedName,
        n.mentionCount,
        ns,
        sources,
        how,
        context,
        ds
      )

  private def add(v: Vector[Candidate], x: (ResearcherNode, String), w: YearWindow) =
    candidate(x._1, x._2, w).map(v :+ _)

  // The numbered probes of a bare folded name: `<name> 0001` .. `<name> NNNN`.
  def probes(folded: String): Vector[String] =
    (1 to cfg.homonymProbeLimit).toVector.map(i => f"$folded $i%04d")

  private def numbered(n: ResearcherNode): Boolean =
    n.name.exists(x => NameFold.homonymNumber(NameFold.fold(x)).isDefined)

  private def byName(keep: ResearcherNode => Boolean)(found: Found, n: String): Read[Found] =
    if found.size >= cfg.maxCandidates then Right(found)
    else
      reads.researchersByName(n, cfg.maxCandidates).map { ns =>
        val seen  = found.map(_._1.researcherId).toSet
        val fresh = ns.filter(keep).filterNot(x => seen.contains(x.researcherId))
        found ++ fresh.map(_ -> s"${GraphTemplates.ResearchersByName}:$n")
      }

  private def lookup(ns: Vector[String], keep: ResearcherNode => Boolean, from: Found = Vector()) =
    val start: Read[Found] = Right(from)
    ns.foldLeft(start)((acc, n) => acc.flatMap(byName(keep)(_, n)))

  private def isId(name: String): Boolean =
    IdLike.findPrefixOf(name).isDefined && ResearcherId.validate(name).isRight

  // The candidate nodes of a name, with how each matched; at most `max-candidates`.
  def candidates(name: String): Read[Found] =
    val trimmed = name.trim
    val folded  = NameFold.fold(trimmed)
    if isId(trimmed) then
      reads.researcher(trimmed).map(_.toVector.map(_ -> GraphTemplates.ResearcherById))
    else if folded.isEmpty then Right(Vector.empty)
    else
      folded match
        case Numbered(base, _) =>
          val exact = (n: ResearcherNode) => n.name.exists(x => NameFold.fold(x) == folded)
          lookup(Vector(folded, base), exact).map(_.take(cfg.maxCandidates))
        case _ =>
          for
            plain <- lookup(Vector(folded), _ => true)
            hits  <- lookup(probes(folded), _ => true, plain)
          yield
            val probed = hits.drop(plain.size).map((n, how) => (n, s"$ProbeHit:$how"))
            (plain ++ probed).take(cfg.maxCandidates)

  // A bare name is ambiguous on any probe hit or any DBLP-numbered candidate (see the header).
  private def bareAmbiguous(name: String, found: Found): Boolean =
    val folded = NameFold.fold(name.trim)
    val bare   = !isId(name.trim) && NameFold.homonymNumber(folded).isEmpty
    bare && found.exists((n, how) => how.startsWith(ProbeHit) || numbered(n))

  private def ambiguous(name: String, found: Found, w: YearWindow, why: String) =
    val all = found.foldLeft(noCandidates)((acc, x) => acc.flatMap(add(_, x, w)))
    all.map { cs =>
      val ordered = cs.sortBy(c => (-c.mentions, c.researcherId))
      Resolution.Ambiguous(name, ordered, why)
    }

  // The audit rule of an outcome (short; the full bound text is in the disclosures).
  private def probed: String = f"probes 0001-${cfg.homonymProbeLimit}%04d"

  def resolve(name: String, w: YearWindow): Read[Resolution] =
    candidates(name).flatMap { found =>
      if found.isEmpty then Right(Resolution.NotFound(name))
      else if bareAmbiguous(name, found) then
        val why = s"${found.size} candidate(s); a DBLP homonym-numbered researcher exists; $probed"
        ambiguous(name, found, w, why)
      else if found.size == 1 then
        val (n, how) = found.head
        candidate(n, how, w).map(c => Resolution.Resolved(name, c, "single-candidate"))
      else ambiguous(name, found, w, s"${found.size} candidates; no deciding rule; $probed")
    }
