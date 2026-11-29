package com.odicut.mcp

import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

class LocalMcpServerTest {
    @Test fun loopbackAuthAndSessionLifecycle() {
        val server = LocalMcpServer { _, _ -> "done" }
        server.start()
        try {
            fun request(method: String, body: String?, token: String?, session: String? = null, origin: String? = null): Pair<Int, String?> {
                val conn = URL("http://127.0.0.1:8765/mcp").openConnection() as HttpURLConnection
                conn.requestMethod = method; conn.connectTimeout = 3000; conn.readTimeout = 3000
                if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
                if (session != null) conn.setRequestProperty("Mcp-Session-Id", session)
                if (origin != null) conn.setRequestProperty("Origin", origin)
                if (body != null) { conn.doOutput = true; conn.setRequestProperty("Content-Type", "application/json"); conn.outputStream.use { it.write(body.toByteArray()) } }
                return Pair(conn.responseCode, conn.getHeaderField("Mcp-Session-Id")).also { conn.disconnect() }
            }
            val init = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}"""
            assertEquals(401, request("POST", init, "wrong").first)
            java.net.Socket("127.0.0.1", 8765).use { socket ->
                socket.soTimeout = 3000
                val bytes = init.toByteArray()
                val headers = "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:8765\r\nAuthorization: Bearer ${server.token}\r\nOrigin: https://example.com\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\n\r\n"
                socket.getOutputStream().write(headers.toByteArray()); socket.getOutputStream().write(bytes); socket.getOutputStream().flush()
                val statusLine = socket.getInputStream().bufferedReader().readLine()
                assertTrue(statusLine, statusLine.startsWith("HTTP/1.1 403"))
            }
            val (status, session) = request("POST", init, server.token)
            assertEquals(200, status); assertNotNull(session)
            assertEquals(404, request("POST", "{}", server.token, "bad").first)
            assertEquals(202, request("POST", """{"jsonrpc":"2.0","method":"notifications/initialized"}""", server.token, session).first)
            assertEquals(200, request("POST", """{"jsonrpc":"2.0","id":2,"method":"tools/list"}""", server.token, session).first)
            assertEquals(200, request("DELETE", null, server.token, session).first)
            assertEquals(404, request("POST", "{}", server.token, session).first)
        } finally { server.stop() }
    }
}
