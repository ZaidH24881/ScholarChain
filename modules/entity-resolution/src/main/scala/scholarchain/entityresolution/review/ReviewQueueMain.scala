package scholarchain.entityresolution.review

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*
import scholarchain.core.*
import scholarchain.core.config.{ConfigLoader, EntityResolutionConfig}
import scholarchain.entityresolution.policy.{
  DecisionContext,
  MatchPolicy,
  PolicyDecision,
  ScoringPolicy,
  SupplementaryFeatures
}

/**
 * Read-only access to one local Hadoop run's J07 export, through the `core` record contracts.
 * Nothing under the run root is ever written.
 */
final class ExportReader(runRoot: Path):
  val exportDir: Path = runRoot.resolve("j07-export")

  private def parts(dir: Path): Vector[Path] =
    if !Files.isDirectory(dir) then Vector.empty
    else
      val s = Files.list(dir)
      try
        s.iterator()
          .asScala
          .filter(p => p.getFileName.toString.startsWith("part-") && Files.isRegularFile(p))
          .toVector
          .sortBy(_.getFileName.toString)
      finally s.close()

  private def sourceDirs(kind: String): Vector[Path] =
    val dir = exportDir.resolve(kind)
    if !Files.isDirectory(dir) then Vector.empty
    else
      val s = Files.list(dir)
      try s.iterator().asScala.filter(Files.isDirectory(_)).toVector.sortBy(_.getFileName.toString)
      finally s.close()

  /** Visit every JSON line of the part files of `dirs`, decoded as `A`, in a fixed order. */
  def foreach[A: upickle.default.Reader](dirs: Vector[Path])(f: A => Unit): Either[String, Long] =
    val it                  = dirs.iterator.flatMap(parts)
    var n                   = 0L
    var err: Option[String] = None
    while err.isEmpty && it.hasNext do
      val p     = it.next()
      val lines = Files.lines(p, StandardCharsets.UTF_8)
      try
        val li = lines.iterator()
        while err.isEmpty && li.hasNext do
          val line = li.next()
          if line.trim.nonEmpty then
            Json.decode[A](line) match
              case Right(a) =>
                f(a)
                n += 1
              case Left(e) => err = Some(s"${p.getFileName}: $e")
      finally lines.close()
    err.toLeft(n)

  def workDirs: Vector[Path] = sourceDirs("works")

  def candidateDirs: Vector[Path] =
    Vector("entity_type=AUTHOR_MENTION", "entity_type=WORK")
      .map(exportDir.resolve("match-candidates").resolve(_))
      .filter(Files.isDirectory(_))

/**
 * Generates the human review queue from a local Hadoop run (read-only). Usage:
 *
 * {{{
 *   entityResolution/runMain scholarchain.entityresolution.review.ReviewQueueMain \
 *     --run-root <run root> --out-dir <directory> [--compare-to <previous queue TSV>] \
 *     [--allow-overwrite-unlabelled]
 * }}}
 *
 * Writes the queue, its labelling copy, and its provenance to the output directory:
 *
 *   - `review-queue-v4.tsv`;
 *   - `review-queue-v4.labeling.tsv`;
 *   - `review-queue-v4.provenance.json`.
 *
 * With `--compare-to`, the provenance records the pair-ID diff against that queue (read only).
 *
 * The thresholds come from `ConfigLoader.loadEntityResolution`.
 *
 * Running it twice on the same input gives identical bytes.
 *
 * It refuses to write, and writes nothing (work order 24, finding 3):
 *
 *   - when the version is frozen ([[FrozenFile]] exists in the output directory), with any flags;
 *   - when any of the three output files exists, unless `--allow-overwrite-unlabelled` is given;
 *   - when an existing queue or labelling copy holds human labels or notes, with any flags.
 *
 * How the human freezes a version, after checking the `shasum -a 256` of the three files:
 *
 * create `review-queue-v4.frozen` next to them, for example holding that `shasum` output.
 *
 * Its content is not read. No tool writes or removes the marker.
 *
 * The superseded `review-queue-v1.*` to `review-queue-v3.*` files are never written.
 */
