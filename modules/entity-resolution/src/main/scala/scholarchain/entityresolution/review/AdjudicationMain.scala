package scholarchain.entityresolution.review

import java.nio.file.Path
import scholarchain.core.*
import scholarchain.core.config.{ConfigLoader, EntityResolutionConfig}
import scholarchain.entityresolution.adjudication.*
import scholarchain.entityresolution.adjudication.AdjudicationRunner.{Eligible, Mode}
import scholarchain.entityresolution.policy.{DecisionContext, MatchPolicy, PolicyDecision}

/**
 * Entry point of LLM adjudication over one local Hadoop run's J07 export (read-only). Usage:
 *
 * {{{
 *   entityResolution/runMain scholarchain.entityresolution.review.AdjudicationMain \
 *     --run-root <run root> --dry-run [--cache <cache JSON>] [--queue <full review queue>]
 *
 *   entityResolution/runMain scholarchain.entityresolution.review.AdjudicationMain \
 *     --run-root <run root> --execute --out-dir <directory> [--cache <cache JSON>] \
 *     [--queue <full review queue>]
 * }}}
 *
 * `--queue` limits the run to the eligible pairs of one frozen full review queue, both splits.
 * [[QueueScope]] reads only its ID columns and refuses any file with human input in it; the plain
 * set of in-scope candidate IDs is all that reaches the adjudication code. Prompts are built from
 * the run root's records only.
 *
 * With `--execute`, [[AdjudicationRunner.checkEnvironment]] runs before the run root is read.
 *
 * It lives beside the export reader because adjudication code may not depend on this package.
 *
 * It uses only the export reader and the evidence builders; a test pins that.
 *
 * See [[AdjudicationRunner]] for the two modes.
 *
 * Provider, model, call limit, and cost keys come from `ConfigLoader.loadEntityResolution`.
 */
