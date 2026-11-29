package com.odicut.mcp

import org.json.JSONObject
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/** Single-client, opt-in, loopback-only MCP Streamable HTTP server. */
class LocalMcpServer(private val execute: (String, JSONObject) -> String) {
    @Volatile private var socket: ServerSocket? = null
    @Volatile private var running = false
    private var session: String? = null
    private var initialized = false
    var token: String = ""; private set
    val port = 8765
    fun start() {
        check(!running) { "Server already running" }
        token = randomHex()
        val server = ServerSocket(port, 4, InetAddress.getByName("127.0.0.1"))
        socket = server; session = null; initialized = false; running = true
        Thread({
            while (running && socket === server) {
                try { server.accept().use { client -> client.soTimeout = 5000; serve(client) } }
                catch (_: Exception) { /* malformed request, timeout, or server stopped */ }
            }
        }, "OdiCut-MCP").apply { isDaemon = true; start() }
    }
    fun stop() { running = false; try { socket?.close() } catch (_: Exception) {}; socket = null; session = null; initialized = false; token = "" }
    private fun randomHex(): String = ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun line(input: InputStream): String {
        val bytes = ArrayList<Byte>()
        while (bytes.size < 8192) {
            val b = input.read(); if (b < 0) throw IllegalArgumentException("truncated")
            if (b == 10) return bytes.toByteArray().toString(Charsets.US_ASCII).trimEnd('\r')
            bytes.add(b.toByte())
        }
        throw IllegalArgumentException("header too long")
    }
    private fun serve(client: Socket) {
        val input = client.getInputStream(); val start = line(input).split(" ")
        if (start.size != 3 || start[1] != "/mcp") { send(client, 404, "Not Found"); return }
        val headers = mutableMapOf<String, String>(); var bytes = 0
        while (true) {
            val h = line(input); bytes += h.length; if (bytes > 16384) throw IllegalArgumentException("headers too large")
            if (h.isEmpty()) break
            val at = h.indexOf(':'); if (at <= 0) throw IllegalArgumentException("bad header")
            val key = h.substring(0, at).lowercase(Locale.US)
            if (headers.containsKey(key)) throw IllegalArgumentException("duplicate header")
            headers[key] = h.substring(at + 1).trim()
        }
        val host = headers["host"]?.lowercase(Locale.US)
        if (host !in setOf("127.0.0.1:$port", "localhost:$port")) { send(client, 403, "Forbidden"); return }
        if (headers.containsKey("origin")) { send(client, 403, "Forbidden"); return }
        val expected = "Bearer $token".toByteArray(Charsets.UTF_8)
        val supplied = (headers["authorization"] ?: "").toByteArray(Charsets.UTF_8)
        if (!MessageDigest.isEqual(expected, supplied)) { send(client, 401, "Unauthorized"); return }
        if (start[0] == "DELETE") {
            if (session == null || headers["mcp-session-id"] != session) { send(client, 404, "Not Found"); return }
            session = null; initialized = false; send(client, 200, "OK"); return
        }
        if (start[0] != "POST") { send(client, 405, "Method Not Allowed"); return }
        if (headers["transfer-encoding"] != null || !headers["content-type"].orEmpty().lowercase(Locale.US).startsWith("application/json")) { send(client, 400, "Bad Request"); return }
        val length = headers["content-length"]?.toIntOrNull() ?: -1
        if (length !in 1..65536) { send(client, 413, "Payload Too Large"); return }
        val data = ByteArray(length); var offset = 0
        while (offset < length) { val n = input.read(data, offset, length - offset); if (n < 0) throw IllegalArgumentException("truncated"); offset += n }
        val request = try { JSONObject(String(data, Charsets.UTF_8)) } catch (_: Exception) { send(client, 400, "Bad Request"); return }
        val method = request.optString("method")
        if (method != "initialize" && headers["mcp-protocol-version"] != null && headers["mcp-protocol-version"] != "2025-03-26") { send(client, 400, "Bad Request"); return }
        if (method == "initialize") {
            if (session != null) { send(client, 409, "Conflict"); return }
            if (!request.has("id")) { send(client, 400, "Bad Request"); return }
            session = randomHex(); initialized = false
        } else if (session == null || headers["mcp-session-id"] != session) { send(client, 404, "Not Found"); return }
        else if (method == "notifications/initialized") initialized = true
        else if (!initialized) { send(client, 400, "Bad Request"); return }
        val result = McpProtocol(execute).handle(request)
        if (result == null) send(client, 202, "Accepted") else send(client, 200, "OK", result.toString(), if (method == "initialize") session else null)
    }
    private fun send(client: Socket, status: Int, message: String, body: String = "", sessionId: String? = null) {
        val data = body.toByteArray(Charsets.UTF_8)
        val headers = "HTTP/1.1 $status $message\r\nContent-Length: ${data.size}\r\nContent-Type: application/json\r\nConnection: close\r\n" + (sessionId?.let { "Mcp-Session-Id: $it\r\n" } ?: "") + "\r\n"
        client.getOutputStream().write(headers.toByteArray(Charsets.US_ASCII)); client.getOutputStream().write(data); client.getOutputStream().flush()
    }
}
