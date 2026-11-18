package scholarchain.rag.smoke

import scholarchain.core.{SemanticSummary, SummaryKind}
import scholarchain.storage.*
import scholarchain.storage.fake.InMemoryVectorStore

/** One stored vector of an index: key, data, and decoded metadata. */
final case class StoredUnit(key: String, data: Vector[Float], metadata: VectorMetadata)

/** Self-retrieval of one stored vector: its rank, the allowed rank, and the outcome. */
final case class SelfResult(
    kind: SummaryKind,
    key: String,
    rank: Option[Int],
    allowed: Int,
    passed: Boolean,
    latencyMillis: Double
)

/** One query case's outcome. */
final case class CaseResult(
    c: SmokeCase,
    rank: Option[Int],
    score: Option[Double],
    passed: Boolean,
    error: Option[String],
    latencyMillis: Option[Double]
)

/**
 * Runs the retrieval smoke test over one run-scoped search ([[VectorSearch]]: active-run pointer
 * and run clause on every query) and the stored vectors of the active run. Query cases embed with
 * `input_type = query` through a [[CallLimitedPort]]; document-as-query checks make no provider
 * call.
 */
final class SmokeRunner(
    spec: SmokeSpec,
    settings: S3VectorsSettings,
    search: VectorSearch,
    pointers: ActiveRunPointers,
    nanoTime: () => Long
):
  private def indexOf(k: SummaryKind): String = VectorIndexSpecs.forKind(settings, k).indexName

  /** The active run of an index (fails closed without a pointer). */
  def activeRun(k: SummaryKind): Either[StorageError, String] =
    pointers.scope(RunTarget.vectorIndex(indexOf(k))).map(_.runId)

  /** The active-run vectors of a kind's index, from the in-memory index behind the stand-in. */
  def activeUnits(
      store: InMemoryVectorStore,
      k: SummaryKind
  ): Either[StorageError, Vector[StoredUnit]] =
    activeRun(k).map { run =>
      store
        .keys(settings.vectorBucket, indexOf(k))
        .flatMap(key =>
          store
            .stored(settings.vectorBucket, indexOf(k), key)
            .flatMap((d, m) => VectorMetadata.fromMap(m).toOption.map(md => StoredUnit(key, d, md)))
        )
        .filter(_.metadata.runId == run)
        .sortBy(_.key)
    }

  private def timed[A](f: => A): (A, Double) =
    val t0 = nanoTime()
    val a  = f
    (a, (nanoTime() - t0).toDouble / 1e6)

  private def score(distance: Double): Double = settings.distanceMetric match
    case DistanceMetric.Cosine    => 1.0 - distance
    case DistanceMetric.Euclidean => 1.0 / (1.0 + distance)

  /** Query cases: embed (bounded), search the case's index, find the expected key's rank. */
  def runCases(
      cases: Vector[SmokeCase],
      embedder: CallLimitedPort,
      retrier: Retrier
  ): Vector[CaseResult] =
    val filter = Some(VectorFilter.EmbeddingModelIs(embedder.model.modelId))
    cases.map { c =>
      retrier.run(embedder.embedQuery(c.query)) match
        case Left(e)  => CaseResult(c, None, None, false, Some(e.message), None)
        case Right(v) =>
          val (hits, ms) = timed(search.search(c.summaryKind, v, spec.topK, filter))
          hits match
            case Left(e)   => CaseResult(c, None, None, false, Some(e.message), Some(ms))
            case Right(hs) =>
              val rank = ExpectedNeighbors.rank(hs.map(_.key), c.expected)
              val sc   = rank.flatMap(r => hs(r - 1).distance).map(score)
              CaseResult(c, rank, sc, ExpectedNeighbors.passes(rank, spec.topK), None, Some(ms))
    }

  def selfChecks(store: InMemoryVectorStore): Either[StorageError, Vector[SelfResult]] =
    SummaryKind.values.toVector
      .foldLeft[Either[StorageError, Vector[SelfResult]]](Right(Vector.empty)) { (acc, k) =>
        acc.flatMap { done =>
          activeUnits(store, k).flatMap { units =>
            val sameHash = units.groupBy(_.metadata.contentHash).view.mapValues(_.size).toMap
            units
              .take(spec.docSamplesPerIndex)
              .foldLeft[Either[StorageError, Vector[SelfResult]]](Right(done)) { (a, u) =>
                a.flatMap { out =>
                  val allowed    = sameHash(u.metadata.contentHash)
                  val k2         = math.min(settings.maxTopK, math.max(spec.topK, allowed))
                  val (hits, ms) = timed(search.search(k, u.data, k2, None))
                  hits.map { hs =>
                    val rank = ExpectedNeighbors.rank(hs.map(_.key), Set(u.key))
                    out :+ SelfResult(k, u.key, rank, allowed, rank.exists(_ <= allowed), ms)
                  }
                }
              }
          }
        }
      }

  /** Same-community AUC per sampled researcher profile: (key, community, AUC). */
  def sameCommunity(
      store: InMemoryVectorStore
  ): Either[StorageError, Vector[(String, String, Double)]] =
    activeUnits(store, SummaryKind.ResearcherProfile).map { units =>
      val withCommunity        = units.filter(_.metadata.communityId.isDefined)
      def group(u: StoredUnit) = (u.metadata.communityId, u.metadata.window)
      val sizes                = withCommunity.groupBy(group).view.mapValues(_.size).toMap
      withCommunity
        .filter(u => sizes(group(u)) >= 2)
        .take(spec.communitySamples)
        .flatMap { q =>
          val others =
            units.filterNot(_.key == q.key).filter(_.metadata.window == q.metadata.window)
          val d =
            (u: StoredUnit) => InMemoryVectorStore.distance(settings.distanceMetric, q.data, u.data)
          val (same, diff) = others.partition(u => u.metadata.communityId == q.metadata.communityId)
          ExpectedNeighbors
            .auc(same.map(d), diff.map(d))
            .map(a => (q.key, q.metadata.communityId.get, a))
        }
    }

