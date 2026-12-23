package com.advnotes.app

import com.advnotes.app.ai.AiTool
import com.advnotes.app.ai.AnthropicClient
import com.advnotes.app.ai.ChatMessage
import com.advnotes.app.ai.OpenAiChatClient
import com.advnotes.app.ai.ToolEvent
import com.advnotes.app.ai.ToolResult
import com.advnotes.app.ai.VisionRequest
import com.advnotes.app.mcp.McpClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread

/** Replies to POSTs with scripted responses in order and records what was sent. */
private class ScriptedServer(private val replies: List<Pair<String, String>>, private val headers: List<String> = emptyList()) : AutoCloseable {
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val url get() = "http://127.0.0.1:${server.localPort}/"
    val bodies: MutableList<String> = Collections.synchronizedList(ArrayList())
    val requestHeaders: MutableList<Map<String, String>> = Collections.synchronizedList(ArrayList())
    val paths: MutableList<String> = Collections.synchronizedList(ArrayList())
    private var n = 0

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { c ->
                    val inp = c.getInputStream()
                    fun line(): String { val sb = StringBuilder(); while (true) { val b = inp.read(); if (b < 0 || b == '\n'.code) break; if (b != '\r'.code) sb.append(b.toChar()) }; return sb.toString() }
                    paths += line().split(' ').getOrElse(1) { "" }
                    val h = HashMap<String, String>()
                    while (true) { val l = line(); if (l.isEmpty()) break; val i = l.indexOf(':'); if (i > 0) h[l.substring(0, i).lowercase()] = l.substring(i + 1).trim() }
                    val len = h["content-length"]?.toInt() ?: 0
                    val body = String(inp.readNBytes(len))
                    bodies += body; requestHeaders += h
                    val (type, text) = replies.getOrElse(n) { "application/json" to "{}" }
                    val extra = headers.getOrNull(n)?.let { "$it\r\n" }.orEmpty()
                    n++
                    val bytes = text.toByteArray()
                    c.getOutputStream().apply {
                        write("HTTP/1.1 ${if (text.isEmpty()) "202 Accepted" else "200 OK"}\r\nContent-Type: $type\r\n${extra}Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(bytes); flush()
                    }
                }
            }
        }
    }
    override fun close() = server.close()
}