object ReviewQueueMain:
  val QueueFile: String      = "review-queue-v4.tsv"
  val LabelingFile: String   = "review-queue-v4.labeling.tsv"
  val ProvenanceFile: String = "review-queue-v4.provenance.json"

  /** Freeze marker of the queue version, created by the human next to the queue files. */
  val FrozenFile: String = "review-queue-v4.frozen"

  /** Flag that allows replacing existing unlabelled output files of an unfrozen version. */
  val AllowOverwriteFlag: String = "--allow-overwrite-unlabelled"

  /**
   * Decision time recorded on the provisional decisions: the queue version date, a constant, so the
   * output is reproducible (core never reads a clock, and neither does this generator).
   */
  val ProvisionalDecidedAt: String = "2026-11-16T00:00:00Z"

  final case class Args(
      runRoot: Path,
      outDir: Path,
      compareTo: Option[Path] = None,
      allowOverwriteUnlabelled: Boolean = false
  )

  def parseArgs(args: Seq[String]): Either[String, Args] =
    def value(flag: String): Either[String, String] =
      val i = args.indexOf(flag)
      if i < 0 || i + 1 >= args.size then Left(s"missing $flag <path>") else Right(args(i + 1))
    val compare =
      if args.contains("--compare-to") then value("--compare-to").map(p => Some(Paths.get(p)))
      else Right(None)
    for
      root <- value("--run-root")
      out  <- value("--out-dir")
      cmp  <- compare
    yield Args(Paths.get(root), Paths.get(out), cmp, args.contains(AllowOverwriteFlag))

  /**
   * Differences from an earlier queue, by `pair_id`, read from the earlier queue's TSV text.
   *
   * Shared, added, and dropped pair IDs, and shared pair IDs whose stratum differs (moved).
   */
  final case class QueueDiff(
      previousFile: String,
      previousSha256: String,
      shared: Vector[String],
      added: Vector[(String, String)],
      dropped: Vector[(String, String)],
      moved: Vector[(String, String, String)]
  )

  def diff(
      previousName: String,
      previousText: String,
      selected: Vector[QueueEntry]
  ): Either[String, QueueDiff] =
    Tsv.parse(previousText, s"previous queue $previousName").flatMap { t =>
      val (pi, si) = (t.col("pair_id"), t.col("stratum"))
      if pi < 0 || si < 0 then Left(s"previous queue $previousName lacks pair_id or stratum")
      else
        val prev = t.rows.map(r => r(pi) -> r(si)).toMap
        val now  = selected.map(e => e.pairId -> e.stratum.code).toMap
        val ids  = (prev.keySet intersect now.keySet).toVector.sorted
        Right(
          QueueDiff(
            previousName,
            StableHash.contentHash(previousText),
            ids,
            (now.keySet -- prev.keySet).toVector.sorted.map(k => k -> now(k)),
            (prev.keySet -- now.keySet).toVector.sorted.map(k => k -> prev(k)),
            ids.filter(k => prev(k) != now(k)).map(k => (k, prev(k), now(k)))
          )
        )
    }

  final case class MentionInfo(mention: AuthorMention, work: WorkRecord)

  final case class Inputs(
      mentions: Map[String, MentionInfo],
      works: Map[(SourceType, String), WorkRecord]
  )

  def loadInputs(reader: ExportReader): Either[String, Inputs] =
    val works    = Map.newBuilder[(SourceType, String), WorkRecord]
    val mentions = Map.newBuilder[String, MentionInfo]
    reader
      .foreach[WorkRecord](reader.workDirs) { w =>
        works += ((w.source, w.workId) -> w)
        w.authors.foreach(m => mentions += (m.mentionId -> MentionInfo(m, w)))
      }
      .map(_ => Inputs(mentions.result(), works.result()))

  def supplementary(c: MatchCandidate, in: Inputs): Map[String, Double] =
    c.entityType match
      case MatchEntityType.AuthorMention =>
        (in.mentions.get(c.leftId), in.mentions.get(c.rightId)) match
          case (Some(a), Some(b)) =>
            SupplementaryFeatures.mentions(
              a.mention,
              Some(a.work.authors.size),
              b.mention,
              Some(b.work.authors.size),
              None
            )
          case _ => Map.empty
      case MatchEntityType.Work =>
        // Both records read: the generic-title and source-key indicators (`sfx-v4`, ruling 1).
        (in.works.get((c.leftSource, c.leftId)), in.works.get((c.rightSource, c.rightId))) match
          case (Some(a), Some(b)) => SupplementaryFeatures.workRecords(a, b, None)
          case _                  => SupplementaryFeatures.works(c.leftSource, c.rightSource, None)

  def evidence(c: MatchCandidate, in: Inputs): Either[String, (SideEvidence, SideEvidence)] =
    c.entityType match
      case MatchEntityType.AuthorMention =>
        for
          a <- in.mentions.get(c.leftId).toRight(s"mention ${c.leftId} is not in the export")
          b <- in.mentions.get(c.rightId).toRight(s"mention ${c.rightId} is not in the export")
        yield (
          SideEvidence.ofMention(a.mention, Some(a.work)),
          SideEvidence.ofMention(b.mention, Some(b.work))
        )
      case MatchEntityType.Work =>
        for
          a <- in.works
            .get((c.leftSource, c.leftId))
            .toRight(s"work ${c.leftId} is not in the export")
          b <- in.works
            .get((c.rightSource, c.rightId))
            .toRight(s"work ${c.rightId} is not in the export")
        yield (SideEvidence.ofWork(a), SideEvidence.ofWork(b))

  /** Identity of the input run, read from its `_run-manifest.json` (never its absolute path). */
  final case class RunIdentity(
      runId: String,
      manifestRunId: String,
      runLabel: String,
      datasetSnapshot: String,
      recordPolicyVersion: String,
      manifestSha256: String
  )

  def runIdentity(runRoot: Path): Either[String, RunIdentity] =
    val file = runRoot.resolve("_run-manifest.json")
    if !Files.isRegularFile(file) then Left(s"no _run-manifest.json in the run root")
    else
      val bytes = Files.readAllBytes(file)
      try
        val js                   = ujson.read(bytes)
        def s(k: String): String = js.obj.get(k).collect { case ujson.Str(v) => v }.getOrElse("")
        val id                   = RunIdentity(
          s("runId"),
          s("manifestRunId"),
          s("runLabel"),
          s("datasetSnapshot"),
          s("hadoop.record-policy-version"),
          StableHash.contentHash(bytes)
        )
        RunId.validate(id.runId).map(_ => id)
      catch case scala.util.control.NonFatal(e) => Left(s"unreadable run manifest: ${e.getMessage}")

  /** Run ID of this queue generation, derived from its inputs and parameters (no clock). */
  def decisionRunId(id: RunIdentity, cfg: EntityResolutionConfig): String =
    RunId.derive(
      RunManifest(
        RecordKind.RunManifest.current,
        "scholarchain-er-review-queue",
        ReviewQueue.Version,
        1,
        Vector(s"run:${id.runId}", s"run-manifest:${id.manifestSha256}"),
        Map(
          "er.policy-version"     -> cfg.policyVersion,
          "er.accept-threshold"   -> cfg.acceptThreshold.toString,
          "er.reject-threshold"   -> cfg.rejectThreshold.toString,
          "er.llm-band-min"       -> cfg.llmBandMin.toString,
          "er.llm-band-max"       -> cfg.llmBandMax.toString,
          "er.split-rule"         -> SplitRule.Version,
          "er.supplementary"      -> SupplementaryFeatures.Version,
          "er.review-sample-seed" -> ReviewQueue.SamplingSeed
        ),
        ReviewQueue.SamplingSeed
      )
    )

  final case class Generated(
      tsv: String,
      labelingTsv: String,
      provenance: String,
      selection: QueueSelection,
      splitCounts: Map[(Stratum, Split), Int],
      rows: Int,
      diff: Option[QueueDiff] = None
  )

  /** The diff against `previous`, an earlier queue's file name and TSV text, if one is given. */
  def diffOf(
      previous: Option[(String, String)],
      selected: Vector[QueueEntry]
  ): Either[String, Option[QueueDiff]] =
    previous match
      case Some((name, text)) => diff(name, text, selected).map(Some(_))
      case None               => Right(None)

  /**
   * Generate the queue text, its labelling copy, and its provenance.
   *
   * Pure apart from reading the run root; `previous` is passed to [[diffOf]].
   */
  def generate(
      runRoot: Path,
      cfg: EntityResolutionConfig,
      previous: Option[(String, String)] = None
  ): Either[String, Generated] =
    val reader = ExportReader(runRoot)
    for
      _        <- MatchPolicy.checkConfig(cfg)
      identity <- runIdentity(runRoot)
      inputs   <- loadInputs(reader)
      ctx = DecisionContext(decisionRunId(identity, cfg), ProvisionalDecidedAt)
      pass <- passOne(reader, inputs, cfg, ctx)
      collisions = ReviewQueue.collisionKeys(pass.pairsPerKey)
      selection  = ReviewQueue.select(entries(pass.pending, collisions))
      rows <- passTwo(reader, inputs, cfg, ctx, selection)
      d    <- diffOf(previous, selection.selected)
    yield
      val tsv         = ReviewQueue.render(rows.map(_._2))
      val labeling    = ReviewQueue.renderLabeling(rows.map(_._2))
      val splitCounts = selection.selected
        .groupBy(e => (e.stratum, SplitRule.assign(e.pairId)))
        .view
        .mapValues(_.size)
        .toMap
      val prov =
        provenanceJson(
          identity,
          cfg,
          ctx,
          pass,
          collisions,
          selection,
          splitCounts,
          tsv,
          labeling,
          d
        )
      Generated(tsv, labeling, prov, selection, splitCounts, rows.size, d)

  /** A decided candidate, reduced to what stratification needs (no features, no evidence). */
  final case class Pending(
      candidateId: String,
      pairId: String,
      sfiKeys: Vector[String],
      summary: DecisionSummary
  )

  final case class PassOne(
      pending: Vector[Pending],
      pairsPerKey: Map[String, Long],
      read: Map[String, Long]
  )

  def entries(pending: Vector[Pending], collisions: Vector[String]): Vector[QueueEntry] =
    val keys = collisions.toSet
    pending.map { p =>
      val stratum = ReviewQueue.stratumOf(p.summary, p.sfiKeys.exists(keys.contains))
      QueueEntry(p.candidateId, p.pairId, stratum, ReviewQueue.sampleKey(p.pairId))
    }

  private def passOne(
      reader: ExportReader,
      inputs: Inputs,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext
  ): Either[String, PassOne] =
    // Local, single-threaded accumulators of one pass; never shared.
    val pending             = Vector.newBuilder[Pending]
    val counts              = scala.collection.mutable.HashMap.empty[String, Long]
    val read                = scala.collection.mutable.HashMap.empty[String, Long]
    var err: Option[String] = None
    val visited             = reader.foreach[MatchCandidate](reader.candidateDirs) { c =>
      if err.isEmpty then
        read.update(c.entityType.wire, read.getOrElse(c.entityType.wire, 0L) + 1L)
        MatchPolicy.decide(c, supplementary(c, inputs), cfg, ctx) match
          case Left(e)  => err = Some(e)
          case Right(d) =>
            val sfi = c.blockKeys.filter(_.startsWith(ReviewQueue.CollisionFamily))
            sfi.foreach(k => counts.update(k, counts.getOrElse(k, 0L) + 1L))
            pending += Pending(
              c.candidateId,
              SplitRule.pairId(c.entityType, c.leftId, c.rightId),
              sfi,
              DecisionSummary.of(d)
            )
    }
    for
      _ <- visited
      _ <- err.toLeft(())
    yield PassOne(pending.result(), counts.toMap, read.toMap)

  private def passTwo(
      reader: ExportReader,
      inputs: Inputs,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext,
      selection: QueueSelection
  ): Either[String, Vector[((Int, String), Vector[String])]] =
    val wanted              = selection.selected.map(e => e.candidateId -> e).toMap
    val rows                = Vector.newBuilder[((Int, String), Vector[String])]
    var err: Option[String] = None
    val visited             = reader.foreach[MatchCandidate](reader.candidateDirs) { c =>
      if err.isEmpty then
        wanted.get(c.candidateId).foreach { e =>
          val built = for
            d     <- MatchPolicy.decide(c, supplementary(c, inputs), cfg, ctx)
            sides <- evidence(c, inputs)
          yield ReviewQueue.row(
            d,
            e.pairId,
            SplitRule.assign(e.pairId),
            e.stratum,
            sides._1,
            sides._2
          )
          built match
            case Left(x)  => err = Some(x)
            case Right(r) => rows += ((e.stratum.ordinal, e.sampleKey) -> r)
        }
    }
    for
      _ <- visited
      _ <- err.toLeft(())
      out = rows.result().sortBy(_._1)
      _ <-
        if out.size == wanted.size then Right(())
        else Left(s"selected ${wanted.size} candidates but found ${out.size} on the second pass")
    yield out

  private def provenanceJson(
      id: RunIdentity,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext,
      pass: PassOne,
      collisions: Vector[String],
      selection: QueueSelection,
      splitCounts: Map[(Stratum, Split), Int],
      tsv: String,
      labeling: String,
      diff: Option[QueueDiff]
  ): String =
    def num(n: Long): ujson.Value = ujson.Num(n.toDouble)
    val strata                    = ujson.Arr.from(Stratum.values.toVector.map { s =>
      val w = ReviewQueue.weight(selection, s).fold(ujson.Null: ujson.Value)(ujson.Num(_))
      ujson.Obj(
        "stratum"      -> s.code,
        "entityType"   -> s.entityType.wire,
        "definition"   -> s.definition,
        "supplemental" -> ujson.Bool(s.supplemental),
        "quota"        -> num(s.quota),
        "available"    -> num(selection.available(s)),
        "selected"     -> num(selection.taken(s)),
        "backfill"     -> num(selection.backfill.getOrElse(s, 0)),
        "weight"       -> w,
        "calibration"  -> num(splitCounts.getOrElse((s, Split.Calibration), 0)),
        "test"         -> num(splitCounts.getOrElse((s, Split.Test), 0))
      )
    })

    val emptyStrata = Stratum.values.toVector.filter(selection.available(_) == 0)
    val empty       = ujson.Arr.from(emptyStrata.map(emptyJson))
    val crossCounts = pass.pending.flatMap(p => crossKey(p.summary)).groupBy(identity).toSeq
    val cross       = ujson.Obj.from(crossCounts.sortBy(_._1).map((k, v) => k -> num(v.size)))
    val compared    = diff.fold(ujson.Null: ujson.Value)(diffJson)
    val precedence  = ujson.Arr.from(ReviewQueue.Precedence.map(ujson.Str(_)))

    val obj = ujson.Obj(
      "queueVersion"         -> ReviewQueue.Version,
      "queueFile"            -> QueueFile,
      "queueSha256"          -> StableHash.contentHash(tsv),
      "labelingFile"         -> LabelingFile,
      "labelingSha256"       -> StableHash.contentHash(labeling),
      "labelingColumns"      -> ujson.Arr.from(ReviewQueue.LabelingColumns.map(ujson.Str(_))),
      "labelingOrder"        -> "ascending pair_id; the row order does not reveal the stratum",
      "rows"                 -> num(selection.selected.size),
      "generator"            -> "scholarchain.entityresolution.review.ReviewQueueMain",
      "decisionRunId"        -> ctx.runId,
      "provisionalDecidedAt" -> ctx.decidedAt,
      "samplingSeed"         -> ReviewQueue.SamplingSeed,
      "splitRuleVersion"     -> SplitRule.Version,
      "supersedes"           -> ReviewQueue.Supersedes,
      "lineage"              -> ujson.Arr.from(ReviewQueue.Lineage.map(ujson.Str(_))),
      "policyVersion"        -> cfg.policyVersion,
      "scoringPolicyVersion" -> ScoringPolicy.Version,
      "policyRuleChanges"    -> ujson.Arr(
        ujson.Obj(
          "ruling"       -> "rulings-08 item 3",
          "disagreement" -> "IDs of one kind differ on two records: REJECTED, <KIND>_DISAGREEMENT",
          "conflict"     -> "CONFLICT only when authoritative IDs contradict about one entity"
        ),
        ujson.Obj(
          "ruling"   -> "rulings-09 item 1",
          "sameWork" -> ("SAME_WORK_DISTINCT_POSITIONS only for one source dataset with known, " +
            "different author positions; absent position or dataset is no evidence")
        ),
        ujson.Obj(
          "ruling"        -> "rulings-09 item 2",
          "policyVersion" -> "er-v2 matched core then; interim revision er-v1-rules-2 retired"
        ),
        ujson.Obj(
          "ruling"  -> "rulings-22 item 1",
          "homonym" -> ("er-v3 is homonym-free: DBLP_HOMONYM_DISTINCT and DBLP_PERSON_KEY_EQUAL " +
            "removed; name.homonym_* features neither read nor scored; frozen queue v4 was " +
            "generated under er-v2")
        ),
        ujson.Obj(
          "ruling"       -> "Phase 11 human ruling 1 (er-v4)",
          "genericTitle" -> ("generic titles (gtl-v1) never merge on title evidence: only DOI " +
            "equality or venue + year + source-key agreement; otherwise GENERIC_TITLE_NO_MERGE")
        ),
        ujson.Obj(
          "ruling"   -> "Phase 11 human ruling 2 (er-v4)",
          "coauthor" -> ("a surname|initial coauthor collision adds no score without an " +
            "independent signal: COAUTHOR_COLLISION_UNCORROBORATED")
        )
      ),
      "featureSets" -> ujson.Obj(
        "AUTHOR_MENTION" -> MatchPolicy.featureSetVersion(MatchEntityType.AuthorMention),
        "WORK"           -> MatchPolicy.featureSetVersion(MatchEntityType.Work),
        "supplementary"  -> SupplementaryFeatures.Version
      ),
      "thresholds" -> ujson.Obj(
        "source"              -> "ConfigLoader.loadEntityResolution (provisional, not tuned)",
        "acceptThreshold"     -> cfg.acceptThreshold,
        "rejectThreshold"     -> cfg.rejectThreshold,
        "llmBandMin"          -> cfg.llmBandMin,
        "llmBandMax"          -> cfg.llmBandMax,
        "effectiveLlmBandMax" -> cfg.effectiveLlmBandMax,
        "llmMaxCalls"         -> num(cfg.llmMaxCalls)
      ),
      "input" -> ujson.Obj(
        "runId"               -> id.runId,
        "manifestRunId"       -> id.manifestRunId,
        "runLabel"            -> id.runLabel,
        "datasetSnapshot"     -> id.datasetSnapshot,
        "recordPolicyVersion" -> id.recordPolicyVersion,
        "runManifestSha256"   -> id.manifestSha256
      ),
      "candidatesRead"  -> ujson.Obj.from(pass.read.toSeq.sortBy(_._1).map((k, v) => k -> num(v))),
      "collisionBlocks" -> ujson.Arr.from(
        collisions.map(k =>
          ujson.Obj("blockKey" -> k, "candidatePairs" -> num(pass.pairsPerKey.getOrElse(k, 0L)))
        )
      ),
      "decisionsByOutcomeAndPath" -> ujson.Obj.from(
        pass.pending
          .groupBy(p =>
            s"${p.summary.entityType.wire}/${p.summary.path.wire}/${p.summary.outcome.wire}"
          )
          .toSeq
          .sortBy(_._1)
          .map((k, v) => k -> num(v.size))
      ),
      "queueDesignChanges"   -> ujson.Arr(designChanges),
      "stratumPrecedence"    -> precedence,
      "split"                -> SplitNote,
      "backfill"             -> backfillJson(selection),
      "weights"              -> WeightsNote,
      "emptyStrata"          -> empty,
      "crossSourceDecisions" -> cross,
      "comparedTo"           -> compared,
      "strata"               -> strata,
      "labels"               -> LabelsNote
    )
    ujson.write(obj, indent = 2) + "\n"

  val SplitNote: String =
    "er-split-v1 is a hash of pair_id, not stratified: per-stratum split counts differ"

  val WeightsNote: String =
    "sampling weight of a row = available / selected of its stratum; null when none selected"

  val LabelsNote: String =
    "none: every label and notes cell is empty; labels are written by humans only"

  val BackfillRule: String = Vector(
    "When the quota rows of the non-supplemental strata total below minRows,",
    "the strata in order give further rows in sample-key order",
    "until those strata reach target rows or are exhausted.",
    "Supplemental strata are never backfilled."
  ).mkString(" ")

  private def designChanges: ujson.Value = ujson.Obj(
    "ruling"   -> "rulings-10 item 1",
    "strata"   -> "added R_SAME_WORK_DISTINCT_POSITIONS and R_CROSS_SOURCE_* (supplemental)",
    "kept"     -> "seed, sample domain, pair IDs, er-split-v1, v3 strata, quotas, backfill",
    "labeling" -> "labelling copy without decision or sampling columns, ordered by pair_id"
  )

  private def backfillJson(selection: QueueSelection): ujson.Value =
    val added  = selection.backfill
    val filled = Stratum.values.toVector.filter(s => added.getOrElse(s, 0) > 0)
    val order  = ReviewQueue.BackfillOrder.map(s => ujson.Str(s.code))
    ujson.Obj(
      "rule"      -> BackfillRule,
      "minRows"   -> ujson.Num(ReviewQueue.MinRows),
      "target"    -> ujson.Num(ReviewQueue.BackfillTarget),
      "order"     -> ujson.Arr.from(order),
      "rowsAdded" -> ujson.Num(added.values.sum),
      "byStratum" -> ujson.Obj.from(filled.map(s => s.code -> ujson.Num(added(s))))
    )

  private def emptyJson(s: Stratum): ujson.Value =
    val reason = s"no candidate of the input run is in this stratum: ${s.definition}"
    ujson.Obj("stratum" -> s.code, "reason" -> reason)

  /** Key of a cross-source researcher decision: sources, path, outcome, and band. */
  private def crossKey(s: DecisionSummary): Option[String] =
    val srcs       = Vector(s.leftSource.wire, s.rightSource.wire).sorted.mkString("-")
    val key        = s"$srcs/${s.path.wire}/${s.outcome.wire}/${s.band}"
    val researcher = s.entityType == MatchEntityType.AuthorMention
    Option.when(researcher && ReviewQueue.crossSource(s))(key)

  private def diffJson(d: QueueDiff): ujson.Value =
    def pairs(v: Vector[(String, String)]): ujson.Value =
      ujson.Arr.from(v.map((p, s) => ujson.Obj("pairId" -> p, "stratum" -> s)))

    val moved = d.moved.map((p, a, b) => ujson.Obj("pairId" -> p, "from" -> a, "to" -> b))
    ujson.Obj(
      "previousFile"   -> d.previousFile,
      "previousSha256" -> d.previousSha256,
      "sharedPairIds"  -> ujson.Num(d.shared.size),
      "added"          -> pairs(d.added),
      "dropped"        -> pairs(d.dropped),
      "moved"          -> ujson.Arr.from(moved)
    )

  private def readText(p: Path): String = Files.readString(p, StandardCharsets.UTF_8)

  private def readPrevious(p: Option[Path]): Either[String, Option[(String, String)]] =
    p match
      case None    => Right(None)
      case Some(f) =>
        if Files.isRegularFile(f) then Right(Some(f.getFileName.toString -> readText(f)))
        else Left(s"--compare-to ${f.getFileName} does not exist")

  private def noLabels(f: Path): Either[String, Unit] =
    if Files.exists(f) then ReviewQueue.checkNoLabels(readText(f)) else Right(())

  /** The three output files of the queue version in `outDir`. */
  def outputFiles(outDir: Path): Vector[Path] =
    Vector(QueueFile, LabelingFile, ProvenanceFile).map(outDir.resolve)

  /**
   * Whether the queue version may be written to `outDir`; see the refusals in the object doc.
   *
   * The frozen marker wins over the flag.
   */
  def checkWritable(outDir: Path, allowOverwriteUnlabelled: Boolean): Either[String, Unit] =
    val existing = outputFiles(outDir).filter(Files.exists(_)).map(_.getFileName.toString)
    if Files.exists(outDir.resolve(FrozenFile)) then
      Left(s"${ReviewQueue.Version} is frozen ($FrozenFile exists); refusing to write it")
    else if existing.nonEmpty && !allowOverwriteUnlabelled then
      Left(
        s"${existing.mkString(", ")} already exist; refusing to overwrite them " +
          s"without $AllowOverwriteFlag"
      )
    else
      for
        _ <- noLabels(outDir.resolve(QueueFile))
        _ <- noLabels(outDir.resolve(LabelingFile))
      yield ()

  /** Write the generated files to `outDir` after [[checkWritable]]; nothing on `Left`. */
  def writeOutputs(
      outDir: Path,
      g: Generated,
      allowOverwriteUnlabelled: Boolean
  ): Either[String, Unit] =
    checkWritable(outDir, allowOverwriteUnlabelled).map { _ =>
      Files.createDirectories(outDir)
      Files.write(outDir.resolve(QueueFile), g.tsv.getBytes(StandardCharsets.UTF_8))
      Files.write(outDir.resolve(LabelingFile), g.labelingTsv.getBytes(StandardCharsets.UTF_8))
      Files.write(outDir.resolve(ProvenanceFile), g.provenance.getBytes(StandardCharsets.UTF_8))
      ()
    }

  def main(args: Array[String]): Unit =
    val result = for
      a   <- parseArgs(args.toSeq)
      _   <- checkWritable(a.outDir, a.allowOverwriteUnlabelled)
      cfg <- ConfigLoader
        .loadEntityResolution(sys.env)
        .left
        .map(_.map(e => s"${e.path}: ${e.message}").mkString("; "))
      previous <- readPrevious(a.compareTo)
      g        <- generate(a.runRoot, cfg, previous)
      _        <- writeOutputs(a.outDir, g, a.allowOverwriteUnlabelled)
    yield g
    result match
      case Left(e) =>
        System.err.println(s"review queue generation failed: $e")
        sys.exit(1)
      case Right(g) =>
        println(s"REVIEW_QUEUE rows=${g.rows} sha256=${StableHash.contentHash(g.tsv)}")
        println(
          s"LABELING_COPY rows=${g.labelingTsv.count(_ == '\n') - 1} " +
            s"sha256=${StableHash.contentHash(g.labelingTsv)}"
        )
        println(s"BACKFILL rows=${g.selection.backfill.values.sum}")
        g.diff.foreach { d =>
          println(
            s"DIFF previous=${d.previousFile} shared=${d.shared.size} added=${d.added.size} " +
              s"dropped=${d.dropped.size} moved=${d.moved.size}"
          )
          d.added.foreach((p, s) => println(s"ADDED $p $s"))
          d.dropped.foreach((p, s) => println(s"DROPPED $p $s"))
          d.moved.foreach((p, a, b) => println(s"MOVED $p $a -> $b"))
        }
        Stratum.values.foreach { s =>
          println(
            s"STRATUM ${s.code} available=${g.selection.available(s)} selected=${g.selection.taken(s)} " +
              s"calibration=${g.splitCounts.getOrElse((s, Split.Calibration), 0)} " +
              s"test=${g.splitCounts.getOrElse((s, Split.Test), 0)}"
          )
        }
