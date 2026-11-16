package scholarchain.hadoop.jobs

import java.nio.charset.{Charset, StandardCharsets}
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.{BytesWritable, LongWritable, Text}
import org.apache.hadoop.io.compress.CompressionCodecFactory
import org.apache.hadoop.mapreduce.{Mapper, Reducer}
import org.apache.hadoop.mapreduce.lib.input.FileSplit
import scala.jdk.CollectionConverters.*
import scholarchain.core.*
import scholarchain.hadoop.*
import scholarchain.hadoop.dblp.*
import scholarchain.hadoop.normalize.*

/** File path of a map task's split, also under `MultipleInputs` (which wraps each split). */
object Splits:
  def path(split: org.apache.hadoop.mapreduce.InputSplit): Path =
    split match
      case f: FileSplit => f.getPath
      case tagged
          if tagged.getClass.getName == "org.apache.hadoop.mapreduce.lib.input.TaggedInputSplit" =>
        // TaggedInputSplit is package-private; its public getInputSplit returns the wrapped split.
        val m = tagged.getClass.getMethod("getInputSplit")
        m.setAccessible(true)
        path(m.invoke(tagged).asInstanceOf[org.apache.hadoop.mapreduce.InputSplit])
      case other =>
        throw new IllegalStateException(s"unexpected split type ${other.getClass.getName}")

/** Map-output key of a normalized source record: `<SOURCE>\t<sourceRecordId>`. */
object SourceKey:
  def of(e: SourceEnvelope): String = s"${e.source.wire}\t${e.sourceRecordId}"

/** Shared map-side handling of a normalization outcome: count notes, reject, or emit. */
final class NormalizeEmitter(
    counters: CounterSink,
    rejects: RejectSink,
    emit: (String, String) => Unit
):
  def handle(source: SourceType, raw: RawInput, n: Normalized): Unit =
    n.notes.foreach(counters.detail(_))
    n.result match
      case Left(f)    => rejects.reject(source, raw, f)
      case Right(env) => emit(SourceKey.of(env), Codec.encode(env))

/** Task-local wiring shared by the normalizing mappers. */
private[jobs] final class NormalizeTask(
    ctx: org.apache.hadoop.mapreduce.MapContext[?, ?, Text, Text]
):
  val settings: TaskSettings = TaskSettings.read(ctx.getConfiguration)
  val counters               = new HadoopCounterSink(ctx)
  counters.init()
  val out           = new RecordOutput(ctx)
  private val stage = ctx.getConfiguration.get(JobKeys.Stage)
  val rejects       = new RejectSink(
    new RejectFactory(settings, stage),
    stage,
    counters,
    r => out.write(Dirs.Rejects, Codec.encode(r))
  )
  private val k = new Text()
  private val v = new Text()
  val emitter   = new NormalizeEmitter(
    counters,
    rejects,
    (key, value) =>
      k.set(key)
      v.set(value)
      ctx.write(k, v)
  )

  def inputPath: Path = Splits.path(ctx.getInputSplit)

  def recordedPath: String = settings.recordedPath(inputPath)

/**
 * J01 mapper. Input: one complete DBLP record per call (from [[DblpInputFormat]]). Output: key
 * `DBLP\t<dblp key>`, value a [[SourceEnvelope]] (work, mentions, identifier observations, venue).
 * Records whose type is not in `hadoop.dblp.record-types` are counted and skipped; `www` person
 * records are counted and skipped; malformed records go to the versioned reject output.
 */