private fun sse(vararg events: String) = events.joinToString("") { "data: $it\n\n" }

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class ToolCallingTest {
    private val events = ArrayList<ToolEvent>()
    private val python = AiTool("run_python", "Run Python", buildJsonObject { put("type", "object") }, "Python") { args ->
        assertEquals("print(2**10)", args["code"]!!.jsonPrimitive.content)
        ToolResult("1024")
    }
    private fun request() = VisionRequest("sys", listOf(ChatMessage(true, "What is 2^10?")), listOf(python), onTool = { events += it })

    /** Gemini goes through Google's OpenAI-compatible endpoint with the AI Studio key, and lists only chat models. */
    @Test fun geminiListsModelsAndAnswers() = runBlocking {
        com.advnotes.app.data.SettingsStore.secretsOverride = { it.getSharedPreferences("test-secrets", 0) }
        val app = AdvNotesApp.instance
        val list = """{"models":[
            {"name":"models/gemini-4-neon","displayName":"Gemini Neon","inputTokenLimit":1048576,"supportedGenerationMethods":["generateContent","countTokens"]},
            {"name":"models/gemini-helium","displayName":"Gemini Helium","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-embedding-001","displayName":"Embedding","supportedGenerationMethods":["embedContent"]},
            {"name":"models/gemini-4-neon-tts","displayName":"Neon TTS","supportedGenerationMethods":["generateContent"]},
            {"name":"models/imagen-5","displayName":"Imagen","supportedGenerationMethods":["predict"]}]}"""
        ScriptedServer(listOf("application/json" to list, "text/event-stream" to sse(
            """{"choices":[{"delta":{"content":"ACTION: "}}]}""", """{"choices":[{"delta":{"content":"TICK"},"finish_reason":"stop"}]}""", "[DONE]"))).use { s ->
            val old = com.advnotes.app.ai.Gemini.base
            com.advnotes.app.ai.Gemini.base = s.url.trimEnd('/') + "/v1beta"
            try {
                app.settings.setApiKey(com.advnotes.app.data.ProviderType.GEMINI, "AIza-test")
                val models = com.advnotes.app.ai.AiClients.listModels(com.advnotes.app.data.ProviderType.GEMINI, app.settings)
                assertEquals(listOf("gemini-4-neon", "gemini-helium"), models.map { it.id })
                assertEquals("Gemini Neon", models[0].name); assertEquals(3.0, models[0].inputPerM!!, 0.0); assertEquals(1048576L, models[0].contextLength)
                assertEquals("AIza-test", s.requestHeaders[0]["x-goog-api-key"])
                app.settings.setModel(com.advnotes.app.data.ProviderType.GEMINI, "gemini-4-neon")
                app.settings.update { it.copy(provider = com.advnotes.app.data.ProviderType.GEMINI, aiEnabled = true) }
                val reply = app.ai().complete(VisionRequest("rules", listOf(ChatMessage(true, "circled", listOf(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))))) ) {}
                assertEquals("ACTION: TICK", reply)
                assertEquals("/v1beta/openai/chat/completions", s.paths[1])
                assertEquals("Bearer AIza-test", s.requestHeaders[1]["authorization"])
                val body = Json.parseToJsonElement(s.bodies[1]).jsonObject
                assertEquals("gemini-4-neon", body["model"]!!.jsonPrimitive.content)
                assertEquals("32000", body["max_tokens"]!!.jsonPrimitive.content)
                assertTrue(s.bodies[1].contains("data:image/png;base64,"))
            } finally { com.advnotes.app.ai.Gemini.base = old; app.settings.update { it.copy(provider = com.advnotes.app.data.ProviderType.OPENAI) } }
        }
    }

    @Test fun anthropicRunsToolAndAnswers() = runBlocking {
        ScriptedServer(listOf(
            "text/event-stream" to sse(
                """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Let me compute."}}""",
                """{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"tu_1","name":"run_python","input":{}}}""",
                """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"code\": \"print(2"}}""",
                """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"**10)\"}"}}""",
                """{"type":"message_delta","delta":{"stop_reason":"tool_use"}}""",
            ),
            "text/event-stream" to sse(
                """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"2^10 = 1024."}}""",
                """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""",
            ),
        )).use { s ->
            var shown = ""
            val answer = AnthropicClient(s.url, "k", "claude-test", official = false).complete(request()) { shown = it }
            assertEquals("2^10 = 1024.", answer)
            assertTrue("earlier text stays on screen: $shown", shown.startsWith("Let me compute.") && shown.endsWith("2^10 = 1024."))
            val second = Json.parseToJsonElement(s.bodies[1]).jsonObject
            val msgs = second["messages"]!!.jsonArray
            val use = msgs[1].jsonObject["content"]!!.jsonArray.map { it.jsonObject }.first { it["type"]!!.jsonPrimitive.content == "tool_use" }
            assertEquals("print(2**10)", use["input"]!!.jsonObject["code"]!!.jsonPrimitive.content)
            val res = msgs[2].jsonObject["content"]!!.jsonArray[0].jsonObject
            assertEquals("tool_result", res["type"]!!.jsonPrimitive.content)
            assertEquals("tu_1", res["tool_use_id"]!!.jsonPrimitive.content)
            assertEquals("1024", res["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
            assertTrue(Json.parseToJsonElement(s.bodies[0]).jsonObject["tools"] is JsonArray)
            assertEquals(2, events.size)
        }
    }

    @Test fun openAiRunsToolAndAnswers() = runBlocking {
        ScriptedServer(listOf(
            "text/event-stream" to sse(
                """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_7","type":"function","function":{"name":"run_python","arguments":"{\"code\":"}}]}}]}""",
                """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"print(2**10)\"}"}}]}}]}""",
                """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
                "[DONE]",
            ),
            "text/event-stream" to sse("""{"choices":[{"delta":{"content":"It is 1024."}}]}""", "[DONE]"),
        )).use { s ->
            val answer = OpenAiChatClient(s.url, "k", "gpt-test", official = false).complete(request()) {}
            assertEquals("It is 1024.", answer)
            val msgs = Json.parseToJsonElement(s.bodies[1]).jsonObject["messages"]!!.jsonArray.map { it.jsonObject }
            val call = msgs.first { it["role"]!!.jsonPrimitive.content == "assistant" }["tool_calls"]!!.jsonArray[0].jsonObject
            assertEquals("call_7", call["id"]!!.jsonPrimitive.content)
            val tool = msgs.first { it["role"]!!.jsonPrimitive.content == "tool" }
            assertEquals("call_7", tool["tool_call_id"]!!.jsonPrimitive.content)
            assertEquals("1024", tool["content"]!!.jsonPrimitive.content)
        }
    }

    /** Gemini's signature on a tool call must go back with it, or the next round is refused with HTTP 400. */
    @Test fun geminiThoughtSignatureGoesBack() = runBlocking {
        ScriptedServer(listOf(
            "text/event-stream" to sse(
                """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_g","type":"function","extra_content":{"google":{"thought_signature":"SIG123"}},"function":{"name":"run_python","arguments":"{\"code\":\"print(2**10)\"}"}}]}}]}""",
                """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""", "[DONE]"),
            "text/event-stream" to sse("""{"choices":[{"delta":{"content":"It is 1024."}}]}""", "[DONE]"),
        )).use { s ->
            assertEquals("It is 1024.", OpenAiChatClient(s.url, "k", "gemini-4-neon", official = false).complete(request()) {})
            val msgs = Json.parseToJsonElement(s.bodies[1]).jsonObject["messages"]!!.jsonArray.map { it.jsonObject }
            val call = msgs.first { it["role"]!!.jsonPrimitive.content == "assistant" }["tool_calls"]!!.jsonArray[0].jsonObject
            assertEquals("SIG123", call["extra_content"]!!.jsonObject["google"]!!.jsonObject["thought_signature"]!!.jsonPrimitive.content)
        }
        assertEquals("HTTP 400: Function call is missing a thought_signature.",
            com.advnotes.app.ai.errorMessage(400, "[{\n  \"error\": {\n    \"code\": 400,\n    \"message\": \"Function call is missing a thought_signature.\"\n  }\n}]"))
    }

    /** DeepSeek's thinking must go back with its tool calls, and it gets room to think on long questions. */
    @Test fun deepSeekReasoningGoesBack() = runBlocking {
        ScriptedServer(listOf(
            "text/event-stream" to sse(
                """{"choices":[{"delta":{"reasoning_content":"I should check "}}]}""",
                """{"choices":[{"delta":{"reasoning_content":"with Python."}}]}""",
                """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_d","type":"function","function":{"name":"run_python","arguments":"{\"code\":\"print(2**10)\"}"}}]}}]}""",
                """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""", "[DONE]"),
            "text/event-stream" to sse("""{"choices":[{"delta":{"content":"It is 1024."}}]}""", "[DONE]"),
        )).use { s ->
            // A local server stands in for api.deepseek.com; the limit is checked on the address below.
            assertEquals("It is 1024.", OpenAiChatClient(s.url, "k", "deepseek-flash", official = false).complete(request()) {})
            val msgs = Json.parseToJsonElement(s.bodies[1]).jsonObject["messages"]!!.jsonArray.map { it.jsonObject }
            val assistant = msgs.first { it["role"]!!.jsonPrimitive.content == "assistant" }
            assertEquals("I should check with Python.", assistant["reasoning_content"]!!.jsonPrimitive.content)
        }
    }

    @Test fun mcpClientInitialisesListsAndCalls() = runBlocking {
        ScriptedServer(
            listOf(
                "text/event-stream" to sse("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-06-18","capabilities":{"tools":{}},"serverInfo":{"name":"Fake"}}}"""),
                "application/json" to "",
                "application/json" to """{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"ask_question","description":"Ask about a repo","inputSchema":{"type":"object","properties":{"q":{"type":"string"}}}}]}}""",
                "application/json" to """{"jsonrpc":"2.0","id":3,"result":{"content":[{"type":"text","text":"It's a notes app."},{"type":"image","data":"iVBORw0KGgo=","mimeType":"image/png"}]}}""",
            ),
            headers = listOf("Mcp-Session-Id: s-123"),
        ).use { s ->
            val c = McpClient(s.url, "tok")
            val tools = c.listTools()
            assertEquals("Fake", c.serverName)
            assertEquals(listOf("ask_question"), tools.map { it.name })
            val r = c.callTool("ask_question", buildJsonObject { put("q", "What is it?") })
            assertEquals("It's a notes app.", r.text)
            assertEquals(1, r.images.size)
            assertEquals("Bearer tok", s.requestHeaders[0]["authorization"])
            assertEquals("s-123", s.requestHeaders[2]["mcp-session-id"])
            assertEquals("tools/call", Json.parseToJsonElement(s.bodies[3]).jsonObject["method"]!!.jsonPrimitive.content)
        }
    }

    @Suppress("unused") private fun JsonObject.o(k: String) = this[k]!!.jsonObject
    @Suppress("unused") private val unused = buildJsonObject { putJsonObject("x") {} }
}
