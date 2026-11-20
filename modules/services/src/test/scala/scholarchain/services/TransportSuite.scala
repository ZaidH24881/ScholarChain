package scholarchain.services

import java.io.{BufferedInputStream, ByteArrayOutputStream, IOException, OutputStream}
import java.net.{InetSocketAddress, Socket}
import java.nio.charset.StandardCharsets.US_ASCII
import TestSupport.*

// The transport on raw sockets: a request whose body the server refuses without reading it (413)
// must not leave the unread body bytes on a kept-alive connection, where they would be parsed as
// the next request (request desync: a spurious 400 for the next request, or worse, a smuggled
// request). After such a refusal the server closes the connection, or it has consumed the body
// so that the next request on the connection is answered for what it is.
class TransportSuite extends munit.FunSuite:
  private val max = baseConfig.services.http.maxBodyBytes.toInt

  final case class Raw(status: Int, headers: Map[String, String], body: String)

  private def line(in: BufferedInputStream): Option[String] =
    val b = ByteArrayOutputStream()
    var c = in.read()
    while c >= 0 && c != '\n' do
      if c != '\r' then b.write(c)
      c = in.read()
    if c < 0 && b.size() == 0 then None else Some(b.toString(US_ASCII))

  private def readN(in: BufferedInputStream, n: Int): String =
    val bytes = in.readNBytes(n)
    if bytes.length < n then throw IOException("truncated body")
    String(bytes, US_ASCII)

  // One response, or None when the server has closed (or reset) the connection.
  private def response(in: BufferedInputStream): Option[Raw] =
    try
      line(in).flatMap { status =>
        val code    = status.split(' ')(1).toInt
        val headers = Iterator
          .continually(line(in).getOrElse(""))
          .takeWhile(_.nonEmpty)
          .map { h =>
            val i = h.indexOf(':')
            (h.take(i).trim.toLowerCase(java.util.Locale.ROOT), h.drop(i + 1).trim)
          }
          .toMap
        val body =
          if headers.get("transfer-encoding").exists(_.equalsIgnoreCase("chunked")) then
            val sb = StringBuilder()
            var n  = Integer.parseInt(line(in).getOrElse("0").trim, 16)
            while n > 0 do
              sb ++= readN(in, n)
              val _ = line(in)
              n = Integer.parseInt(line(in).getOrElse("0").trim, 16)
            val _ = line(in)
            sb.result()
          else readN(in, headers.get("content-length").fold(0)(_.toInt))
        Some(Raw(code, headers, body))
      }
    catch case _: IOException => None

  private def write(out: OutputStream, s: String): Boolean =
    try
      out.write(s.getBytes(US_ASCII))
      out.flush()
      true
    catch case _: IOException => false

  private val next = "GET /v2/query HTTP/1.1\r\nHost: localhost\r\n\r\n"

  private def oversizedHead(port: Int): String =
    s"POST /v1/query HTTP/1.1\r\nHost: localhost:$port\r\n$KeyHeader: $ApiKeyValue\r\n" +
      s"Content-Type: application/json\r\nContent-Length: ${max + 1}\r\n\r\n"

  private def withServer(f: Int => Unit): Unit =
    val h      = harness()
    val server = HttpServer.start(h.app, "127.0.0.1", 0, 4, max.toLong)
    try f(server.port)
    finally
      server.stop()
      h.close()

  private def withSocket(port: Int)(f: (BufferedInputStream, OutputStream) => Unit): Unit =
    val s = Socket()
    try
      s.connect(InetSocketAddress("127.0.0.1", port), 5000)
      s.setSoTimeout(10000)
      f(BufferedInputStream(s.getInputStream), s.getOutputStream)
    finally s.close()

  // The next response on the connection after the refusal: none (closed) or the true answer.
  private def assertNoDesync(after: Option[Raw]): Unit =
    after.foreach { r =>
      assertNotEquals(r.status, 400, s"leftover body bytes were parsed as a request: $r")
      assertEquals(r.status, 404, r.toString)
      assert(ujson.read(r.body)("error")("traceId").str.nonEmpty, r)
    }

  test("413 on Content-Length: the body sent after the refusal never becomes the next request") {
    withServer { port =>
      (1 to 20).foreach { _ =>
        withSocket(port) { (in, out) =>
          assert(write(out, oversizedHead(port)))
          val refused = response(in)
          assertEquals(refused.map(_.status), Some(413), refused)
          // what a client that keeps streaming its body does: the body, then the next request
          val sent = write(out, "x" * (max + 1)) && write(out, next)
          assertNoDesync(if sent then response(in) else None)
        }
      }
    }
  }

  test("413 on Content-Length: the refusal closes the connection and says so") {
    withServer { port =>
      withSocket(port) { (in, out) =>
        assert(write(out, oversizedHead(port)))
        val refused = response(in)
        assertEquals(refused.map(_.status), Some(413), refused)
        assertEquals(
          refused.flatMap(_.headers.get("connection")).map(_.toLowerCase(java.util.Locale.ROOT)),
          Some("close"),
          refused
        )
        assertEquals(ujson.read(refused.get.body)("error")("code").str, "PAYLOAD_TOO_LARGE")
        assert(ujson.read(refused.get.body)("error")("requestId").str.nonEmpty)
        val sent = write(out, "x" * (max + 1)) && write(out, next)
        assertEquals(if sent then response(in) else None, None, "the connection stays closed")
      }
    }
  }

  test("413 on an oversized chunked body: the rest of the body never becomes the next request") {
    withServer { port =>
      withSocket(port) { (in, out) =>
        val head = s"POST /v1/query HTTP/1.1\r\nHost: localhost:$port\r\n" +
          s"$KeyHeader: $ApiKeyValue\r\nContent-Type: application/json\r\n" +
          "Transfer-Encoding: chunked\r\n\r\n"
        val chunk = 4096
        val first = (max / chunk) + 1
        val data  = s"${Integer.toHexString(chunk)}\r\n${"x" * chunk}\r\n"
        assert(write(out, head + data * first))
        // B16b-1: no Undertow chunked limit is set (work order 14), so our own bounded read stops
        // at max-body-bytes + 1 and the refusal is always the typed 413 with `Connection: close`.
        // A closed connection without a response, or no response at all, fails this test.
        val refused = response(in)
        assertEquals(refused.map(_.status), Some(413), "no typed 413: the connection was cut")
        val r = refused.get
        assertEquals(ujson.read(r.body)("error")("code").str, "PAYLOAD_TOO_LARGE")
        assert(ujson.read(r.body)("error")("requestId").str.nonEmpty, r)
        assertEquals(
          r.headers.get("connection").map(_.toLowerCase(java.util.Locale.ROOT)),
          Some("close"),
          r
        )
        // The rest of the body and a next request: never answered as a request of their own.
        val sent = write(out, data * 4 + "0\r\n\r\n") && write(out, next)
        assertNoDesync(if sent then response(in) else None)
      }
    }
  }

  test("C02-2: an oversized chunked body is the typed 413 with IDs, then Connection: close") {
    withServer { port =>
      withSocket(port) { (in, out) =>
        val head = s"POST /v1/query HTTP/1.1\r\nHost: localhost:$port\r\n" +
          s"$KeyHeader: $ApiKeyValue\r\nContent-Type: application/json\r\n" +
          "X-Request-Id: req-chunked\r\nTransfer-Encoding: chunked\r\n\r\n"
        val chunk = 1024
        val data  = s"${Integer.toHexString(chunk)}\r\n${"x" * chunk}\r\n"
        val sent  = write(out, head + data * (max / chunk + 4) + "0\r\n\r\n")
        assert(sent)
        val refused = response(in)
        assertEquals(refused.map(_.status), Some(413), "no response: the connection was cut")
        val r   = refused.get
        val err = ujson.read(r.body)("error")
        assertEquals(err("code").str, "PAYLOAD_TOO_LARGE")
        assertEquals(err("requestId").str, "req-chunked")
        assert(err("traceId").str.nonEmpty)
        assertEquals(r.headers.get("x-request-id"), Some("req-chunked"))
        assertEquals(
          r.headers.get("connection").map(_.toLowerCase(java.util.Locale.ROOT)),
          Some("close")
        )
      }
    }
  }

  test("an unauthenticated POST is 401 without waiting for its body, and closes the connection") {
    withServer { port =>
      withSocket(port) { (in, out) =>
        val head = s"POST /v1/query HTTP/1.1\r\nHost: localhost:$port\r\n" +
          "Content-Type: application/json\r\nContent-Length: 1000\r\n\r\n"
        assert(write(out, head + "{" * 10))
        val t0      = System.nanoTime()
        val refused = response(in)
        val ms      = (System.nanoTime() - t0) / 1000000L
        assertEquals(refused.map(_.status), Some(401), refused)
        assert(ms < 3000, s"the 401 waited $ms ms for the body")
        assertEquals(
          refused.flatMap(_.headers.get("connection")).map(_.toLowerCase(java.util.Locale.ROOT)),
          Some("close"),
          "the unread body must not stay on a kept-alive connection"
        )
      }
    }
  }

  // ------------------------------------------------------------------ read timeout (ruling 10c)

  private val ReadMs = 500L

  private def withTimedServer(h: Harness = harness())(f: Int => Unit): Unit =
    val server = HttpServer.start(h.app, "127.0.0.1", 0, 4, max.toLong, ReadMs)
    try f(server.port)
    finally
      server.stop()
      h.close()

  // What the client sees next: a response, the server closing the connection (EOF or reset), or
  // nothing at all within the client's own wait (`ClientWaited`, the failure these tests catch).
  enum Next:
    case Answered(r: Raw)
    case Closed
    case ClientWaited

  private def outcome(in: BufferedInputStream): Next =
    try
      in.mark(1)
      if in.read() < 0 then Next.Closed
      else
        in.reset()
        response(in).fold(Next.Closed)(Next.Answered(_))
    catch
      case _: java.net.SocketTimeoutException => Next.ClientWaited
      case _: IOException                     => Next.Closed

  // A raw socket whose own read wait (8 s) is far beyond the server's read timeout.
  private def timedSocket(port: Int)(f: (BufferedInputStream, OutputStream) => Unit): Unit =
    val s = Socket()
    try
      s.connect(InetSocketAddress("127.0.0.1", port), 5000)
      s.setSoTimeout(8000)
      f(BufferedInputStream(s.getInputStream), s.getOutputStream)
    finally s.close()

  private def millisSince(t0: Long): Long = (System.nanoTime() - t0) / 1000000L

  private def chunkedHead(port: Int, key: Boolean): String =
    s"POST /v1/query HTTP/1.1\r\nHost: localhost:$port\r\n" +
      (if key then s"$KeyHeader: $ApiKeyValue\r\n" else "") +
      "Content-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\n"

  test("C02-3: an authenticated chunked upload that stalls is cut off within the read timeout") {
    withTimedServer() { port =>
      timedSocket(port) { (in, out) =>
        // one complete chunk, then the start of a second that never finishes
        assert(write(out, chunkedHead(port, key = true) + "5\r\n{\"q\":\r\n40\r\nabc"))
        val t0 = System.nanoTime()
        val n  = outcome(in)
        val ms = millisSince(t0)
        n match
          case Next.ClientWaited => fail(s"the stalled upload held the connection for $ms ms")
          case Next.Answered(r)  =>
            // a response can only be the typed timeout, and it closes the connection
            assertEquals(r.status, 408, r.toString)
            assertEquals(ujson.read(r.body)("error")("code").str, "REQUEST_TIMEOUT")
          case Next.Closed => ()
        assert(ms < ReadMs + 2500, s"cut off after $ms ms (read timeout $ReadMs ms)")
      }
    }
  }

  // A regression guard, not a fails-without test: with this Undertow version the connection is
  // closed after the `Connection: close` 401 even without the read timeout (checked in work order
  // 27 by removing the timeout options; B16a-4 inferred an unbounded drain).
  test("B16a-4: an unauthenticated unterminated chunked upload is answered 401, then closed") {
    withTimedServer() { port =>
      timedSocket(port) { (in, out) =>
        assert(write(out, chunkedHead(port, key = false) + "40\r\nabc"))
        val refused = response(in)
        assertEquals(refused.map(_.status), Some(401), refused)
        assertEquals(
          refused.flatMap(_.headers.get("connection")).map(_.toLowerCase(java.util.Locale.ROOT)),
          Some("close")
        )
        val t0 = System.nanoTime()
        val n  = outcome(in)
        val ms = millisSince(t0)
        assertEquals(n, Next.Closed, s"after the 401 the connection stayed open for $ms ms")
        assert(ms < ReadMs + 2500, s"closed after $ms ms (read timeout $ReadMs ms)")
      }
    }
  }

  test("C02-3: a body that keeps trickling is the typed 408 REQUEST_TIMEOUT with IDs, then close") {
    withTimedServer() { port =>
      timedSocket(port) { (in, out) =>
        val head = s"POST /v1/query HTTP/1.1\r\nHost: localhost:$port\r\n" +
          s"$KeyHeader: $ApiKeyValue\r\nContent-Type: application/json\r\n" +
          "X-Request-Id: req-trickle\r\nTransfer-Encoding: chunked\r\n\r\n"
        assert(write(out, head))
        // one byte every 100 ms, each read well inside the read timeout, for up to 6 s in total
        val t0      = System.nanoTime()
        var writing = true
        while writing && millisSince(t0) < 6000L do
          writing = write(out, "1\r\n \r\n") && in.available() == 0
          Thread.sleep(100)
        val n  = outcome(in)
        val ms = millisSince(t0)
        n match
          case Next.Answered(r) =>
            assertEquals(r.status, 408, r.toString)
            val err = ujson.read(r.body)("error")
            assertEquals(err("code").str, "REQUEST_TIMEOUT")
            assertEquals(err("requestId").str, "req-trickle")
            assert(err("traceId").str.nonEmpty)
            assertEquals(
              r.headers.get("connection").map(_.toLowerCase(java.util.Locale.ROOT)),
              Some("close")
            )
          case other => fail(s"no typed 408 after $ms ms: $other")
        assert(ms < 2 * ReadMs + 2500, s"the trickling body was read for $ms ms")
      }
    }
  }

  test("C02-3: the read timeout does not cut a request whose handling takes longer than it") {
    val h = harness()
    h.reads.delayMillis = 150L
    withTimedServer(h) { port =>
      timedSocket(port) { (in, out) =>
        val body = queryBody("sync")
        val head = s"POST /v1/query HTTP/1.1\r\nHost: localhost:$port\r\n" +
          s"$KeyHeader: $ApiKeyValue\r\nContent-Type: application/json\r\n" +
          s"Content-Length: ${body.length}\r\n\r\n"
        val t0 = System.nanoTime()
        assert(write(out, head + body))
        val ok = outcome(in)
        val ms = millisSince(t0)
        assert(ms > ReadMs, s"the request took only $ms ms; the fixture must be slower")
        ok match
          case Next.Answered(r) => assertEquals(r.status, 200, r.toString)
          case other            => fail(s"the request was cut while it was handled: $other")
      }
    }
  }

  test("a body within the bound keeps the connection alive for the next request") {
    withServer { port =>
      withSocket(port) { (in, out) =>
        val body = queryBody("sync")
        val head = s"POST /v1/query HTTP/1.1\r\nHost: localhost:$port\r\n" +
          s"$KeyHeader: $ApiKeyValue\r\nContent-Type: application/json\r\n" +
          s"Idempotency-Key: transport-1\r\nContent-Length: ${body.length}\r\n\r\n"
        assert(write(out, head + body))
        val ok = response(in)
        assertEquals(ok.map(_.status), Some(200), ok)
        assert(write(out, next))
        val nf = response(in)
        assertEquals(nf.map(_.status), Some(404), nf)
      }
    }
  }