class DblpRecordMapper extends Mapper[LongWritable, BytesWritable, Text, Text]:
  private var task: NormalizeTask        = scala.compiletime.uninitialized
  private var parser: DblpRecordParser   = scala.compiletime.uninitialized
  private var normalizer: DblpNormalizer = scala.compiletime.uninitialized
  private var charset: Charset           = scala.compiletime.uninitialized
  private var selected: Set[String]      = Set.empty
  private val KeyAttr                    = "key\\s*=\\s*\"([^\"]+)\"".r

  override def setup(context: Mapper[LongWritable, BytesWritable, Text, Text]#Context): Unit =
    task = new NormalizeTask(context)
    val conf = context.getConfiguration
    val dtd  = Option(conf.get(ConfKeys.DblpDtd)).getOrElse(
      throw new IllegalStateException(s"job configuration key '${ConfKeys.DblpDtd}' is missing")
    )
    parser = new DblpRecordParser(DblpEntities.fromDtd(DblpFiles.readText(conf, new Path(dtd))))
    normalizer = new DblpNormalizer(task.settings)
    charset = DblpFiles.charsetOf(conf, task.inputPath)
    selected = task.settings.hadoop.dblpRecordTypes.toSet

  override def map(
      offset: LongWritable,
      value: BytesWritable,
      context: Mapper[LongWritable, BytesWritable, Text, Text]#Context
  ): Unit =
    task.counters.pipeline(Counters.Input)
    val bytes = value.copyBytes()
    val text  = new String(bytes, charset)
    val raw   = RawInput(task.recordedPath, Some(offset.get), bytes, text)
    val tpe   = text.drop(1).takeWhile(c => c >= 'a' && c <= 'z')
    task.counters.detail(s"DBLP_RECORD_TYPE_$tpe")
    if !selected.contains(tpe) then
      task.counters.detail("DBLP_FILTERED_BY_RECORD_TYPE")
      task.counters.outcome(Counters.Outcome.OutOfScope)
    else
      parser.parse(text) match
        case Left(msg) =>
          val key = KeyAttr.findFirstMatchIn(text.take(2048)).map(_.group(1))
          task.rejects.reject(
            SourceType.Dblp,
            raw,
            NormalizeFailure(RejectReason.MalformedXml, msg, key)
          )
        case Right(r) if normalizer.isPersonRecord(r) =>
          task.counters.detail("DBLP_PERSON_RECORD_SKIPPED")
          task.counters.outcome(Counters.Outcome.OutOfScope)
        case Right(r) =>
          task.emitter.handle(SourceType.Dblp, raw, normalizer.normalize(r, raw))

  override def cleanup(context: Mapper[LongWritable, BytesWritable, Text, Text]#Context): Unit =
    task.out.close()

/** File helpers for the DBLP mapper. */
object DblpFiles:
  def readText(conf: Configuration, path: Path): String =
    val in = path.getFileSystem(conf).open(path)
    try new String(in.readAllBytes(), StandardCharsets.ISO_8859_1)
    finally in.close()

  /** Charset of the XML declaration at the head of the file (decompressed when needed). */
  def charsetOf(conf: Configuration, path: Path): Charset =
    val raw   = path.getFileSystem(conf).open(path)
    val codec = Option(new CompressionCodecFactory(conf).getCodec(path))
    val in    = codec.fold[java.io.InputStream](raw)(_.createInputStream(raw))
    try XmlDeclaration.charset(in.readNBytes(1024))
    finally in.close()

/** J02 base mapper over JSON Lines input: one source record per line. */
abstract class JsonLineNormalizeMapper extends Mapper[LongWritable, Text, Text, Text]:
  protected var task: NormalizeTask = scala.compiletime.uninitialized
  protected def source: SourceType
  protected def normalize(settings: TaskSettings): RawInput => Normalized
  private var fn: RawInput => Normalized = scala.compiletime.uninitialized

  override def setup(context: Mapper[LongWritable, Text, Text, Text]#Context): Unit =
    task = new NormalizeTask(context)
    fn = normalize(task.settings)

  override def map(
      offset: LongWritable,
      line: Text,
      context: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit =
    val bytes = line.copyBytes()
    val text  = new String(bytes, StandardCharsets.UTF_8)
    if text.trim.nonEmpty then
      task.counters.pipeline(Counters.Input)
      val raw = RawInput(task.recordedPath, Some(offset.get), bytes, text)
      task.emitter.handle(source, raw, fn(raw))

  override def cleanup(context: Mapper[LongWritable, Text, Text, Text]#Context): Unit =
    task.out.close()

/** J02 mapper for OpenAlex API work objects (JSON Lines). */
class OpenAlexWorkMapper extends JsonLineNormalizeMapper:
  protected def source: SourceType                                        = SourceType.OpenAlex
  protected def normalize(settings: TaskSettings): RawInput => Normalized =
    val n = new OpenAlexNormalizer(settings)
    n.normalizeWork

/** J02 mapper for OpenAlex API author objects (JSON Lines). */
class OpenAlexAuthorMapper extends JsonLineNormalizeMapper:
  protected def source: SourceType                                        = SourceType.OpenAlex
  protected def normalize(settings: TaskSettings): RawInput => Normalized =
    val n = new OpenAlexNormalizer(settings)
    n.normalizeAuthor

/** J02 mapper for Crossref REST API work messages (JSON Lines). */
class CrossrefWorkMapper extends JsonLineNormalizeMapper:
  protected def source: SourceType                                        = SourceType.Crossref
  protected def normalize(settings: TaskSettings): RawInput => Normalized =
    val n = new CrossrefNormalizer(settings)
    n.normalize

/** J02 mapper for ORCID record summaries: one XML document per file ([[WholeFileInputFormat]]). */
class OrcidSummaryMapper extends Mapper[LongWritable, BytesWritable, Text, Text]:
  private var task: NormalizeTask         = scala.compiletime.uninitialized
  private var normalizer: OrcidNormalizer = scala.compiletime.uninitialized

  override def setup(context: Mapper[LongWritable, BytesWritable, Text, Text]#Context): Unit =
    task = new NormalizeTask(context)
    normalizer = new OrcidNormalizer(task.settings)

  override def map(
      key: LongWritable,
      value: BytesWritable,
      context: Mapper[LongWritable, BytesWritable, Text, Text]#Context
  ): Unit =
    task.counters.pipeline(Counters.Input)
    val bytes = value.copyBytes()
    val raw   =
      RawInput(task.recordedPath, Some(0L), bytes, new String(bytes, StandardCharsets.UTF_8))
    task.emitter.handle(SourceType.Orcid, raw, normalizer.normalize(raw))

  override def cleanup(context: Mapper[LongWritable, BytesWritable, Text, Text]#Context): Unit =
    task.out.close()

/**
 * J01 and J02 reducer. Key: `<SOURCE>\t<sourceRecordId>`; values: every envelope of that source
 * record, sorted by (payload, origin). The ordinally smallest payload is kept. Every copy gets one
 * outcome: the kept copy is ACCEPTED; a copy whose payload equals an earlier copy's is a DUPLICATE
 * (`DUPLICATE_RECORDS`); the first copy of each further distinct payload is a CONFLICT and is
 * rejected once as `CONFLICTING_DUPLICATE` (`CONFLICT_RECORDS` and `REJECTED_RECORDS`). So for `n`
 * copies with `d` distinct payloads: 1 accepted, `n - d` duplicates, `d - 1` conflicts and rejects.
 * The kept envelope is written out as works, author mentions, identifier observations, venue,
 * institution, and topic observations, and work-topic links (each counted as
 * `WORK_TOPIC_LINKS_EMITTED`).
 */
class NormalizedRecordReducer extends Reducer[Text, Text, Text, Text]:
  private var settings: TaskSettings      = scala.compiletime.uninitialized
  private var counters: HadoopCounterSink = scala.compiletime.uninitialized
  private var out: RecordOutput           = scala.compiletime.uninitialized
  private var rejects: RejectSink         = scala.compiletime.uninitialized

  override def setup(context: Reducer[Text, Text, Text, Text]#Context): Unit =
    settings = TaskSettings.read(context.getConfiguration)
    counters = new HadoopCounterSink(context)
    counters.init()
    out = new RecordOutput(context)
    val stage = context.getConfiguration.get(JobKeys.Stage)
    rejects = new RejectSink(
      new RejectFactory(settings, stage),
      stage,
      counters,
      r => out.write(Dirs.Rejects, Codec.encode(r))
    )

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      context: Reducer[Text, Text, Text, Text]#Context
  ): Unit =
    val envs = values.asScala
      .map(t => Codec.decode[SourceEnvelope](t.toString, "source envelope"))
      .toVector
      .map(e => (Codec.encode(e.payload), Codec.encode(e.origin), e))
      .sortBy(t => (t._1, t._2))
    val (keptPayload, _, kept) = envs.head
    // Copies equal to another copy are duplicates; every further distinct payload is one conflict.
    val distinctPayloads = envs.map(_._1).distinct.size
    counters.pipeline(Counters.Duplicate, (envs.size - distinctPayloads).toLong)
    counters.pipeline(Counters.Conflict, (distinctPayloads - 1).toLong)
    counters.outcome(Counters.Outcome.Accepted)
    // Sorted by payload, so the copies of one payload are adjacent: only the first copy of each
    // losing payload is a conflict (and one reject); its further copies are duplicates.
    var previous = keptPayload
    envs.tail.foreach { (payload, _, e) =>
      if payload == previous then counters.outcome(Counters.Outcome.Duplicate)
      else
        previous = payload
        rejects.reject(
          e.source,
          RawInputs.fromOrigin(e.origin),
          NormalizeFailure(
            RejectReason.ConflictingDuplicate,
            s"another record with key ${e.source.wire} '${e.sourceRecordId}' differs; the ordinally smallest was kept",
            Some(e.sourceRecordId)
          ),
          Counters.Outcome.Conflict
        )
    }
    counters.pipeline(Counters.Accepted)
    kept.work.foreach { w =>
      out.write(Dirs.Works, Codec.encode(w))
      w.authors.foreach(m => out.write(Dirs.Mentions, Codec.encode(m)))
    }
    kept.links.foreach(l => out.write(Dirs.LinkObservations, Codec.encode(l)))
    kept.venues.foreach(v => out.write(Dirs.VenueObs, Codec.encode(v)))
    kept.institutions.foreach(i => out.write(Dirs.InstitutionObs, Codec.encode(i)))
    kept.topics.foreach(t => out.write(Dirs.TopicObs, Codec.encode(t)))
    kept.topicLinks.foreach { l =>
      out.write(Dirs.WorkTopicLinks, Codec.encode(l))
      counters.detail(NormalizedRecordReducer.TopicLinksEmitted)
    }

  override def cleanup(context: Reducer[Text, Text, Text, Text]#Context): Unit = out.close()

object NormalizedRecordReducer:
  /** Detail counter: work-topic links written by J01 or J02 (kept copies only). */
  val TopicLinksEmitted: String = "WORK_TOPIC_LINKS_EMITTED"
