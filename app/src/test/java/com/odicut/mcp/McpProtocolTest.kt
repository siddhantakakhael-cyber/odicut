package com.odicut.mcp

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class McpProtocolTest {
    @Test fun initializeAndListTools() {
        val p = McpProtocol { _, _ -> "ok" }
        val init = p.handle(JSONObject("""{"jsonrpc":"2.0","id":1,"method":"initialize"}"""))!!
        assertEquals("2025-03-26", init.getJSONObject("result").getString("protocolVersion"))
        val list = p.handle(JSONObject("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}"""))!!
        assertEquals(4, list.getJSONObject("result").getJSONArray("tools").length())
        assertNull(p.handle(JSONObject("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")))
    }
    @Test fun toolCallsAndErrors() {
        val p = McpProtocol { name, args -> "$name:${args.getString("text")}" }
        val call = p.handle(JSONObject("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"set_caption","arguments":{"text":"hi"}}}"""))!!
        assertEquals("set_caption:hi", call.getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text"))
        val error = p.handle(JSONObject("""{"jsonrpc":"2.0","id":4,"method":"bad"}"""))!!
        assertEquals(-32601, error.getJSONObject("error").getInt("code"))
    }
}
