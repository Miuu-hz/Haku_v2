package com.bbpillow.haku.platform.network

import android.util.Log
import com.bbpillow.haku.network.external.ExternalOutcome
import com.bbpillow.haku.network.external.ExternalToolArgs
import com.bbpillow.haku.network.external.ExternalToolOutput
import com.bbpillow.haku.network.external.LanIpPolicy
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** One parsed HTTP response, written by [ExternalMcpHttpServer] with `Connection: close`. */
class McpHttpResponse(val status: Int, val body: String = "", val headers: Map<String, String> = emptyMap())

/**
 * Local MCP server (Streamable HTTP, JSON response mode, no SSE) so Haku Desktop (or `adb forward` in debug builds)
 * can reach Haku's external memory tools. Transport only: JSON-RPC in, [callTool] (the gateway), JSON-RPC out.
 *
 * Security: binds only to a validated private LAN IPv4 (or `127.0.0.1` when [allowLoopback] is true), rejects
 * non-private peer source IPs before reading any request bytes, requires `Authorization: Bearer <token>` (256-bit
 * random per [start], RAM-only, compared in constant time), and rejects foreign browser `Origin`s with 403.
 * Plain HTTP over private LAN is an explicit accepted tradeoff for phase 1 (transport encryption is a later phase).
 * Tokens, IP addresses, queries, and note bodies are never logged: only method, tool, outcome, duration, and sizes.
 *
 * [callTool] is blocking and must hop onto the DB thread itself (the SQLite connection is not thread-safe).
 */
class ExternalMcpHttpServer {
  @Volatile private var socket: ServerSocket? = null
  @Volatile private var executor: java.util.concurrent.ExecutorService? = null

  val running: Boolean get() = socket?.isClosed == false

  /**
   * Starts (restarts, if running) on [bindAddress]:[port] (`0` = any free port).
   * Returns the fresh 256-bit random hex bearer token and the bound port.
   */
  @Synchronized
  fun start(
    port: Int,
    versionName: String,
    bindAddress: InetAddress = InetAddress.getByName("127.0.0.1"),
    allowLoopback: Boolean = true,
    onActivity: () -> Unit = {},
    callTool: (String, ExternalToolArgs) -> ExternalToolOutput,
  ): Pair<String, Int> {
    require(bindAddress is Inet4Address && LanIpPolicy.isValidBindIpv4(bindAddress.address, allowLoopback)) {
      "refused non-private bind address"
    }
    stop()
    val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
    val token = bytes.joinToString("") { "%02x".format(it) }
    val server = ServerSocket(port, 8, bindAddress)
    // Bounded queue: a LAN host opening many idle sockets gets refused instead of starving Desktop and consent.
    val pool = ThreadPoolExecutor(
      MAX_CONNECTIONS, MAX_CONNECTIONS, 0L, TimeUnit.MILLISECONDS,
      ArrayBlockingQueue(MAX_CONNECTIONS),
      ThreadFactory { r -> Thread(r, "HakuMcpConn").apply { isDaemon = true } },
    )
    socket = server
    executor = pool
    Thread({
      while (!server.isClosed) {
        val client = try { server.accept() } catch (_: java.io.IOException) { break }
        val peer = client.inetAddress
        if (!ExternalMcpProtocol.isAllowedPeer(peer, allowLoopback)) {
          runCatching { client.close() } // never queue a socket from outside the private LAN
          continue
        }
        runCatching { client.soTimeout = READ_TIMEOUT_MS }
        try {
          pool.execute { serve(client, token, versionName, allowLoopback, onActivity, callTool) }
        } catch (_: Exception) {
          runCatching { client.close() }
        }
      }
    }, "HakuMcpAccept").apply { isDaemon = true }.start()
    Log.i(TAG, "listening port=${server.localPort} loopback=$allowLoopback")
    return token to server.localPort
  }

  @Synchronized
  fun stop() {
    runCatching { socket?.close() }
    executor?.shutdownNow()
    socket = null
    executor = null
  }

  private fun serve(
    client: Socket,
    token: String,
    versionName: String,
    allowLoopback: Boolean,
    onActivity: () -> Unit,
    callTool: (String, ExternalToolArgs) -> ExternalToolOutput,
  ) {
    client.use { c ->
      val response = try {
        c.soTimeout = READ_TIMEOUT_MS
        val peer = c.inetAddress
        if (!ExternalMcpProtocol.isAllowedPeer(peer, allowLoopback)) {
          McpHttpResponse(403, "forbidden peer")
        } else {
          readAndHandle(c, token, versionName, onActivity, callTool)
        }
      } catch (_: SocketTimeoutException) {
        McpHttpResponse(408, "request timeout")
      } catch (t: Throwable) {
        Log.w(TAG, "request failed: ${t.javaClass.simpleName}")
        McpHttpResponse(400, "bad request")
      }
      try { write(c, response) } catch (_: java.io.IOException) {}
    }
  }

