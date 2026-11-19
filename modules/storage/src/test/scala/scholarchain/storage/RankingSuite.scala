package scholarchain.storage

import scholarchain.core.*
import scholarchain.storage.fake.InMemoryExportFiles
import Fixtures.*

/**
 * Ranking reads over the rank indexes (work order 03, G2): order, ties, the bound, run scoping
 * across a stale run, and the refusal of metrics that have no order.
 */
class RankingSuite extends munit.FunSuite:
  import CollaborationMetric.{Coreness, PublicationCount, WeightedDegree}

  private val R4 = "openalex:A4"

  private def m(id: String, wd: Double, pubs: Long, run: String) =
    MetricsRec.copy(
      researcherId = id,
      weightedDegree = wd,
      publicationCount = pubs,
      componentId = ComponentId.prefix + id,
      communityId = Some(CommunityId.prefix + id),
      provenance = prov("researcher-metrics-v1", s"metrics/$id", run)
    )

  private def b(id: String, pc: Option[Double], run: String) =
    val base = BridgeRec.copy(
      researcherId = id,
      communityId = CommunityId.prefix + id,
      participationCoefficient = pc,
      provenance = prov("researcher-bridge-v1", s"bridges/$id", run)
    )
    pc match
      case None => // no edges in the window: no coefficient
        base.copy(degree = 0, weightedDegree = 0.0, weightedParticipationCoefficient = None)
      case Some(v) if v > 0.0 => // one of two neighbours in another community
        base.copy(
          degree = 2,
          crossCommunityDegree = 1,
          crossCommunityWeight = 0.75,
          distinctNeighbourCommunities = 1,
          weightedParticipationCoefficient = Some(v)
        )
      case Some(_) => base

  // run A has R4 (the strongest); run B drops it, so R4's item stays stamped with run A
  private val metricsA = Vector(
    m(R1, 1.5, 3, RunA),
    m(R2, 3.0, 2, RunA),
    m(R3, 3.0, 2, RunA),
    m(R4, 9.0, 7, RunA)
  )
  private val metricsB =
    metricsA.take(3).map(x => x.copy(provenance = x.provenance.copy(runId = RunB)))
  private val bridgesB = Vector(b(R1, Some(0.0), RunB), b(R2, Some(0.5), RunB), b(R3, None, RunB))

  private def tables(ms: Vector[ResearcherMetrics], bs: Vector[ResearcherBridge]) =
    val wk = Some("windowKey")
    Vector(
      table(RecordKind.ResearcherMetrics, "researcher-metrics", "researcherId", wk, ms),
      table(RecordKind.ResearcherBridge, "researcher-bridges", "researcherId", wk, bs)
    )

  private val settings = RuntimeReadSettings(
    maxPathResults = 2,
    maxQueryPages = 3,
    maxWindowsPerResearcher = 2,
    maxLookupsPerCall = 4,
    maxRankResults = 3
  )

  private final class Env:
    val time  = FakeTime(0)
    val r     = retrier(time)
    val store = Fixtures.store(tables(metricsA, bridgesB)*)
    val ptrs  = pointers(store, time)
    val runB  = runManifest.copy(nonce = "nonce-b")

    private def load(ts: Vector[Table], rm: RunManifest): Unit =
      val loader = DynamoDbManifestLoader(
        store,
        ArtifactRegistry(store, names, r),
        ptrs,
        names,
        dynamo(),
        r,
        time
      )
      val files = InMemoryExportFiles(ts.flatMap(_.files).toMap)
      val res   = ok(loader.load(manifest(ts.map(entry(_)), rm), files))
      assert(res.pointer.isInstanceOf[PointerOutcome.Advanced], res.toString)

    load(tables(metricsA, bridgesB), runManifest)
    load(tables(metricsB, bridgesB), runB)
    val reader = AnalyticsReader(store, names, ptrs, r, settings.maxQueryPages)
    val reads  = AnalyticsReads(reader, settings, indexNames)

  private def ok[A](e: Either[StorageError, A]): A = e.fold(x => fail(x.message), identity)

  private def ids[A](e: Either[StorageError, Ranking[A]]): Vector[String] =
    ok(e).rows.map(_.researcherId)

  test("rank keys order exactly as the values; -0.0 is 0.0; negatives are refused") {
    val values = Vector(0.0, 1e-300, 1e-9, 0.25, 0.5, 1.0, 2.0, 3.0, 10.0, 1e6, 9007199254740991.0)
    val keys   = values.map(v => right(RankIndexes.rankKey(v, R1)))
    assertEquals(keys.sorted, keys)
    assertEquals(keys.map(k => right(RankIndexes.valueOf(k))), values)
    assertEquals(RankIndexes.rankKey(-0.0, R1), RankIndexes.rankKey(0.0, R1))
    assert(RankIndexes.rankKey(-1.0, R1).isLeft)
    assert(RankIndexes.rankKey(Double.NaN, R1).isLeft)
  }

  test("researchers ranked by a metric: order, ties by researcher ID, the bound, the active run") {
    val env  = Env()
    val rank = ok(env.reads.rankResearchers(WeightedDegree, Window, 3))
    assertEquals(rank.runId, RunId.derive(env.runB))
    // R4 (9.0) is stamped with run A only and never appears; R2 and R3 tie at 3.0 (R3 first)
    assertEquals(
      rank.rows.map(r => (r.rank, r.researcherId, r.value)),
      Vector((1, R3, 3.0), (2, R2, 3.0), (3, R1, 1.5))
    )
    assertEquals(rank.rows.map(_.record), Vector(metricsB(2), metricsB(1), metricsB(0)))
    assertEquals(rank.rows.head.record.provenance.runId, RunB)
    assertEquals(rank.rows.head.record.schemaVersion, "researcher-metrics-v1")
    assertEquals(ids(env.reads.rankResearchers(WeightedDegree, Window, 2)), Vector(R3, R2))
    assertEquals(ids(env.reads.rankResearchers(PublicationCount, Window, 1)), Vector(R1))
    // the bound is retrieval.max-rank-results (3)
    val over = env.reads.rankResearchers(WeightedDegree, Window, 4)
    assert(over.left.exists(_.isInstanceOf[StorageError.Invalid]), over.toString)
    assert(env.reads.rankResearchers(WeightedDegree, Window, 0).isLeft)
    // another window has no rows
    assertEquals(ids(env.reads.rankResearchers(Coreness, YearWindow(2000, 2009), 3)), Vector.empty)
  }

  test("component and community are not rankable; bridge scores rank through rankBridges") {
    val env = Env()
    import CollaborationMetric.{BridgeScore, Community, Component}
    Vector(Component, Community, BridgeScore).foreach { x =>
      val got = env.reads.rankResearchers(x, Window, 3)
      assert(got.left.exists(_.isInstanceOf[StorageError.NotRankable]), x.wire)
    }
    val bridges = ok(env.reads.rankBridges(Window, 3))
    // R3 has no participation coefficient, so it is not in the sparse index
    assertEquals(bridges.rows.map(r => (r.researcherId, r.value)), Vector(R2 -> 0.5, R1 -> 0.0))
    assertEquals(bridges.rows.map(_.record), Vector(bridgesB(1), bridgesB(0)))
  }

  test("the index query has the DynamoDB shape: unknown index and wrong key are refused") {
    val env   = Env()
    val t     = physical("researcher-metrics")
    val index = right(indexNames.physical("rank-weighted-degree"))
    val q     = IndexQuery(index, "windowKey" -> AttrValue.S(WindowNm), false, 2, None)
    val p1    = ok(env.store.queryIndex(t, q))
    assertEquals(p1.items.map(_("researcherId")), Vector(AttrValue.S(R4), AttrValue.S(R3)))
    // projected: table keys, index keys, recordJson, recordHash, loadRunId; nothing else
    assert(!p1.items.head.contains("publicationCount"))
    val p2 = ok(env.store.queryIndex(t, q.copy(exclusiveStartKey = p1.lastEvaluatedKey)))
    assertEquals(p2.items.map(_("researcherId")), Vector(AttrValue.S(R2), AttrValue.S(R1)))
    val unknown = env.store.queryIndex(t, q.copy(indexName = "nope"))
    assert(unknown.left.exists(_.isInstanceOf[StorageError.ValidationFailed]), unknown.toString)
    assert(env.store.queryIndex(t, q.copy(partition = "researcherId" -> AttrValue.S(R1))).isLeft)
  }
