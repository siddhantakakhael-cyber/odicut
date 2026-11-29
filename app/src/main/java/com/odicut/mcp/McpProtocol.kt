package com.odicut.mcp

import org.json.JSONArray
import org.json.JSONObject

/** A deliberately small MCP 2025-03-26 tools-only JSON-RPC implementation. */
class McpProtocol(private val execute: (String, JSONObject) -> String) {
    fun handle(request: JSONObject): JSONObject? {
        val id = request.opt("id")
        val hasId = request.has("id") && id != JSONObject.NULL
        fun response(value: JSONObject) = JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL).put("result", value)
        fun error(code: Int, message: String) = JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL).put("error", JSONObject().put("code", code).put("message", message))
        if (request.optString("jsonrpc") != "2.0" || request.optString("method").isEmpty()) return error(-32600, "Invalid Request")
        val method = request.optString("method")
        if (!hasId) return null // notifications do not get JSON-RPC responses
        return when (method) {
            "initialize" -> response(JSONObject().put("protocolVersion", "2025-03-26").put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false))).put("serverInfo", JSONObject().put("name", "OdiCut").put("version", "0.1.0")))
            "ping" -> response(JSONObject())
            "tools/list" -> response(JSONObject().put("tools", tools()))
            "tools/call" -> {
                val params = request.optJSONObject("params") ?: JSONObject()
                val name = params.optString("name")
                if (name !in setOf("get_project", "set_caption", "set_clip_speed", "set_clip_volume")) return error(-32602, "Unknown tool")
                val result = try { Pair(execute(name, params.optJSONObject("arguments") ?: JSONObject()), false) } catch (e: Exception) { Pair(e.message ?: "Tool failed", true) }
                response(JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", result.first))).put("isError", result.second))
            }
            else -> error(-32601, "Method not found")
        }
    }
    private fun tools(): JSONArray {
        fun schema(properties: JSONObject, required: JSONArray = JSONArray()) = JSONObject().put("type", "object").put("properties", properties).put("required", required).put("additionalProperties", false)
        fun property(type: String, description: String) = JSONObject().put("type", type).put("description", description)
        return JSONArray()
            .put(JSONObject().put("name", "get_project").put("description", "Read the current project summary, without media contents or paths.").put("inputSchema", schema(JSONObject())))
            .put(JSONObject().put("name", "set_caption").put("description", "Set the global static text overlay (empty clears it).").put("inputSchema", schema(JSONObject().put("text", property("string", "Caption, maximum 500 characters")), JSONArray().put("text"))))
            .put(JSONObject().put("name", "set_clip_speed").put("description", "Set speed of a clip by zero-based index.").put("inputSchema", schema(JSONObject().put("index", property("integer", "Zero-based clip index")).put("speed", JSONObject().put("type", "number").put("enum", JSONArray(listOf(0.5, 1, 1.5, 2)))), JSONArray().put("index").put("speed"))))
            .put(JSONObject().put("name", "set_clip_volume").put("description", "Set clip volume and mute by zero-based index.").put("inputSchema", schema(JSONObject().put("index", property("integer", "Zero-based clip index")).put("volume", JSONObject().put("type", "number").put("minimum", 0).put("maximum", 1)).put("muted", property("boolean", "Mute audio")), JSONArray().put("index").put("volume").put("muted"))))
    }
}
