package scholarchain.services

import io.undertow.{Undertow, UndertowOptions}
import java.io.InputStream
import java.net.InetSocketAddress
import scala.jdk.CollectionConverters.*

// ---------------------------------------------------------------------------------------------
// The HTTP transport: one Cask catch-all route that hands every request to [[ServiceApp]], served
// by Undertow with `services.http.worker-threads` worker threads, bound to
// `services.http.bind-host`:`services.http.port`. The body is read up to
// `services.http.max-body-bytes`; a longer body (or a larger Content-Length) becomes
// `RequestBody.TooLarge` without being read further, and Undertow's own entity limit is set to
// the same bound.
// ---------------------------------------------------------------------------------------------

final class CaskRoutes(app: ServiceApp, maxBodyBytes: Long) extends cask.MainRoutes:
  override def debugMode: Boolean = false

  private def readBounded(in: InputStream): RequestBody =
    val limit = maxBodyBytes
    val out   = java.io.ByteArrayOutputStream()
    val buf   = new Array[Byte](8192)
    var total = 0L
    var n     = in.read(buf)
    while n >= 0 && total <= limit do
      total += n
      if total <= limit then out.write(buf, 0, n)
      if total <= limit then n = in.read(buf)
    if total > limit then RequestBody.TooLarge(limit)
    else if total == 0 then RequestBody.Empty
    else RequestBody.Bytes(out.toByteArray)

  private def bodyOf(request: cask.Request): RequestBody =
    val declared =
      request.headers.get("content-length").flatMap(_.headOption).flatMap(_.trim.toLongOption)
    if declared.exists(_ > maxBodyBytes) then RequestBody.TooLarge(maxBodyBytes)
    else
      // Undertow's entity limit fails the read of a longer chunked body with an IOException.
      try readBounded(request.data)
      catch case _: java.io.IOException => RequestBody.TooLarge(maxBodyBytes)

  private def toApi(request: cask.Request): ApiRequest =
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
      bodyOf(request)
    )

  // Every method reaches ServiceApp, so every response is typed and carries the request IDs.
  @cask.route(
    "/",
    methods = Seq("get", "post", "put", "delete", "patch", "head", "options"),
    subpath = true
  )
  def all(request: cask.Request): cask.Response[String] =
    val resp = app.handle(toApi(request))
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
  def start(
      app: ServiceApp,
      host: String,
      port: Int,
      workers: Int,
      maxBodyBytes: Long
  ): RunningServer =
    val routes = CaskRoutes(app, maxBodyBytes)
    val server = Undertow
      .builder()
      .addHttpListener(port, host)
      .setWorkerThreads(workers)
      .setServerOption(UndertowOptions.MAX_ENTITY_SIZE, java.lang.Long.valueOf(maxBodyBytes))
      .setHandler(routes.defaultHandler)
      .build()
    server.start()
    RunningServer(server)
