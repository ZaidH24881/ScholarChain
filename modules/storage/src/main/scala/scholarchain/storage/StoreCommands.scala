package scholarchain.storage

import scala.util.control.NonFatal
import scholarchain.core.*

// ---------------------------------------------------------------------------------------------
// `load-stores` and `verify-stores` (Phase 15, work order 07; prep-interfaces section 5). This file
// holds the port-level library; `scholarchain.storage.aws.StoreCommandRunner` composes it over the
// AWS adapters. Nothing here has a `main`: services dispatches. No embedding port exists here:
// vector data comes from the embedding cache only, and a cache miss refuses the load.
// ---------------------------------------------------------------------------------------------

enum LoadStore(val wire: String, val target: LoadTarget, val manifestFile: String):
  case Neptune  extends LoadStore("neptune", LoadTarget.Neptune, "manifests/neptune.json")
  case DynamoDb extends LoadStore("dynamodb", LoadTarget.DynamoDb, "manifests/dynamodb.json")
  case Vectors  extends LoadStore("s3-vectors", LoadTarget.S3Vectors, "manifests/s3-vectors.json")

object LoadStore:
  def fromWire(s: String): Either[String, LoadStore] =
    values.find(_.wire == s).toRight(s"unknown store '$s'")

/** Process exit statuses of both commands. */
object StoreExit:
  val Ok: Int      = 0
  val Failure: Int = 1
  val Usage: Int   = 2
  val Refused: Int = 4

enum StoreCommand:
  case Load(runId: String, exportPrefix: String, stores: Vector[LoadStore])
  case Verify(runId: String)

object StoreCommand:
  val LoadName: String   = "load-stores"
  val VerifyName: String = "verify-stores"
  val Usage: String      =
    s"usage: $LoadName --run-id <id> --export-prefix <s3 prefix> --stores neptune,dynamodb,s3-vectors" +
      s" | $VerifyName --run-id <id>"

  /** True when `args` name a store command (services dispatches on this before the server path). */
  def isCommand(args: Seq[String]): Boolean =
    args.headOption.exists(a => a == LoadName || a == VerifyName)

  def parse(args: Seq[String]): Either[String, StoreCommand] =
    def options(allowed: Set[String], rest: Seq[String]): Either[String, Map[String, String]] =
      rest.grouped(2).foldLeft[Either[String, Map[String, String]]](Right(Map.empty)) {
        case (acc, Seq(k, v)) =>
          acc.flatMap(m =>
            if !allowed.contains(k) then Left(s"unknown option '$k'")
            else if m.contains(k) then Left(s"option '$k' repeats")
            else if v.trim.isEmpty || v.startsWith("--") then Left(s"option '$k' needs a value")
            else Right(m + (k -> v))
          )
        case (_, other) => Left(s"option '${other.mkString}' needs a value")
      }
    def need(m: Map[String, String], k: String) = m.get(k).toRight(s"option '$k' is required")
    args.headOption match
      case Some(LoadName) =>
        for
          m     <- options(Set("--run-id", "--export-prefix", "--stores"), args.tail)
          run   <- need(m, "--run-id").flatMap(RunId.validate)
          pre   <- need(m, "--export-prefix")
          names <- need(m, "--stores")
          list = names.split(",", -1).toVector.map(_.trim)
          stores <- list.foldLeft[Either[String, Vector[LoadStore]]](Right(Vector.empty))((a, s) =>
            a.flatMap(v => LoadStore.fromWire(s).map(v :+ _))
          )
          _ <- Either.cond(stores.distinct.size == stores.size, (), "a store repeats")
        yield StoreCommand.Load(run, pre, stores)
      case Some(VerifyName) =>
        for
          m   <- options(Set("--run-id"), args.tail)
          run <- need(m, "--run-id").flatMap(RunId.validate)
        yield StoreCommand.Verify(run)
      case _ => Left("no store command")

/**
 * Settings of the two commands. `neptune` is the bulk-loader settings (with the loader role), or
 * why they are not usable: only a load of `neptune` needs them.
 */
