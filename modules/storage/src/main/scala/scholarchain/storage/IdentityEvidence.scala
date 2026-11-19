package scholarchain.storage

import scholarchain.core.*

// ---------------------------------------------------------------------------------------------
// Identity-resolution evidence (Phase 9, work order 03, gap G1). The entity-resolution decisions
// the Spark run consumed are loaded into the `EntityLinkCache`; these reads return them with their
// source identifiers, outcome, confidence, policy version, and provenance. Nothing here decides or
// re-scores a match: every value is copied from a `MatchDecision` or a `CanonicalResearcher`.
// ---------------------------------------------------------------------------------------------

/**
 * Bounds of the identity reads; values come from configuration ([[IdentitySettings.ConfigKeys]]).
 *
 * @param maxMentionsPerResearcher
 *   member mentions of one researcher examined by [[IdentityReads.forResearcher]] (two queries
 *   each); a researcher with more is answered with `complete = false`
 * @param maxDecisionsPerCall
 *   upper bound on the decisions one identity read returns
 */
final case class IdentitySettings(maxMentionsPerResearcher: Int, maxDecisionsPerCall: Int)

object IdentitySettings:
  /** Proposed configuration keys, in field order (domain-engineer adds them to core). */
  val ConfigKeys: Vector[(String, String)] = Vector(
    "maxMentionsPerResearcher" -> "identity.max-mentions-per-researcher",
    "maxDecisionsPerCall"      -> "identity.max-decisions-per-call"
  )

  /** Contract sanity bound, so a typo cannot configure an unbounded fan-out. */
  val MaxLimit: Int = 1000

  def errors(s: IdentitySettings): Vector[String] =
    Vector(
      Option.when(s.maxMentionsPerResearcher < 1 || s.maxMentionsPerResearcher > MaxLimit)(
        s"identity.max-mentions-per-researcher must be in [1, $MaxLimit]"
      ),
      Option.when(s.maxDecisionsPerCall < 1 || s.maxDecisionsPerCall > MaxLimit)(
        s"identity.max-decisions-per-call must be in [1, $MaxLimit]"
      )
    ).flatten

/**
 * The canonical researchers of a run: researcher ID to its member mentions, external identifiers,
 * and institutions (core `CanonicalResearcher`). The source is a Spark export; see
 * [[IdentityReads]] for what happens without one.
 */
trait CanonicalResearchers:
  def get(researcherId: String): Either[StorageError, Option[CanonicalResearcher]]

object CanonicalResearchers:
  private def check(r: CanonicalResearcher, runId: String): Either[StorageError, Unit] =
    Records.validated(r).flatMap { v =>
      val run = v.provenance.runId
      Either.cond(
        run == runId,
        (),
        StorageError.Invalid(s"canonical researcher ${v.researcherId} is of run $run, not $runId")
      )
    }

  /**
   * An in-memory source over `records` of run `runId`: each record must validate, name `runId` in
   * its provenance, and have a distinct researcher ID.
   */
  def of(
      records: Vector[CanonicalResearcher],
      runId: String
  ): Either[StorageError, CanonicalResearchers] =
    for
      _ <- records.foldLeft[Either[StorageError, Unit]](Right(()))((acc, r) =>
        acc.flatMap(_ => check(r, runId))
      )
      byId = records.groupBy(_.researcherId)
      _ <- Either.cond(
        byId.forall(_._2.size == 1),
        (),
        StorageError.Invalid("canonical researcher IDs repeat")
      )
    yield
      val m = byId.view.mapValues(_.head).toMap
      (id: String) => Right(m.get(id))

/**
 * Identity evidence of one canonical researcher: its source identifiers (the external IDs the run
 * resolved to it), its affiliations (institution IDs; empty means the run records none), and the
 * entity-resolution decisions its member mentions take part in, on either side, ordered by
 * `(sourceId, targetId)`. Each decision carries its outcome, confidence, policy version, rules,
 * reasons, and provenance. `complete` is false when the mention or decision bound stopped the read.
 */
