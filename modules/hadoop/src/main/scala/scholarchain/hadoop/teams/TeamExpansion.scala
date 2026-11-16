package scholarchain.hadoop.teams

import scholarchain.core.*
import scholarchain.hadoop.*

/**
 * Publication-team extraction and pair expansion (J06) as pure functions.
 *
 * Every work yields one [[MentionTeam]] with its mentions in author-position order, one
 * [[AuthorPaperRecord]] per mention, and, for a team of `n >= 2`, all `n * (n - 1) / 2` unordered
 * [[MentionPairCandidate]]s. No team size suppresses or truncates expansion (rulings-01 item 4):
 * `hadoop.teams.oversize-team-threshold` only decides which teams are counted and reported as
 * oversize. Every pair keeps the work ID, year, both author positions, the team size, and the
 * work's source provenance.
 */
object TeamExpansion:

  private def prov(w: WorkRecord, schema: String, settings: TaskSettings): Provenance =
    w.provenance.copy(
      contentHash = None,
      schemaVersion = schema,
      policyVersion = Some(settings.policyVersion)
    )

  def team(w: WorkRecord, settings: TaskSettings): MentionTeam =
    val n = w.authors.size
    MentionTeam(
      RecordKind.MentionTeam.current,
      w.workId,
      w.year,
      w.authors.map(_.mentionId),
      n,
      MentionTeam.pairCount(n),
      if n >= 2 then PairExpansion.Full else PairExpansion.NotApplicable,
      prov(w, RecordKind.MentionTeam.current, settings)
    )

  def authorPapers(w: WorkRecord, settings: TaskSettings): Vector[AuthorPaperRecord] =
    val n = w.authors.size
    w.authors.map { m =>
      AuthorPaperRecord(
        RecordKind.AuthorPaper.current,
        m.mentionId,
        w.workId,
        m.position,
        n,
        w.year,
        prov(w, RecordKind.AuthorPaper.current, settings)
      )
    }

  /** All `n * (n - 1) / 2` pairs, lazily, in (i, j) position order with `i < j`. */
  def pairs(w: WorkRecord, settings: TaskSettings): Iterator[MentionPairCandidate] =
    val ms = w.authors
    val n  = ms.size
    val p  = prov(w, RecordKind.MentionPairCandidate.current, settings)
    for
      i <- (0 until n).iterator
      j <- (i + 1 until n).iterator
    yield
      val (a, b) = (ms(i), ms(j))
      val (x, y) = if a.mentionId.compareTo(b.mentionId) < 0 then (a, b) else (b, a)
      MentionPairCandidate(
        RecordKind.MentionPairCandidate.current,
        x.mentionId,
        y.mentionId,
        x.position,
        y.position,
        w.workId,
        w.year,
        n,
        p
      )

  def isOversize(teamSize: Int, settings: TaskSettings): Boolean =
    teamSize > settings.hadoop.teams.oversizeTeamThreshold

  def oversizeReport(w: WorkRecord, emitted: Long, settings: TaskSettings): OversizeTeamReport =
    OversizeTeamReport(
      InternalSchemas.OversizeTeam,
      w.workId,
      w.source,
      w.sourceRecordId,
      w.authors.size,
      MentionTeam.pairCount(w.authors.size),
      emitted,
      settings.hadoop.teams.oversizeTeamThreshold
    )

  def pairKey(p: MentionPairCandidate): String = s"P\t${p.mentionA}\t${p.mentionB}"
  def teamKey(t: MentionTeam): String          =
    s"T\t${t.workId}\t${t.provenance.sourceDataset.wire}\t${t.provenance.sourceRecordId}"
  def authorPaperKey(a: AuthorPaperRecord): String = s"A\t${a.mentionId}\t${a.workId}"