final case class StoreCommandSettings(
    storage: StorageSettings,
    neptune: Either[Vector[String], NeptuneSettings],
    vectors: S3VectorsSettings,
    limits: StoreLoadLimits,
    neptuneEndpoint: String,
    neptunePort: Int,
    graphLimit: Int,
    maxPathDepth: Int
)

/** The ports of a load (the loader role's credentials). */
final case class LoadPorts(
    objects: ObjectStore,
    keyValues: KeyValueStore,
    vectorReader: VectorReader,
    vectorWriter: VectorWriter,
    neptune: NeptuneBulkLoadPort
)

/** The ports of a verification. Nothing reachable from here writes ([[VerifyStores]]). */
final case class VerifyPorts(
    objects: ObjectStore,
    keyValues: KeyValueStore,
    vectorReader: VectorReader,
    openCypher: OpenCypherPort
)

/** The export of one run in S3, with its three serving-store manifests, gated. */
private[storage] final case class RunExport(
    root: S3Location,
    files: ExportFiles,
    manifests: Map[LoadStore, (LoadManifest, Long)]
):
  def manifest(s: LoadStore): LoadManifest = manifests(s)._1
  def expected(s: LoadStore): Long         = manifests(s)._2

private[storage] object RunExport:
  /** The layout `scripts/load-stores.sh` uploads to. */
  def location(s3: S3Settings, runId: String): S3Location =
    S3Location(s3.graph.bucket, s"${s3.graph.prefix}load/$runId/export/")

  def open(
      objects: ObjectStore,
      s3: S3Settings,
      runId: String,
      retrier: Retrier
  ): Either[StorageError, RunExport] =
    val root  = location(s3, runId)
    val files = ObjectStoreExportFiles(objects, root.bucket, root.prefix, s3.listPageSize, retrier)
    for
      ms <- LoadStore.values.toVector
        .foldLeft[Either[StorageError, Map[LoadStore, (LoadManifest, Long)]]](Right(Map.empty)) {
          (acc, s) =>
            for
              m     <- acc
              lines <- files.readLines(s.manifestFile)
              raw   <- Json
                .decode[LoadManifest](lines.mkString("\n"))
                .left
                .map(e => StorageError.Invalid(s"${s.manifestFile}: $e"))
              gate <- LoadGate.check(raw, s.target)
              _    <- Either.cond(
                gate._1.runId.contains(runId) && gate._1.provenance.runId == runId,
                (),
                StorageError.Invalid(s"${s.manifestFile} is of another run than $runId")
              )
            yield m + (s -> gate)
        }
      _ <- LoadGate.runSet(LoadStore.values.toVector.map(s => ms(s)._1))
    yield RunExport(root, files, ms)

private[storage] object StoreText:
  /** One line, bounded, without control characters. */
  def line(s: String): String =
    s.map(c => if c.isControl then ' ' else c).take(500)

  /** One greppable value: no whitespace. */
  def value(s: String): String = line(s).replaceAll("\\s+", "_")

  /** True for an error that refuses the command's input; false for a failed call. */
  def refusal(e: StorageError): Boolean = e match
    case _: StorageError.Invalid | _: StorageError.Unavailable | _: StorageError.Conflict |
        _: StorageError.EmbeddingModelMismatch |
        StorageError.NotFound(Service.S3, "NoSuchKey", _) =>
      true
    case _ => false

