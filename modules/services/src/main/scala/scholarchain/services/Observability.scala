package scholarchain.services

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.LongAdder
import scala.jdk.CollectionConverters.*

// ---------------------------------------------------------------------------------------------
// Structured logging and counters. A log line is one JSON object with the event name, the
// request ID, and the trace ID. Callers pass only identifiers, counts, codes, and hashes: no API
// key, no header value, no question text. A question is logged as its length and SHA-256 hash
// only (a preview of zero characters): the hash joins the line to the audit record's
// `questionHash`, and no part of the text, which may carry personal data, reaches the logs.
// ---------------------------------------------------------------------------------------------

enum LogLevel:
  case Info, Warn, Error

// Where formatted lines go: SLF4J in production; tests capture the lines.
trait LogSink:
  def emit(level: LogLevel, line: String): Unit

object Slf4jSink extends LogSink:
  private val logger = org.slf4j.LoggerFactory.getLogger("scholarchain.services")

  def emit(level: LogLevel, line: String): Unit = level match
    case LogLevel.Info  => logger.info(line)
    case LogLevel.Warn  => logger.warn(line)
    case LogLevel.Error => logger.error(line)

final class ServiceLog(sink: LogSink):
  // Longest string value of one field; longer values are cut (a formatting bound, not policy).
  private val MaxFieldChars = 256

  private def clean(s: String): String =
    s.filterNot(c => Character.isISOControl(c)).take(MaxFieldChars)

  private def cleaned(v: ujson.Value): ujson.Value = v match
    case ujson.Str(s) => ujson.Str(clean(s))
    case other        => other

  def event(
      level: LogLevel,
      name: String,
      ctx: Option[RequestContext],
      fields: (String, ujson.Value)*
  ): Unit =
    val o = ujson.Obj("event" -> name)
    ctx.foreach { c =>
      o("requestId") = c.requestId
      o("traceId") = c.traceId
    }
    fields.foreach((k, v) => o(k) = cleaned(v))
    try sink.emit(level, ujson.write(o))
    catch case scala.util.control.NonFatal(_) => ()

  def info(name: String, ctx: Option[RequestContext], fields: (String, ujson.Value)*): Unit =
    event(LogLevel.Info, name, ctx, fields*)

  def warn(name: String, ctx: Option[RequestContext], fields: (String, ujson.Value)*): Unit =
    event(LogLevel.Warn, name, ctx, fields*)

// Monotonic counters, safe under concurrency. Names are fixed strings built from route names,
// status codes, port names, and error codes; never from request data.
final class Metrics:
  private val counters = ConcurrentHashMap[String, LongAdder]()

  def inc(name: String, n: Long = 1L): Unit =
    counters.computeIfAbsent(name, _ => LongAdder()).add(n)

  def get(name: String): Long = Option(counters.get(name)).fold(0L)(_.sum())

  def snapshot: Vector[(String, Long)] =
    counters.asScala.toVector.map((k, v) => (k, v.sum())).sortBy(_._1)
