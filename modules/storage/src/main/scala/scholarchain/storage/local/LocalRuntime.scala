package scholarchain.storage.local

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.util.control.NonFatal
import scholarchain.core.{Json, LoadManifest, LoadTarget}
import scholarchain.storage.*
import scholarchain.storage.fake.{InMemoryKeyValueStore, InMemoryObjectStore}

// ---------------------------------------------------------------------------------------------
// LOCAL RUNTIME STAND-IN, NOT AN AWS ADAPTER (Phase 9, work order 02).
//
// No AWS account exists before Phases 14-15. `LocalRuntime.open` builds the runtime read surface
// of the Graph-RAG stages from one real Spark run and the Phase 8 local vector store:
//   - the graph: an in-memory Neptune ([[LocalNeptuneGraph]]) loaded through the real
//     `NeptuneBulkLoader` (manifest validation, coauthor evidence check against the run's DYNAMODB
//     export, staging with the run column), answering the allowlisted templates only;
//   - the analytics tables: in-memory DynamoDB loaded through `DynamoDbManifestLoader` from the
//     run's export manifests;
//   - the vectors and semantic-context documents: the Phase 8 stand-in directory, read only;
//   - the active-run pointers: the Phase 8 vector pointers, plus the `neptune` and `dynamodb`
//     pointers the two loaders advance to the run;
//   - audit writes (QuerySessions, EvidenceBundles, audit objects): a separate stand-in directory
//     the caller names.
// Nothing is ever written to the Spark run or the Phase 8 store. Graph and DynamoDB state live in
// memory and are rebuilt deterministically on each open (same inputs, same state).
// ---------------------------------------------------------------------------------------------

/**
 * Everything the local runtime needs from configuration. `indexPrefix` is `dynamodb.index-prefix`
 * (proposed): a physical secondary index name is the prefix followed by the logical index name.
 */
final case class LocalRuntimeSettings(
    storage: StorageSettings,
    neptune: NeptuneSettings,
    vectors: S3VectorsSettings,
    reads: RuntimeReadSettings,
    indexPrefix: String,
    identity: IdentitySettings
)

object LocalRuntimeSettings:
  def errors(s: LocalRuntimeSettings): Vector[String] =
    val idx = IndexNames(s.indexPrefix)
    StorageSettings.errors(s.storage) ++ GraphVectorSettings.neptuneErrors(s.neptune) ++
      GraphVectorSettings.s3VectorsErrors(s.vectors) ++
      RuntimeReadSettings.errors(s.reads, s.neptune.graphLimit) ++
      IdentitySettings.errors(s.identity) ++
      (RankIndexes.all.map(_.logicalIndex) :+ EntityLinkCache.ByTargetIndex)
        .flatMap(n => idx.physical(n).left.toOption)

/**
 * What one open loaded: the run, element counts per graph label, items per physical table, vectors
 * per index (all runs, and the active run), the loader outcomes, and the load time.
 */
final case class LocalRuntimeReport(
    runId: String,
    graphCounts: Map[String, Int],
    tableItems: Map[String, Int],
    vectorCounts: Map[String, (Int, Int)],
    dynamoDbTables: Vector[(String, String)],
    neptuneEntries: Vector[(String, String)],
    missingVectorPointers: Vector[String],
    loadMillis: Long,
    erDecisions: Option[ErDecisionReport] = None
)

/**
 * The runtime read surface over local stand-ins. Only port and reader types: no fake class and no
 * SDK type is reachable from here. Writes go only to the audit directory.
 */
final class LocalRuntime private[local] (
    val graph: GraphReader,
    val analyticsReader: AnalyticsReader,
    val analytics: AnalyticsReads,
    val collaboration: CollaborationReads,
    val vectorSearch: VectorSearch,
    val semanticContext: SemanticContextStore,
    val pointers: ActiveRunPointers,
    val querySessions: QuerySessions,
    val evidenceBundles: EvidenceBundles,
    val auditObjects: ObjectStore,
    val auditWriteOnce: WriteOnceObjects,
    val report: LocalRuntimeReport,
    val identity: Option[IdentityReads],
    val storedVectors: StoredVectors
)