/**
 * The load: every requested store in the given order, one at a time (concurrency 1), each through
 * its existing manifest loader, so the load gate, the skip and re-stamp rules, the COMPLETE state,
 * and the pointer rules are those of `docs/storage-contract.md`, unchanged. Nothing is ever deleted
 * or repaired. A store that fails does not stop the next one.
 *
 * '''Refused before any write''' (exit 4): an export prefix other than
 * `s3://<graph bucket>/<graph prefix>load/<run-id>/export/`, a missing or foreign manifest, an
 * incomplete run set, unusable Neptune loader settings, or a vector unit without an embedding cache
 * entry (no embedding is ever computed). The cache check compares the expected cache keys with a
 * listing of the cache prefix; each entry is verified again when it is loaded.
 *
 * '''Output''', one line per store and a final line:
 * {{{
 * LOAD store=<s> run=<id> expected=<n> loaded=<n> rejected=<n> status=COMPLETE|FAILED durationMs=<n>
 * LOAD_RESULT status=COMPLETE|FAILED|REFUSED
 * }}}
 * A failure also prints `LOAD_DETAIL store=<s> detail=<text>`. The text is bounded and shows every
 * `=` as `:`, so it can never look like a `LOAD` or `LOAD_RESULT` line. Each failed or partial
 * vector index prints one more such line: its outcome, and the reject count per reason and the
 * first reject of the rejects its load result holds. A scan that fails (for example on more rejects
 * than `s3-vectors.max-rejects`) returns only its failure text, so no reason is printed then.
 */