/** The smoke report as JSON, with the pass decision of each check. */
object SmokeReport:
  private def n(d: Double): ujson.Value = ujson.Num(d)

  def json(
      spec: SmokeSpec,
      modelVersion: String,
      cases: Vector[CaseResult],
      self: Vector[SelfResult],
      auc: Vector[(String, String, Double)],
      indexCounts: Vector[(String, Int, Int)],
      callsUsed: Int,
      queriesRun: Boolean
  ): ujson.Obj =
    val perKind = spec.cases.map { cs =>
      val mine         = cases.filter(_.c.name == cs.name)
      val (rate, pass) = ExpectedNeighbors.kindPasses(mine.map(_.passed), cs.minPassRate)
      (cs.name, mine.size, rate, cs.minPassRate, pass)
    }
    val selfRate  = if self.isEmpty then 0.0 else self.count(_.passed).toDouble / self.size
    val selfPass  = self.nonEmpty && selfRate >= spec.docMinPassRate
    val meanAuc   = if auc.isEmpty then 0.0 else auc.map(_._3).sum / auc.size
    val aucPass   = auc.nonEmpty && meanAuc >= spec.minMeanAuc
    val lat       = (cases.flatMap(_.latencyMillis) ++ self.map(_.latencyMillis))
    val queryPass = !queriesRun || perKind.forall(_._5)
    ujson.Obj(
      "format"        -> "rag-smoke-report-v1",
      "specVersion"   -> spec.specVersion,
      "modelVersion"  -> modelVersion,
      "topK"          -> n(spec.topK),
      "queriesRun"    -> queriesRun,
      "providerCalls" -> n(callsUsed),
      "cases"         -> ujson.Arr.from(
        cases.map(r =>
          ujson.Obj(
            "case"         -> r.c.name,
            "summaryKind"  -> r.c.summaryKind.wire,
            "query"        -> r.c.query,
            "sourceKey"    -> r.c.sourceKey,
            "expectedKeys" -> ujson.Arr.from(r.c.expected.toVector.sorted.map(ujson.Str(_))),
            "rank"         -> r.rank.fold[ujson.Value](ujson.Null)(x => n(x)),
            "score"        -> r.score.fold[ujson.Value](ujson.Null)(n),
            "passed"       -> r.passed,
            "error"        -> r.error.fold[ujson.Value](ujson.Null)(ujson.Str(_))
          )
        )
      ),
      "kinds" -> ujson.Arr.from(
        perKind.map((name, size, rate, min, pass) =>
          ujson.Obj(
            "case"        -> name,
            "cases"       -> n(size),
            "passRate"    -> n(rate),
            "minPassRate" -> n(min),
            "passed"      -> pass
          )
        )
      ),
      "selfRetrieval" -> ujson.Obj(
        "samples" -> ujson.Arr.from(
          self.map(s =>
            ujson.Obj(
              "summaryKind" -> s.kind.wire,
              "key"         -> s.key,
              "rank"        -> s.rank.fold[ujson.Value](ujson.Null)(x => n(x)),
              "allowedRank" -> n(s.allowed),
              "passed"      -> s.passed
            )
          )
        ),
        "passRate"    -> n(selfRate),
        "minPassRate" -> n(spec.docMinPassRate),
        "passed"      -> selfPass
      ),
      "sameCommunity" -> ujson.Obj(
        "samples" -> ujson.Arr.from(
          auc.map((k, c, a) => ujson.Obj("key" -> k, "communityId" -> c, "auc" -> n(a)))
        ),
        "meanAuc"    -> n(meanAuc),
        "minMeanAuc" -> n(spec.minMeanAuc),
        "passed"     -> aucPass
      ),
      "indexCounts" -> ujson.Arr.from(
        indexCounts.map((i, all, active) =>
          ujson.Obj("indexName" -> i, "vectors" -> n(all), "activeRunVectors" -> n(active))
        )
      ),
      "latency" -> ujson.Obj(
        "label"   -> spec.latencyLabel,
        "samples" -> n(lat.size),
        "p50Ms"   -> n(ExpectedNeighbors.percentile(lat, 50)),
        "p95Ms"   -> n(ExpectedNeighbors.percentile(lat, 95)),
        "maxMs"   -> n(ExpectedNeighbors.percentile(lat, 100))
      ),
      "passed" -> (queryPass && selfPass && aucPass)
    )
