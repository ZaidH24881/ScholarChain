package scholarchain.services

import io.undertow.{Undertow, UndertowOptions}
import java.io.InputStream
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import org.xnio.Options
import scala.jdk.CollectionConverters.*

// ---------------------------------------------------------------------------------------------
// The HTTP transport: one Cask catch-all route that hands every request to a [[RequestHandler]]
// (a [[ServiceApp]], or Main's `LateRuntime` in front of one), served
// by Undertow with `services.http.worker-threads` worker threads, bound to
// `services.http.bind-host`:`services.http.port`.
//
// The body is not read before the handler asks for it (`RequestBody.Deferred`), and the handler
// asks only after authentication and the route and Content-Type checks, so an unauthenticated
// POST is answered 401 without waiting for its body. When read, the body is read up to
// `services.http.max-body-bytes`: a larger Content-Length becomes `RequestBody.TooLarge` without
// reading, and a longer (chunked) body is read to at most one byte past the bound and then
// becomes `RequestBody.TooLarge`.
//
// Undertow's own entity limit is set per request, and only on requests without
// `Transfer-Encoding` (the same bound), so the leftover of a refused fixed-length body fails fast
// instead of being drained. A chunked request has no Undertow limit: Undertow fixes the chunked
// limit when it parses the request head, counts declared chunk sizes ahead of the bytes actually
// read, and on crossing it terminates the connection (`UT000020`, with a stack trace on stderr)
// without any response, which would lose the typed 413 PAYLOAD_TOO_LARGE. Our bound stops the
// read instead; after the 413 (`Connection: close`) the connection is closed.
//
// Read and idle timeout (Phase 11, ruling 10c; C02-3, B16a-4): `services.http.read-timeout-ms`
// bounds every wait for request bytes, authenticated or not:
//   - XNIO `READ_TIMEOUT` on every connection: a read that sees no new bytes for the timeout fails
//     and Undertow closes the connection, so a handler blocked on a stalled (for example
//     unterminated chunked) body is released. A refused request whose body was never read (401,
//     or a 413 with `Connection: close`) is closed after its response; the socket test checks
//     that the close happens within the bound;
//   - Undertow `REQUEST_PARSE_TIMEOUT` (a request head that arrives too slowly) and
//     `NO_REQUEST_TIMEOUT` (an idle kept-alive connection);
//   - the whole body read here: a body that keeps trickling in is cut once the timeout has passed
//     since the read began (the typed 408 REQUEST_TIMEOUT, then `Connection: close`), so a slow
//     upload holds a worker for at most about twice the timeout.
// The timeout covers only the wait for the request: while a handler works on a request (a
// synchronous query may take up to `operations.synchronous-deadline-ms`), nothing is read.
// ---------------------------------------------------------------------------------------------