final class LoadStores(
    settings: StoreCommandSettings,
    ports: LoadPorts,
    clock: Clock,
    sleeper: Sleeper,
    random: java.util.Random,
    out: String => Unit
):
  private val st      = settings.storage
  private val limits  = settings.limits
  private val names   = TableNames(st.dynamoDb.tablePrefix)
  private val retrier = Retrier(limits.retry, clock, sleeper, random)

  /** Result of one store's load. */
  private final case class Result(
      loaded: Long,
      rejected: Long,
      complete: Boolean,
      detail: Option[String]
  )

  def run(command: StoreCommand.Load): Int =
    val exit = prepare(command) match
      case Left(e) =>
        detail("all", e.message)
        if StoreText.refusal(e) then StoreExit.Refused else StoreExit.Failure
      case Right(ex) =>
        val ok = command.stores.map(s => one(s, ex, command.runId))
        if ok.forall(identity) then StoreExit.Ok else StoreExit.Failure
    val status = exit match
      case StoreExit.Ok      => "COMPLETE"
      case StoreExit.Refused => "REFUSED"
      case _                 => "FAILED"
    out(s"LOAD_RESULT status=$status")
    exit

  private def detail(store: String, text: String): Unit =
    out(s"LOAD_DETAIL store=$store detail=${StoreText.line(text).replace('=', ':')}")

  private def prepare(c: StoreCommand.Load): Either[StorageError, RunExport] =
    val want  = RunExport.location(st.s3, c.runId)
    val asked = c.exportPrefix.trim.stripSuffix("/") + "/"
    for
      _ <- Either.cond(
        asked == s"s3://${want.bucket}/${want.prefix}",
        (),
        StorageError.Invalid(
          s"the export prefix must be s3://${want.bucket}/${want.prefix}, was $asked"
        )
      )
      _ <-
        if c.stores.contains(LoadStore.Neptune) then neptuneSettings.map(_ => ())
        else Right(())
      ex <- RunExport.open(ports.objects, st.s3, c.runId, retrier)
      _  <-
        if c.stores.contains(LoadStore.Vectors) then cacheHits(ex) else Right(())
    yield ex

  private def neptuneSettings: Either[StorageError, NeptuneSettings] =
    settings.neptune.left.map(es => StorageError.Invalid(es.mkString("; "))).flatMap { n =>
      val interval = n.statusPollIntervalMillis
      Either.cond(
        interval >= limits.minPollIntervalMillis &&
          interval <= StoreLoadLimits.MaxPollIntervalMillis,
        n,
        StorageError.Invalid(
          s"neptune.loader.status-poll-interval-ms must be in [${limits.minPollIntervalMillis}, " +
            s"${StoreLoadLimits.MaxPollIntervalMillis}] for a load, was $interval"
        )
      )
    }

  private val contexts =
    SemanticContextStore(WriteOnceObjects(ports.objects, st.s3, retrier), st.s3)
  private val cache =
    ObjectStoreEmbeddingCache(ports.objects, st.s3.location(S3Area.SemanticContext), retrier)

  /** Every vector unit of the run has an embedding cache entry, or a typed refusal. */
  private def cacheHits(ex: RunExport): Either[StorageError, Unit] =
    val m   = ex.manifest(LoadStore.Vectors)
    val loc = st.s3.location(S3Area.SemanticContext)
    for
      wanted <- m.entries.foldLeft[Either[StorageError, Vector[EmbeddingCacheKey]]](
        Right(Vector.empty)
      )((acc, e) =>
        acc.flatMap(v =>
          VectorUnits
            .scan(m, e, ex.files, settings.vectors, contexts)
            .map(s => v ++ s.units.map(_.metadata.cacheKey))
            .left
            .map(StorageError.Invalid(_))
        )
      )
      keys <- listAll(loc.bucket, loc.prefix + "embedding-cache/v1/")
      missing = wanted.map(cache.objectKey).distinct.filterNot(keys.contains)
      _ <- Either.cond(
        missing.isEmpty,
        (),
        StorageError.Unavailable(
          "the embedding cache",
          s"${missing.size} of ${wanted.size} vector units have no entry (model " +
            s"${settings.vectors.embeddingModel.label}), for example ${missing.headOption.getOrElse("")}; " +
            "a load never embeds"
        )
      )
    yield ()

  private def listAll(bucket: String, prefix: String): Either[StorageError, Set[String]] =
    @scala.annotation.tailrec
    def go(token: Option[String], acc: Set[String]): Either[StorageError, Set[String]] =
      retrier.run(ports.objects.list(bucket, prefix, token, st.s3.listPageSize)) match
        case Left(e)                             => Left(e)
        case Right(ListPage(ks, None))           => Right(acc ++ ks)
        case Right(ListPage(ks, next @ Some(_))) => go(next, acc ++ ks)
    go(None, Set.empty)

  private def one(s: LoadStore, ex: RunExport, runId: String): Boolean =
    val start  = clock.nowMillis()
    val result =
      try
        (s match
          case LoadStore.Neptune  => neptune(ex, runId)
          case LoadStore.DynamoDb => dynamoDb(ex, runId)
          case LoadStore.Vectors  => vectors(ex, runId)
        ).fold(e => Result(0L, 0L, false, Some(e.message)), identity)
      catch case NonFatal(e) => Result(0L, 0L, false, Some(e.toString))
    if !result.complete then detail(s.wire, result.detail.getOrElse("the store is not COMPLETE"))
    out(
      s"LOAD store=${s.wire} run=$runId expected=${ex.expected(s)} loaded=${result.loaded} " +
        s"rejected=${result.rejected} status=${if result.complete then "COMPLETE" else "FAILED"} " +
        s"durationMs=${clock.nowMillis() - start}"
    )
    result.complete

  private def paced: PacedKeyValueStore = PacedKeyValueStore(
    ports.keyValues,
    limits.readUnitsPerSecond,
    limits.writeUnitsPerSecond,
    limits.storeMaxMillis,
    clock,
    sleeper
  )

  private def moved(p: PointerOutcome): Boolean = p match
    case _: PointerOutcome.Advanced | _: PointerOutcome.Unchanged => true
    case _: PointerOutcome.NotMoved                               => false

  private def neptune(ex: RunExport, runId: String): Either[StorageError, Result] =
    val kv       = paced
    val pointers = ActiveRunPointers(kv, names, retrier, clock)
    val port     = BoundedNeptuneLoad(ports.neptune, limits.neptuneMaxWaitMillis, clock, sleeper)
    for
      ns <- neptuneSettings
      r  <- NeptuneBulkLoader(
        port,
        ArtifactRegistry(kv, names, retrier, ArtifactRegistry.NeptuneNamespace),
        pointers,
        WriteOnceObjects(ports.objects, st.s3, retrier),
        ns,
        st.s3.graph,
        retrier,
        clock,
        port.sleeper
      ).load(
        ex.manifest(LoadStore.Neptune),
        ex.files,
        ex.root,
        Some((ex.manifest(LoadStore.DynamoDb), ex.files))
      )
    yield
      val complete = r.succeeded && r.loadState.exists(_.completeFor(runId)) && moved(r.pointer)
      Result(
        r.loadState.fold(0L)(_.loadedCount),
        r.validation.rejects.size.toLong,
        complete,
        Option.when(!complete)(
          s"pointer ${r.pointer}; " +
            r.validation.rejects.take(3).mkString("; ") + "; " +
            r.entries
              .filter(e =>
                e.outcome.isInstanceOf[GraphLoadOutcome.Failed] ||
                  e.outcome.isInstanceOf[GraphLoadOutcome.NotSubmitted]
              )
              .map(e => s"${e.tableName} ${e.outcome}")
              .mkString("; ")
        )
      )

  private def dynamoDb(ex: RunExport, runId: String): Either[StorageError, Result] =
    val kv = paced
    DynamoDbManifestLoader(
      kv,
      ArtifactRegistry(kv, names, retrier),
      ActiveRunPointers(kv, names, retrier, clock),
      names,
      st.dynamoDb,
      retrier,
      clock
    ).load(ex.manifest(LoadStore.DynamoDb), ex.files).map { r =>
      val complete = r.succeeded && r.loadState.exists(_.completeFor(runId)) && moved(r.pointer)
      Result(
        r.loadState.fold(0L)(_.loadedCount),
        r.tables.map(_.rejects.size.toLong).sum,
        complete,
        Option.when(!complete)(
          s"pointer ${r.pointer}; " + r.tables
            .filterNot(t =>
              t.outcome == TableOutcome.Loaded || t.outcome.isInstanceOf[TableOutcome.Skipped]
            )
            .map(t => s"${t.tableName} ${t.outcome}")
            .mkString("; ")
        )
      )
    }

  /** The `LOAD_DETAIL` text of a failed or partial index (at most 500 characters). */
  private def rejectText(i: IndexLoadResult): Option[String] =
    val head = i.outcome match
      case IndexOutcome.Failed(reason)                   => Some(s"FAILED (${reason.take(120)})")
      case IndexOutcome.Partial(_)                       => Some("PARTIAL")
      case IndexOutcome.Loaded | IndexOutcome.Skipped(_) => None
    head.map { h =>
      val counts = i.rejects
        .groupBy(_.reason.wire)
        .toVector
        .sortBy(_._1)
        .map((r, rs) => s"$r ${rs.size}")
      val first = i.rejects.headOption.map(r =>
        s"; first: line ${r.line} key ${r.key.getOrElse("none").take(80)} ${r.reason.wire} " +
          r.detail.take(200)
      )
      s"index ${i.indexName} $h rejects ${i.rejects.size}: ${counts.mkString(", ")}${first.getOrElse("")}"
    }

  private def vectors(ex: RunExport, runId: String): Either[StorageError, Result] =
    val kv       = paced
    val deadline = clock.nowMillis() + limits.storeMaxMillis
    // reads only, and none after the store bound; a put is a programming error here
    val bounded = new EmbeddingCache:
      def get(key: EmbeddingCacheKey): Either[StorageError, Option[Vector[Float]]] =
        if clock.nowMillis() >= deadline then
          Left(
            StorageError.Unavailable(
              "the vector load",
              s"not finished within ${limits.storeMaxMillis} ms; rerun it"
            )
          )
        else cache.get(key)
      def put(key: EmbeddingCacheKey, vector: Vector[Float]): Either[StorageError, Unit] =
        Left(StorageError.Invalid("a load never writes the embedding cache"))
    VectorIndexLoader(
      ports.vectorReader,
      ports.vectorWriter,
      bounded,
      contexts,
      WriteOnceObjects(ports.objects, st.s3, retrier),
      ArtifactRegistry(kv, names, retrier, ArtifactRegistry.VectorIndexNamespace),
      ActiveRunPointers(kv, names, retrier, clock),
      settings.vectors,
      retrier,
      clock,
      sleeper
    ).load(ex.manifest(LoadStore.Vectors), ex.files).map { r =>
      r.indexes.flatMap(rejectText).foreach(detail(LoadStore.Vectors.wire, _))
      val complete = r.loadState.exists(_.completeFor(runId)) && r.loadStateError.isEmpty &&
        r.indexes.forall(i => i.loadState.exists(_.completeFor(runId)) && moved(i.pointer))
      Result(
        r.loadState.fold(0L)(_.loadedCount),
        r.indexes.map(_.rejects.size.toLong).sum,
        complete,
        Option.when(!complete)(
          r.loadStateError.getOrElse("") + " " + r.indexes
            .map(i => s"${i.indexName} ${i.outcome} pointer ${i.pointer}")
            .mkString("; ")
        )
      )
    }