  private fun readAndHandle(
    c: Socket,
    token: String,
    versionName: String,
    onActivity: () -> Unit,
    callTool: (String, ExternalToolArgs) -> ExternalToolOutput,
  ): McpHttpResponse {
    val input = BufferedInputStream(c.getInputStream())
    val deadline = System.currentTimeMillis() + TOTAL_TIMEOUT_MS
    val head = readHeaderBlock(input, deadline) ?: return McpHttpResponse(431, "headers too large")
    val lines = head.split("\r\n")
    val request = lines.first().split(' ')
    if (request.size < 3) return McpHttpResponse(400, "bad request line")
    val headers = HashMap<String, String>()
    for (line in lines.drop(1)) {
      val i = line.indexOf(':')
      if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
    }
    val method = request[0]
    val path = request[1].substringBefore('?')
    // Gate everything that needs no body first, so an unauthenticated peer never makes us read a body.
    val early = ExternalMcpProtocol.checkRequestLine(method, path, headers, token)
    if (early != null) return early
    onActivity()
    var body = ByteArray(0)
    if (method == "POST") {
      if ("transfer-encoding" in headers) return McpHttpResponse(411, "Content-Length required, chunked is not supported")
      val len = headers["content-length"]?.toIntOrNull() ?: return McpHttpResponse(411, "Content-Length required")
      if (len < 0) return McpHttpResponse(400, "bad Content-Length")
      if (len > MAX_BODY) return McpHttpResponse(413, "body too large")
      body = readExactly(input, len, deadline)
    }
    val t0 = System.currentTimeMillis()
    val response = ExternalMcpProtocol.handle(
      method = method,
      path = path,
      headers = headers,
      body = body,
      token = token,
      versionName = versionName,
      callTool = callTool,
      onToolCallLogged = { tool, outcome, chars ->
        Log.i(TAG, "tools/call tool=$tool outcome=$outcome chars=$chars ms=${System.currentTimeMillis() - t0}")
        if (outcome == ExternalOutcome.NEEDS_CONSENT) Log.i(TAG, "consent pending")
      },
    )
    if (response.headers.containsKey("Mcp-Session-Id")) {
      Log.i(TAG, "initialize")
    }
    return response
  }

  /** Reads up to the blank line ending the header block, at most [MAX_HEADERS] bytes. Null = too large. */
  private fun readHeaderBlock(input: BufferedInputStream, deadline: Long): String? {
    val buf = ByteArrayOutputStream()
    var tail = 0
    while (true) {
      if (System.currentTimeMillis() > deadline) throw SocketTimeoutException()
      val b = input.read()
      if (b < 0) throw java.io.EOFException()
      buf.write(b)
      if (buf.size() > MAX_HEADERS) return null
      tail = when {
        b == '\r'.code && (tail == 0 || tail == 2) -> tail + 1
        b == '\n'.code && (tail == 1 || tail == 3) -> tail + 1
        else -> if (b == '\r'.code) 1 else 0
      }
      if (tail == 4) break
    }
    return String(buf.toByteArray(), Charsets.ISO_8859_1).removeSuffix("\r\n\r\n")
  }

  private fun readExactly(input: BufferedInputStream, len: Int, deadline: Long): ByteArray {
    val out = ByteArray(len)
    var n = 0
    while (n < len) {
      if (System.currentTimeMillis() > deadline) throw SocketTimeoutException()
      val r = input.read(out, n, len - n)
      if (r < 0) throw java.io.EOFException()
      n += r
    }
    return out
  }

  private fun write(c: Socket, r: McpHttpResponse) {
    val bytes = r.body.toByteArray(Charsets.UTF_8)
    val head = StringBuilder("HTTP/1.1 ${r.status} ${reason(r.status)}\r\n")
    if (bytes.isNotEmpty()) head.append("Content-Type: ").append(if (r.body.startsWith("{")) "application/json" else "text/plain; charset=utf-8").append("\r\n")
    for ((k, v) in r.headers) head.append(k).append(": ").append(v).append("\r\n")
    head.append("Content-Length: ").append(bytes.size).append("\r\nConnection: close\r\n\r\n")
    val out = c.getOutputStream()
    out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
    out.write(bytes)
    out.flush()
  }

  private fun reason(status: Int) = when (status) {
    200 -> "OK"; 202 -> "Accepted"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"
    404 -> "Not Found"; 405 -> "Method Not Allowed"; 408 -> "Request Timeout"; 411 -> "Length Required"
    413 -> "Payload Too Large"; 431 -> "Request Header Fields Too Large"; else -> "Error"
  }

  private companion object {
    const val TAG = "HakuMcpServer"
    const val MAX_BODY = 256 * 1024
    const val MAX_HEADERS = 16 * 1024
    const val READ_TIMEOUT_MS = 10_000
    const val TOTAL_TIMEOUT_MS = 15_000L
    const val MAX_CONNECTIONS = 8
  }
}