final case class ResearcherIdentityEvidence(
    researcher: CanonicalResearcher,
    sourceIdentifiers: Vector[String],
    affiliations: Vector[String],
    decisions: Vector[MatchDecision],
    mentionsExamined: Int,
    complete: Boolean
)

/**
 * Reads of the entity-resolution decisions in the [[EntityLinkCache]] of one policy version.
 *
 *   - [[bySourceKey]]: the existing lookup by the decision's `sourceId` (a Query of the table).
 *   - [[byIdentifier]]: the decisions an identifier takes part in on either side (the table Query
 *     plus a Query of the `by-target` index).
 *   - [[forResearcher]]: the decisions of a canonical researcher's member mentions. The decisions
 *     are pairwise decisions between author mentions (`am:` IDs), so the read needs the run's
 *     mention membership ([[CanonicalResearchers]]); without a source it fails with
 *     [[StorageError.Unavailable]] rather than guess.
 */
final class IdentityReads(
    cache: EntityLinkCache,
    researchers: Option[CanonicalResearchers],
    val policyVersion: String,
    settings: IdentitySettings
):
  private def order(ds: Vector[MatchDecision]): Vector[MatchDecision] =
    ds.distinctBy(d => (d.sourceId, d.targetId)).sortBy(d => (d.sourceId, d.targetId))

  /** The live decisions whose `sourceId` is `key`, at most `limit`. */
  def bySourceKey(key: String, limit: Int): Either[StorageError, Vector[MatchDecision]] =
    Bounds
      .check("limit", limit, settings.maxDecisionsPerCall)
      .flatMap(n => cache.lookup(key, policyVersion, n))

  /** The live decisions with `id` as source or target, at most `limit`, in key order. */
  def byIdentifier(id: String, limit: Int): Either[StorageError, Vector[MatchDecision]] =
    for
      n   <- Bounds.check("limit", limit, settings.maxDecisionsPerCall)
      _   <- Option(id).filter(_.trim.nonEmpty).toRight(StorageError.Invalid("blank identifier"))
      out <- involving(id, n)
    yield out.take(n)

  /** At most `k` decisions from each side of `id` (more than `k` in total shows truncation). */
  private def involving(id: String, k: Int): Either[StorageError, Vector[MatchDecision]] =
    for
      src <- cache.lookup(id, policyVersion, k)
      tgt <- cache.lookupByTarget(id, policyVersion, k)
    yield order(src ++ tgt)

  /** Decisions of `mentions` in order until more than `n` are found, and the mentions read. */
  @scala.annotation.tailrec
  private def collect(
      mentions: List[String],
      n: Int,
      acc: Vector[MatchDecision],
      seen: Int
  ): Either[StorageError, (Vector[MatchDecision], Int)] =
    mentions match
      case m :: rest if acc.size <= n =>
        involving(m, n + 1) match
          case Left(e)   => Left(e)
          case Right(ds) => collect(rest, n, order(acc ++ ds), seen + 1)
      case _ => Right((acc, seen))

  /**
   * The identity evidence of canonical researcher `researcherId`, or `None` when the run has no
   * such researcher. At most `maxMentionsPerResearcher` member mentions (in ID order) are examined
   * and at most `limit` decisions returned.
   */
  def forResearcher(
      researcherId: String,
      limit: Int
  ): Either[StorageError, Option[ResearcherIdentityEvidence]] =
    for
      n   <- Bounds.check("limit", limit, settings.maxDecisionsPerCall)
      src <- researchers.toRight(
        StorageError.Unavailable(
          "canonical researcher membership",
          "the runtime has no CanonicalResearcher source for this run, so mention decisions " +
            "cannot be attributed to a researcher"
        )
      )
      found <- src.get(researcherId)
      out   <- found match
        case None    => Right(None)
        case Some(r) =>
          val mentions = r.memberMentionIds.distinct.sorted
          val examined = mentions.take(settings.maxMentionsPerResearcher)
          collect(examined.toList, n, Vector.empty, 0).map { (ds, seen) =>
            Some(
              ResearcherIdentityEvidence(
                r,
                r.externalIds,
                r.institutionIds,
                ds.take(n),
                seen,
                seen == mentions.size && ds.size <= n
              )
            )
          }
    yield out