object AdjudicationMain:

  /** An evidence side of the adjudication request, bounded. */
  def side(id: String, e: SideEvidence): EvidenceSide =
    AdjudicationRequest.bounded(
      EvidenceSide(
        id,
        e.sourceDataset,
        e.sourceRecordId,
        e.name,
        e.title,
        e.year,
        e.venue,
        e.coauthors,
        e.identifiers,
        e.affiliations
      )
    )

  def request(
      d: PolicyDecision,
      l: SideEvidence,
      r: SideEvidence,
      cfg: EntityResolutionConfig
  ): AdjudicationRequest =
    AdjudicationRequest(
      d.candidate.candidateId,
      d.entityType,
      side(d.candidate.leftId, l),
      side(d.candidate.rightId, r),
      d.candidate.features,
      d.score.value,
      cfg.policyVersion
    )

  /** The request of an eligible decision; `None` for any other decision. */
  def requestOf(
      d: PolicyDecision,
      c: MatchCandidate,
      inputs: ReviewQueueMain.Inputs,
      cfg: EntityResolutionConfig
  ): Either[String, Option[AdjudicationRequest]] =
    if !Adjudication.eligible(d) then Right(None)
    else ReviewQueueMain.evidence(c, inputs).map(s => Some(request(d, s._1, s._2, cfg)))

  /** The eligible decisions of the run, with their requests. */
  def eligible(
      runRoot: Path,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext
  ): Either[String, Eligible] =
    val reader = ExportReader(runRoot)
    for
      _      <- MatchPolicy.checkConfig(cfg)
      inputs <- ReviewQueueMain.loadInputs(reader)
      found  <- scan(reader, inputs, cfg, ctx)
    yield found

  private def scan(
      reader: ExportReader,
      inputs: ReviewQueueMain.Inputs,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext
  ): Either[String, Eligible] =
    // Local, single-threaded accumulators of one pass; never shared.
    val ds                  = Vector.newBuilder[PolicyDecision]
    val rs                  = Map.newBuilder[String, AdjudicationRequest]
    var err: Option[String] = None
    val visited             = reader.foreach[MatchCandidate](reader.candidateDirs) { c =>
      if err.isEmpty then
        val supplementary = ReviewQueueMain.supplementary(c, inputs)
        val built         = for
          d <- MatchPolicy.decide(c, supplementary, cfg, ctx)
          r <- requestOf(d, c, inputs, cfg)
        yield (d, r)
        built match
          case Left(e)             => err = Some(e)
          case Right((d, Some(r))) =>
            ds += d
            rs += (c.candidateId -> r)
          case Right(_) => ()
    }
    for
      _ <- visited
      _ <- err.toLeft(())
    yield Eligible(ds.result(), rs.result())

  /** Run ID of an adjudication run, derived from its input and parameters. */
  def decisionRunId(id: ReviewQueueMain.RunIdentity, cfg: EntityResolutionConfig): String =
    RunId.derive(
      RunManifest(
        RecordKind.RunManifest.current,
        "scholarchain-er-adjudication",
        AdjudicationRunner.Version,
        1,
        Vector(s"run:${id.runId}", s"run-manifest:${id.manifestSha256}"),
        Map(
          "er.policy-version"        -> cfg.policyVersion,
          "er.llm-band-min"          -> cfg.llmBandMin.toString,
          "er.llm-band-max"          -> cfg.llmBandMax.toString,
          "er.llm-max-calls"         -> cfg.llmMaxCalls.toString,
          "er.adjudication-provider" -> cfg.adjudication.provider.wire,
          "er.adjudication-model-id" -> cfg.adjudicationModelId.getOrElse(""),
          "er.prompt-version"        -> AdjudicationPrompt.Version,
          "er.cost-model"            -> CostModel.Version
        ),
        AdjudicationRunner.Version
      )
    )

  /** `found` limited to the eligible pairs of `scope`, through a plain candidate-ID set. */
  def scoped(found: Eligible, scope: Option[QueueScope.Scope]): Eligible =
    scope.fold(found) { s =>
      found.restrictTo(s.name, QueueScope.candidateIds(s, found.decisions))
    }

  def readScope(queue: Option[Path]): Either[String, Option[QueueScope.Scope]] =
    queue match
      case None    => Right(None)
      case Some(p) => QueueScope.read(p).map(Some(_))

  private def loadConfig: Either[String, EntityResolutionConfig] =
    ConfigLoader
      .loadEntityResolution(sys.env)
      .left
      .map(_.map(e => s"${e.path}: ${e.message}").mkString("; "))

  private def runMode(
      a: AdjudicationRunner.Args,
      found: Eligible,
      cache: AdjudicationCache,
      cfg: EntityResolutionConfig
  ): Either[String, String] =
    a.mode match
      case Mode.DryRun  => AdjudicationRunner.dryRun(found, cache, cfg)
      case Mode.Execute =>
        // The process environment is looked up only by the transport, at the first call.
        val env: String => Option[String] = k => sys.env.get(k)
        AdjudicationRunner.execute(a.outDir.get, found, cache, cfg, env, SdkTransports)

  /** The `--execute` environment checks; the dry run performs none. */
  private def preflight(
      a: AdjudicationRunner.Args,
      cfg: EntityResolutionConfig
  ): Either[String, Unit] =
    a.mode match
      case Mode.DryRun  => Right(())
      case Mode.Execute => AdjudicationRunner.checkEnvironment(cfg, k => sys.env.get(k))

  def main(args: Array[String]): Unit =
    val result = for
      a        <- AdjudicationRunner.parseArgs(args.toSeq)
      _        <- a.outDir.fold(Right(()))(AdjudicationRunner.checkWritable)
      cfg      <- loadConfig
      _        <- preflight(a, cfg)
      cache    <- AdjudicationRunner.readCache(a.cache)
      scope    <- readScope(a.queue)
      identity <- ReviewQueueMain.runIdentity(a.runRoot)
      decidedAt = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
      ctx       = DecisionContext(decisionRunId(identity, cfg), decidedAt.toString)
      found <- eligible(a.runRoot, cfg, ctx)
      line  <- runMode(a, scoped(found, scope), cache, cfg)
    yield line
    result match
      case Left(e) =>
        System.err.println(s"adjudication failed: $e")
        sys.exit(1)
      case Right(line) => println(line)