final class CaskRoutes(
    app: RequestHandler,
    maxBodyBytes: Long,
    readTimeoutMs: Long = HttpServer.FallbackReadTimeoutMs
) extends cask.MainRoutes:
  override def debugMode: Boolean = false

  private def readBounded(in: InputStream): RequestBody =
    val limit    = maxBodyBytes
    val out      = java.io.ByteArrayOutputStream()
    val buf      = new Array[Byte](8192)
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(readTimeoutMs)
    var total    = 0L
    var n        = 0
    var late     = false
    // never more than limit + 1 bytes in total: enough to know the body is too long
    while n >= 0 && total <= limit && !late do
      val want = math.min(buf.length.toLong, limit + 1L - total).toInt
      n = in.read(buf, 0, want)
      if n > 0 then
        total += n
        if total <= limit then out.write(buf, 0, n)
      late = n >= 0 && System.nanoTime() - deadline > 0L
    if total > limit then RequestBody.TooLarge(limit)
    else if late then RequestBody.TimedOut(readTimeoutMs)
    else if total == 0 then RequestBody.Empty
    else RequestBody.Bytes(out.toByteArray)

  private def declaredLength(request: cask.Request): Option[Long] =
    request.headers.get("content-length").flatMap(_.headOption).flatMap(_.trim.toLongOption)

  // A read that stalls past the read timeout fails with an `InterruptedIOException` (XNIO's read
  // timeout, after which Undertow has closed the connection); any other I/O failure while reading
  // is answered as before.
  private def readBody(request: cask.Request): RequestBody =
    if declaredLength(request).exists(_ > maxBodyBytes) then RequestBody.TooLarge(maxBodyBytes)
    else
      try readBounded(request.data)
      catch
        case _: java.io.InterruptedIOException => RequestBody.TimedOut(readTimeoutMs)
        case _: java.io.IOException            => RequestBody.TooLarge(maxBodyBytes)

  // Whether the request announces a body (which stays on the socket unless it is read).
  private def announcesBody(request: cask.Request): Boolean =
    declaredLength(request).exists(_ > 0L) || request.headers.contains("transfer-encoding")

  // The body of one request, read at most once and only on demand.
  private final class OnDemandBody(request: cask.Request):
    private var read = Option.empty[RequestBody]

    def get(): RequestBody = synchronized {
      read.getOrElse {
        val b = readBody(request)
        read = Some(b)
        b
      }
    }

    def outcome: Option[RequestBody] = synchronized(read)

  private def toApi(request: cask.Request, body: RequestBody): ApiRequest =
    val ex      = request.exchange
    val headers = request.headers.toMap.map((k, v) =>
      (k.toLowerCase(java.util.Locale.ROOT), v.headOption.getOrElse(""))
    )
    val query = request.queryParams.toMap.map((k, v) => (k, v.toVector))
    ApiRequest(
      ex.getRequestMethod.toString.toUpperCase(java.util.Locale.ROOT),
      ex.getRequestPath,
      query,
      headers,
      body
    )

  // Every method reaches ServiceApp, so every response is typed and carries the request IDs.
  @cask.route(
    "/",
    methods = Seq("get", "post", "put", "delete", "patch", "head", "options"),
    subpath = true
  )
  def all(request: cask.Request): cask.Response[String] =
    if !request.headers.contains("transfer-encoding") then
      try request.exchange.setMaxEntitySize(maxBodyBytes)
      catch case _: IllegalStateException => ()
    val body = OnDemandBody(request)
    val resp = app.handle(toApi(request, RequestBody.Deferred(() => body.get())))
    // A refused or unread body is left on the socket. Keeping the connection alive would let those
    // bytes be parsed as the next request (request desync), so such a response closes the
    // connection and says so (`Connection: close`).
    val leftOver = body.outcome match
      case Some(RequestBody.TooLarge(_)) => true
      case Some(RequestBody.TimedOut(_)) => true
      case Some(_)                       => false
      case None                          => announcesBody(request)
    if leftOver then request.exchange.setPersistent(false)
    cask.Response(resp.body, resp.status, resp.headers)

  initialize()

// A started server and its bound port.
final class RunningServer(server: Undertow):
  def port: Int =
    server.getListenerInfo.asScala.head.getAddress match
      case a: InetSocketAddress => a.getPort
      case _                    => -1

  def stop(): Unit = server.stop()

object HttpServer:
  // The read timeout of a server started without one: the packaged default of
  // `services.http.read-timeout-ms`. `Main` always passes the configured value.
  val FallbackReadTimeoutMs: Long = 10000L

  def start(
      app: RequestHandler,
      host: String,
      port: Int,
      workers: Int,
      maxBodyBytes: Long,
      readTimeoutMs: Long = FallbackReadTimeoutMs
  ): RunningServer =
    require(
      readTimeoutMs >= 1L && readTimeoutMs <= Int.MaxValue,
      "the read timeout must be in [1, Int.MaxValue] ms"
    )
    val ms     = Integer.valueOf(readTimeoutMs.toInt)
    val routes = CaskRoutes(app, maxBodyBytes, readTimeoutMs)
    val server = Undertow
      .builder()
      .addHttpListener(port, host)
      .setWorkerThreads(workers)
      .setSocketOption(Options.READ_TIMEOUT, ms)
      .setServerOption(UndertowOptions.REQUEST_PARSE_TIMEOUT, ms)
      .setServerOption(UndertowOptions.NO_REQUEST_TIMEOUT, ms)
      .setHandler(routes.defaultHandler)
      .build()
    server.start()
    RunningServer(server)