/** An object store that refuses every write (the Phase 8 store is read only here). */
private[local] final class ReadOnlyObjectStore(inner: ObjectStore) extends ObjectStore:
  def putIfAbsent(
      bucket: String,
      key: String,
      bytes: Array[Byte],
      metadata: Map[String, String]
  ): Either[StorageError, Unit] =
    Left(StorageError.Invalid(s"the vector store is read only; refused write of $bucket/$key"))
  def get(bucket: String, key: String): Either[StorageError, Option[StoredObject]] =
    inner.get(bucket, key)
  def list(
      bucket: String,
      prefix: String,
      continuation: Option[String],
      maxKeys: Int
  ): Either[StorageError, ListPage] = inner.list(bucket, prefix, continuation, maxKeys)

/** The read side of a vector store, with nothing else reachable. */
private[local] final class ReadOnlyVectors(inner: VectorReader) extends VectorReader:
  def getIndex(bucket: String, index: String): Either[StorageError, Option[IndexDescription]] =
    inner.getIndex(bucket, index)
  def getVectors(
      bucket: String,
      index: String,
      keys: Vector[String],
      returnData: Boolean,
      returnMetadata: Boolean
  ): Either[StorageError, Vector[StoredVector]] =
    inner.getVectors(bucket, index, keys, returnData, returnMetadata)
  def queryVectors(
      bucket: String,
      index: String,
      vector: Vector[Float],
      topK: Int,
      filter: Option[ujson.Value],
      returnMetadata: Boolean
  ): Either[StorageError, Vector[VectorMatch]] =
    inner.queryVectors(bucket, index, vector, topK, filter, returnMetadata)