/**
 * The read-only verification of a loaded run. It reads the run's manifests and export files from S3
 * for the expected values, and the three stores for the actual ones; every write-capable port is
 * wrapped read-only, and every store read is scoped to the run (a store that serves another run or
 * is not COMPLETE fails its checks). One line per check:
 * {{{
 * VERIFY store=<s> check=<name> expected=<v> actual=<v> ok=<true|false>
 * }}}
 * and a final `VERIFY_RESULT status=OK|FAILED|REFUSED run=<id> exit=<n>`. Exit 0 when every check
 * passed, 1 when one failed, 4 when the run's manifests are missing or refused.
 */
final class VerifyStores(
    settings: StoreCommandSettings,
    ports: VerifyPorts,
    clock: Clock,
    sleeper: Sleeper,
    random: java.util.Random,
    out: String => Unit
):
  private val st      = settings.storage
  private val limits  = settings.limits
  private val names   = TableNames(st.dynamoDb.tablePrefix)
  private val retrier = Retrier(limits.retry, clock, sleeper, random)
  private val objects = ReadOnlyObjects(ports.objects)
  private val kv      = ReadOnlyKeyValueStore(ports.keyValues)

  def run(command: StoreCommand.Verify): Int =
    val exit = RunExport.open(objects, st.s3, command.runId, retrier) match
      case Left(e) =>
        out(s"VERIFY_DETAIL detail=${StoreText.line(e.message)}")
        if StoreText.refusal(e) then StoreExit.Refused else StoreExit.Failure
      case Right(ex) =>
        val oks = neptune(ex, command.runId) ++ dynamoDb(ex, command.runId) ++
          vectors(ex, command.runId)
        if oks.forall(identity) then StoreExit.Ok else StoreExit.Failure
    val status = exit match
      case StoreExit.Ok      => "OK"
      case StoreExit.Refused => "REFUSED"
      case _                 => "FAILED"
    out(s"VERIFY_RESULT status=$status run=${command.runId} exit=$exit")
    exit

  private def check(
      s: LoadStore,
      name: String,
      expected: Either[StorageError, String],
      actual: => Either[StorageError, String]
  ): Boolean =
    def show(v: Either[StorageError, String]) =
      StoreText.value(v.fold(e => s"error:${e.message}", identity))
    val got =
      try actual
      catch case NonFatal(e) => Left(StorageError.Invalid(e.toString))
    val ok = expected.isRight && expected == got
    out(
      s"VERIFY store=${s.wire} check=$name expected=${show(expected)} actual=${show(got)} ok=$ok"
    )
    ok

  private def pointers(runId: String) =
    ActiveRunPointers(kv, names, retrier, clock, Some(runId))

  private def loadState(s: LoadStore, ex: RunExport, runId: String, t: RunTarget): Boolean =
    check(
      s,
      "load-state",
      Right(s"COMPLETE:$runId:${ex.expected(s)}"),
      pointers(runId).states
        .get(t)
        .map(_.fold("none")(x => s"${x.status.wire}:${x.runId}:${x.loadedCount}"))
    )

  /** The manifest's widest window (most years, then the earliest). */
  private def widest(ex: RunExport): Either[StorageError, NamedYearWindow] =
    ex.manifest(LoadStore.Neptune)
      .windows
      .sortBy(w => (w.window.startYear - w.window.endYear, w.window.startYear, w.name))
      .headOption
      .toRight(StorageError.Invalid("the manifest has no window"))

  private def neptune(ex: RunExport, runId: String): Vector[Boolean] =
    val s      = LoadStore.Neptune
    val m      = ex.manifest(s)
    val reader = GraphReader(
      ports.openCypher,
      CypherQueries(settings.graphLimit, settings.maxPathDepth),
      pointers(runId),
      retrier
    )
    def rows(role: GraphElementRole) =
      m.entries.filter(_.neptune.exists(_.role == role)).map(_.rowCount).sum.toString
    val id = limits.verifyResearcherId
    Vector(
      loadState(s, ex, runId, RunTarget.Neptune),
      check(
        s,
        "vertex-count",
        Right(rows(GraphElementRole.Node)),
        reader.countNodes().map(_.toString)
      ),
      check(
        s,
        "edge-count",
        Right(rows(GraphElementRole.Edge)),
        reader.countEdges().map(_.toString)
      ),
      check(
        s,
        "coauthors",
        widest(ex).flatMap(w => exportCoauthors(ex, id, w)).map(_.toString),
        widest(ex).flatMap(w =>
          reader.coauthors(id, w.window, settings.graphLimit).map(_.size.toString)
        )
      )
    )

  /**
   * The researcher's coauthor edges of window `w` in the export, capped at the graph limit. Zero is
   * a refusal: the check would prove nothing.
   */
  private def exportCoauthors(
      ex: RunExport,
      id: String,
      w: NamedYearWindow
  ): Either[StorageError, Int] =
    for
      e <- ex
        .manifest(LoadStore.Neptune)
        .entries
        .find(_.neptune.exists(_.label == NeptuneSchema.CoauthoredWith))
        .toRight(StorageError.Invalid("the export has no COAUTHORED_WITH entry"))
      files <- ex.files.listFiles(e.path)
      n     <- files
        .filter(f => ExportFiles.fileName(f).matches("^part-.*\\.csv$"))
        .foldLeft[Either[StorageError, Int]](Right(0)) { (acc, f) =>
          for
            a     <- acc
            lines <- ex.files.readLines(f)
            rs    <- Csv
              .parse(lines.mkString("\n"))
              .left
              .map((n, msg) => StorageError.Invalid(s"$f line $n: $msg"))
          yield rs match
            case header +: body =>
              val h                           = header.fields.map(_.value)
              def at(r: CsvRecord, c: String) = r.fields.lift(h.indexOf(c)).map(_.value)
              a + body.count(r =>
                at(r, "window:String").contains(w.name) &&
                  (at(r, ":START_ID").contains(id) || at(r, ":END_ID").contains(id))
              )
            case _ => a
        }
      _ <- Either.cond(n > 0, (), StorageError.Invalid(s"$id has no coauthor in ${w.name}"))
    yield math.min(n, settings.graphLimit)

  private def dynamoDb(ex: RunExport, runId: String): Vector[Boolean] =
    val s = LoadStore.DynamoDb
    loadState(s, ex, runId, RunTarget.DynamoDb) +:
      ex.manifest(s).entries.map { e =>
        val sample = sampleOf(ex, e)
        check(
          s,
          s"sample-${e.dynamoDb.fold(e.tableName)(_.logicalTable)}",
          sample.map(_._2.recordHash + ":" + runId),
          sample.flatMap((table, p) =>
            retrier
              .run(kv.get(table, p.key, consistent = true))
              .map(_.fold("absent") { i =>
                def text(n: String) = ItemAttributes.text(i, n).getOrElse("none")
                text(ItemAttributes.RecordHash) + ":" + text(ItemAttributes.LoadRunId)
              })
          )
        )
      }

  /** The first exported line of an entry: its physical table and prepared item. */
  private def sampleOf(
      ex: RunExport,
      e: LoadManifestEntry
  ): Either[StorageError, (String, PreparedItem)] =
    val m                                                         = ex.manifest(LoadStore.DynamoDb)
    def invalid[A](x: Either[String, A]): Either[StorageError, A] =
      x.left.map(StorageError.Invalid(_))
    for
      spec  <- invalid(e.dynamoDb.toRight(s"${e.tableName} has no DynamoDB details"))
      table <- invalid(names.physical(spec.logicalTable))
      codec <- invalid(
        AnalyticsCodecs.forFamily(e.recordKind).toRight(s"no codec for ${e.recordKind}")
      )
      schema <- invalid(codec.keySchema(spec))
      files  <- ex.files.listFiles(e.path)
      parts = files.filter(f => ExportFiles.fileName(f).matches("^part-.*\\.json$"))
      first <- parts.foldLeft[Either[StorageError, Option[(String, String)]]](Right(None)) {
        case (done @ Right(Some(_)), _) => done
        case (Left(err), _)             => Left(err)
        case (_, f)                     => ex.files.readLines(f).map(_.headOption.map(f -> _))
      }
      line <- first.toRight(StorageError.Invalid(s"${e.tableName} has no exported line"))
      w    <- invalid(ExportFiles.partitionWindow(m, e, line._1))
      p    <- codec
        .prepare(
          line._2,
          spec,
          schema,
          m.manifestId,
          m.provenance.runId,
          w,
          st.dynamoDb.maxItemBytes
        )
        .left
        .map((r, d) => StorageError.Invalid(s"${r.wire}: $d"))
    yield (table, p)

  private def vectors(ex: RunExport, runId: String): Vector[Boolean] =
    val s        = LoadStore.Vectors
    val kind     = SummaryKind.ResearcherProfile
    val ptrs     = pointers(runId)
    val stored   = StoredVectors(ports.vectorReader, settings.vectors, ptrs, retrier)
    val search   = VectorSearch(ports.vectorReader, settings.vectors, ptrs, retrier)
    val contexts = SemanticContextStore(WriteOnceObjects(objects, st.s3, retrier), st.s3)
    val entry    = profile(ex, limits.verifyResearcherId)
    lazy val hits: Either[StorageError, Vector[VectorHit]] =
      for
        e <- entry
        v <- stored
          .vectorOf(kind, e._1)
          .flatMap(
            _.toRight(StorageError.NotFound(Service.S3Vectors, "NoSuchVector", e._1))
          )
        hs <- search.searchInRun(runId, kind, v, limits.verifyTopK, None)
      yield hs
    val expectedHits = entry.map(e => math.min(limits.verifyTopK.toLong, e._2).toString)
    Vector(
      loadState(s, ex, runId, RunTarget.VectorManifest),
      check(s, "nearest-is-self", entry.map(_._1), hits.map(_.headOption.fold("none")(_.key))),
      check(s, "query-hits", expectedHits, hits.map(_.size.toString)),
      check(
        s,
        "source-pointers",
        expectedHits,
        hits.flatMap(
          _.foldLeft[Either[StorageError, Int]](Right(0))((acc, h) =>
            acc.flatMap(n =>
              contexts
                .read(h.metadata.textRef)
                .map(d => if d.summaryId == h.key && d.evidenceIds.nonEmpty then n + 1 else n)
            )
          ).map(_.toString)
        )
      )
    )

  /** The summary ID of the researcher's exported profile, and the profile entry's row count. */
  private def profile(ex: RunExport, id: String): Either[StorageError, (String, Long)] =
    for
      e <- ex
        .manifest(LoadStore.Vectors)
        .entries
        .find(_.s3Vectors.exists(_.summaryKind == SummaryKind.ResearcherProfile))
        .toRight(StorageError.Invalid("the export has no researcher profile entry"))
      files <- ex.files.listFiles(e.path)
      lines <- files
        .filter(f => ExportFiles.fileName(f).matches("^part-.*\\.json$"))
        .foldLeft[Either[StorageError, Vector[String]]](Right(Vector.empty))((acc, f) =>
          acc.flatMap(v => ex.files.readLines(f).map(v ++ _.filter(_.contains(id))))
        )
      key <- lines
        .flatMap(l => Json.decode[SemanticSummary](l).toOption)
        .filter(_.subjectIds == Vector(id))
        .map(_.summaryId)
        .sorted
        .headOption
        .toRight(StorageError.Invalid(s"$id has no exported profile"))
    yield (key, e.rowCount)