object LocalRuntime:
  /** The export directory of a Spark run root, and its manifest files. */
  val ExportDir: String        = "export"
  val NeptuneManifest: String  = "manifests/neptune.json"
  val DynamoDbManifest: String = "manifests/dynamodb.json"

  /** The prefix, under the configured graph area, that stands for the run's export root. */
  val ExportRootProduct: String = "local-runtime-export/"

  private def invalid(msg: String) = StorageError.Invalid(msg)

  private def io[A](what: String)(f: => A): Either[StorageError, A] =
    try Right(f)
    catch case NonFatal(e) => Left(invalid(s"local runtime cannot $what: $e"))

  private def real(p: Path, what: String): Either[StorageError, Path] =
    io(s"resolve the $what $p") {
      require(Files.isDirectory(p), s"the $what $p is not a directory")
      p.toAbsolutePath.normalize.toRealPath()
    }

  /** The audit directory's real path (created if missing, which is the only write before open). */
  private def auditReal(p: Path): Either[StorageError, Path] =
    io(s"prepare the audit directory $p") {
      val abs = p.toAbsolutePath.normalize
      if Files.exists(abs) then abs.toRealPath()
      else
        // resolve the deepest existing ancestor, so a link cannot place it inside an input
        var base = abs.getParent
        while base != null && !Files.exists(base) do base = base.getParent
        require(base != null, s"$p has no existing ancestor")
        base.toRealPath().resolve(base.toAbsolutePath.normalize.relativize(abs))
    }

  private def disjoint(a: Path, b: Path): Boolean = !a.startsWith(b) && !b.startsWith(a)

  private def optional[A](o: Option[Either[StorageError, A]]): Either[StorageError, Option[A]] =
    o.fold[Either[StorageError, Option[A]]](Right(None))(_.map(Some(_)))

  /** One analytics table: physical name, key schema, and its rank indexes. */
  private type TableSpecs = (String, KeySchema, Vector[SecondaryIndex])

  private def manifest(files: LocalExportFiles, rel: String): Either[StorageError, LoadManifest] =
    files
      .readLines(rel)
      .flatMap(lines =>
        Json.decode[LoadManifest](lines.mkString("\n")).left.map(m => invalid(s"$rel: $m"))
      )

  /** The items of one table directory of a stand-in, read without writing anything. */
  private def items(root: LocalRoot, table: String): Either[StorageError, Vector[Item]] =
    for
      dir   <- root.resolve(Seq("kv", table))
      files <- root.files(dir)
      out   <- files.foldLeft[Either[StorageError, Vector[Item]]](Right(Vector.empty)) { (acc, f) =>
        acc.flatMap(v =>
          root.io(s"decode $f") {
            val o = ujson.read(Files.readAllBytes(f)).obj
            require(o("format").str == "local-item-v1", "unknown item format")
            v :+ ItemJson.readItem(o("item"))
          }
        )
      }
    yield out

  /**
   * Open the stand-in over the Spark run `sparkRunRoot` (holding `export/`), the Phase 8 vector
   * store `vectorStoreDir`, and the writable `auditDir`. The three must not contain one another.
   * `clock` times the load and drives TTLs and the per-query timeout; `sleeper` waits between
   * retries.
   *
   * `erDecisionDir` (Phase 9, optional): the entity-resolution decision output the run consumed. It
   * is verified against the run's `_run-manifest.json` before anything is loaded
   * ([[LocalErDecisions.verify]]; a mismatch is [[StorageError.ErOutputMismatch]]), then its
   * researcher decisions are put into the `EntityLinkCache` with the configured TTL
   * (`dynamodb.entity-link-cache-ttl-seconds`, which must cover a query session) and served by
   * [[LocalRuntime.identity]]. It is only read.
   */
  def open(
      sparkRunRoot: Path,
      vectorStoreDir: Path,
      auditDir: Path,
      settings: LocalRuntimeSettings,
      clock: Clock = Clock.system,
      sleeper: Sleeper = Sleeper.thread,
      erDecisionDir: Option[Path] = None
  ): Either[StorageError, LocalRuntime] =
    val started = clock.nowMillis()
    val errs    = LocalRuntimeSettings.errors(settings)
    val st      = settings.storage
    val names   = TableNames(st.dynamoDb.tablePrefix)
    val idx     = IndexNames(settings.indexPrefix)
    val retrier = Retrier(st.retry, clock, sleeper, java.util.Random(0L))
    val ttlOk   = st.dynamoDb.entityLinkCacheTtlSeconds >= st.dynamoDb.querySessionTtlSeconds
    for
      _      <- Either.cond(errs.isEmpty, (), invalid(errs.mkString("; ")))
      run    <- real(sparkRunRoot, "Spark run root")
      vecDir <- real(vectorStoreDir, "vector store")
      audit  <- auditReal(auditDir)
      erDir  <- optional(erDecisionDir.map(real(_, "ER decision directory")))
      _      <- Either.cond(
        disjoint(run, vecDir) && disjoint(run, audit) && disjoint(vecDir, audit) &&
          erDir.forall(e => disjoint(e, audit) && disjoint(e, run) && disjoint(e, vecDir)),
        (),
        invalid(
          "the Spark run, the vector store, the ER decisions, and the audit directory must not " +
            "contain one another"
        )
      )
      _ <- Either.cond(
        erDir.isEmpty || ttlOk,
        (),
        invalid(
          "dynamodb.entity-link-cache-ttl-seconds must be at least " +
            "dynamodb.query-session-ttl-seconds, so loaded decisions outlive a session"
        )
      )
      files = LocalExportFiles(run.resolve(ExportDir))
      nm <- manifest(files, NeptuneManifest)
      dm <- manifest(files, DynamoDbManifest)
      _  <- Either.cond(
        nm.target == LoadTarget.Neptune && dm.target == LoadTarget.DynamoDb &&
          nm.provenance.runId == dm.provenance.runId,
        (),
        invalid("the export manifests must be the NEPTUNE and DYNAMODB manifests of one run")
      )
      runId = nm.provenance.runId
      // the ER output, verified before any load: the run must have consumed exactly these files
      erFiles <- optional(erDir.map(LocalErDecisions.verify(run, _, runId)))

      // the Phase 8 store, read only: marker check, then items and vectors into memory
      marker <- io(s"read the marker of $vecDir")(
        new String(Files.readAllBytes(vecDir.resolve("STANDIN.txt")), StandardCharsets.UTF_8).trim
      )
      _ <- Either.cond(
        marker == LocalStandIn.Marker,
        (),
        invalid(s"$vecDir is not a ${LocalStandIn.Marker} directory")
      )
      vroot   <- io(s"open $vecDir")(LocalRoot(vecDir))
      runtime <- LocalStandIn.runtimeSchemas(names)
      specs   <- dm.entries.foldLeft[Either[StorageError, Vector[TableSpecs]]](
        Right(Vector.empty)
      ) { (acc, e) =>
        acc.flatMap { v =>
          (for
            spec  <- e.dynamoDb.toRight(s"${e.tableName} has no DynamoDB details")
            codec <- AnalyticsCodecs
              .forFamily(e.recordKind)
              .toRight(s"no codec for ${e.recordKind}")
            ks   <- codec.keySchema(spec)
            phys <- names.physical(spec.logicalTable)
            ixs  <- RankIndexes.indexesOf(spec.logicalTable, idx)
          yield v :+ (phys, ks, ixs)).left.map(invalid)
        }
      }
      linkTable  <- names.physical(RuntimeTableSpecs.EntityLinkCache.logical).left.map(invalid)
      byTargetIx <- idx.physical(EntityLinkCache.ByTargetIndex).left.map(invalid)
      analytic = specs.map((p, ks, _) => p -> ks).toMap
      indexes  = specs.collect { case (p, _, ixs) if ixs.nonEmpty => p -> ixs }.toMap
      kv       = InMemoryKeyValueStore(
        runtime ++ analytic,
        ServiceLimits.DynamoDbQueryPageBytes,
        indexes + (linkTable -> Vector(EntityLinkCache.byTarget(byTargetIx)))
      )
      _ <- runtime.keys.toVector.sorted.foldLeft[Either[StorageError, Unit]](Right(())) {
        (acc, t) =>
          acc.flatMap(_ =>
            items(vroot, t).flatMap(
              _.foldLeft[Either[StorageError, Unit]](Right(()))((a, i) =>
                a.flatMap(_ => kv.put(t, i, None))
              )
            )
          )
      }
      vstore = new LocalVectorStore(vroot)
      _ <- vstore.restoreAll()
      vectors  = ReadOnlyVectors(vstore)
      objects8 = ReadOnlyObjectStore(new LocalObjectStore(vroot))
      pointers = ActiveRunPointers(kv, names, retrier, clock)

      // vector pointers: reused as they are; none may name another run
      indexNames = VectorIndexSpecs.all(settings.vectors).map(_.indexName)
      vptrs <- indexNames.foldLeft[Either[StorageError, Vector[(String, Option[ActiveRun])]]](
        Right(Vector.empty)
      )((acc, i) =>
        acc.flatMap(v => pointers.active(RunTarget.vectorIndex(i)).map(a => v :+ (i -> a)))
      )
      foreign = vptrs.collect { case (i, Some(a)) if a.runId != runId => s"$i (${a.runId})" }
      _ <- Either.cond(
        foreign.isEmpty,
        (),
        invalid(s"vector pointers name another run than $runId: ${foreign.mkString(", ")}")
      )

      // DynamoDB: the real manifest loader
      dres <- DynamoDbManifestLoader(
        kv,
        ArtifactRegistry(kv, names, retrier),
        pointers,
        names,
        st.dynamoDb,
        retrier,
        clock
      ).load(dm, files)
      _ <- Either.cond(
        dres.succeeded && dres.pointer
          .isInstanceOf[PointerOutcome.Advanced | PointerOutcome.Unchanged],
        (),
        invalid(
          s"the DynamoDB load did not complete: ${dres.tables.map(t => s"${t.tableName} ${t.outcome}").mkString(", ")}; pointer ${dres.pointer}"
        )
      )

      // Neptune: the real bulk loader into the in-memory graph
      staging = InMemoryObjectStore(Set(st.s3.graph.bucket))
      graph   = LocalNeptuneGraph(
        staging,
        st.s3.listPageSize,
        settings.neptune.queryTimeoutMillis,
        clock
      )
      nres <- NeptuneBulkLoader(
        graph,
        ArtifactRegistry(kv, names, retrier, ArtifactRegistry.NeptuneNamespace),
        pointers,
        WriteOnceObjects(staging, st.s3, retrier),
        settings.neptune,
        st.s3.graph,
        retrier,
        clock,
        sleeper
      ).load(
        nm,
        files,
        S3Location(st.s3.graph.bucket, st.s3.graph.prefix + ExportRootProduct),
        Some((dm, files))
      )
      _ <- Either.cond(
        nres.succeeded && nres.pointer
          .isInstanceOf[PointerOutcome.Advanced | PointerOutcome.Unchanged],
        (),
        invalid(
          s"the Neptune load did not complete: ${nres.validation.rejects.take(5).mkString("; ")} " +
            s"${nres.entries.map(e => s"${e.tableName} ${e.outcome}").mkString(", ")}; pointer ${nres.pointer}"
        )
      )

      // the ER decisions (verified above) into the entity-link cache, in memory
      cache = EntityLinkCache(kv, names, st.dynamoDb, clock, retrier, Some(byTargetIx))
      erReport <- optional(erFiles.map((h, fs) => LocalErDecisions.loadVerified(h, fs, cache)))

      // the audit directory: the only place this runtime writes
      auditStore <- LocalStandIn.open(audit, runtime)
    yield
      val queries   = CypherQueries(settings.neptune.graphLimit, settings.neptune.maxPathDepth)
      val reader    = GraphReader(graph, queries, pointers, retrier)
      val areader   = AnalyticsReader(kv, names, pointers, retrier, settings.reads.maxQueryPages)
      val areads    = AnalyticsReads(areader, settings.reads, idx)
      val vsettings = settings.vectors
      val report    = LocalRuntimeReport(
        runId,
        graph.counts,
        (runtime ++ analytic).keys.toVector.sorted.map(t => t -> kv.items(t).size).toMap,
        indexNames
          .map(i =>
            val all = vstore.inMemory.keys(vsettings.vectorBucket, i)
            i -> (
              all.size,
              all.count(k =>
                vstore.inMemory
                  .stored(vsettings.vectorBucket, i, k)
                  .exists(_._2.get(VectorMetadata.RunIdKey).contains(MetaValue.Str(runId)))
              )
            )
          )
          .toMap,
        dres.tables.map(t => t.tableName -> t.outcome.toString),
        nres.entries.map(e => e.tableName -> e.outcome.toString),
        vptrs.collect { case (i, None) => i },
        clock.nowMillis() - started,
        erReport
      )
      new LocalRuntime(
        reader,
        areader,
        areads,
        CollaborationReads(reader, areads, settings.reads, settings.neptune.graphLimit),
        VectorSearch(vectors, vsettings, pointers, retrier),
        SemanticContextStore(WriteOnceObjects(objects8, st.s3, retrier), st.s3),
        pointers,
        QuerySessions(auditStore.keyValues, names, st.dynamoDb, clock, retrier),
        EvidenceBundles(auditStore.keyValues, names, st.dynamoDb, retrier),
        auditStore.objects,
        WriteOnceObjects(auditStore.objects, st.s3, retrier),
        report,
        // no CanonicalResearcher source exists in the Spark export (Parquet only), so
        // `forResearcher` fails with `Unavailable`; the decision reads by identifier work
        erReport.map(r => IdentityReads(cache, None, r.policyVersion, settings.identity)),
        StoredVectors(vectors, vsettings, pointers, retrier)
      )
