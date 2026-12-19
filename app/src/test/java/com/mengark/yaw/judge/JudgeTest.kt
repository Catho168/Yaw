package com.mengark.yaw.judge

import com.mengark.yaw.session.CheckOutcome
import com.mengark.yaw.session.ERROR_AUTH
import com.mengark.yaw.session.ERROR_NETWORK
import com.mengark.yaw.session.ERROR_OTHER
import com.mengark.yaw.session.ERROR_PARSE
import com.mengark.yaw.session.ERROR_QUOTA
import com.mengark.yaw.session.ERROR_SAFETY
import com.mengark.yaw.session.Verdict
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OutcomeParserTest {

    private fun parse(text: String) = OutcomeParser.parse(text)

    private fun categoryOf(text: String): String =
        assertThrows(JudgeException::class.java) { parse(text) }.category

    @Test
    fun plainJson() {
        val reply = parse("""{"verdict":"on_task","confidence":0.93,"reason":"在看文档"}""")
        assertEquals(Verdict.ON_TASK, reply.verdict)
        assertEquals(0.93, reply.confidence, 1e-9)
        assertEquals("在看文档", reply.reason)
    }

    @Test
    fun fencedJson() {
        val reply = parse("```json\n{\"verdict\":\"off_task\",\"confidence\":0.88,\"reason\":\"feed\"}\n```")
        assertEquals(Verdict.OFF_TASK, reply.verdict)
        assertEquals(0.88, reply.confidence, 1e-9)
    }

    @Test
    fun jsonInsideProse() {
        val reply = parse("判断如下：{\"verdict\":\"unclear\",\"confidence\":0.2,\"reason\":\"loading\"} 请知悉。")
        assertEquals(Verdict.UNCLEAR, reply.verdict)
    }

    @Test
    fun firstObjectInvalidSecondObjectValid() {
        val reply = parse("""{"note":"x"} {"verdict":"off_task","confidence":0.95,"reason":"video"}""")
        assertEquals(Verdict.OFF_TASK, reply.verdict)
    }

    @Test
    fun nestedValidObjectIsAccepted() {
        val reply = parse("""{"result":{"verdict":"on_task","confidence":1,"reason":"ok"}}""")
        assertEquals(Verdict.ON_TASK, reply.verdict)
        assertEquals(1.0, reply.confidence, 1e-9)
    }

    @Test
    fun verdictIsCaseInsensitive() {
        assertEquals(Verdict.ON_TASK, parse("""{"verdict":"ON_TASK","confidence":1,"reason":""}""").verdict)
    }

    @Test
    fun bracesAndEscapesInsideStringsAreHandled() {
        val reply = parse(
            """{"verdict":"off_task","confidence":0.9,"reason":"标题里有 } 和 { 还有 \"引号\" 也没关系"}""",
        )
        assertEquals("标题里有 } 和 { 还有 \"引号\" 也没关系", reply.reason)
    }

    @Test
    fun unknownVerdictRejected() {
        assertEquals(ERROR_PARSE, categoryOf("""{"verdict":"maybe","confidence":0.9,"reason":"x"}"""))
    }

    @Test
    fun confidenceAboveOneRejected() {
        assertEquals(ERROR_PARSE, categoryOf("""{"verdict":"on_task","confidence":90,"reason":"x"}"""))
    }

    @Test
    fun negativeConfidenceRejected() {
        assertEquals(ERROR_PARSE, categoryOf("""{"verdict":"on_task","confidence":-0.1,"reason":"x"}"""))
    }

    @Test
    fun nonNumericConfidenceRejected() {
        assertEquals(ERROR_PARSE, categoryOf("""{"verdict":"on_task","confidence":true,"reason":"x"}"""))
        assertEquals(ERROR_PARSE, categoryOf("""{"verdict":"on_task","confidence":null,"reason":"x"}"""))
    }

    @Test
    fun missingConfidenceRejected() {
        assertEquals(ERROR_PARSE, categoryOf("""{"verdict":"on_task","reason":"x"}"""))
    }

    @Test
    fun missingReasonRejected() {
        assertEquals(ERROR_PARSE, categoryOf("""{"verdict":"on_task","confidence":0.5}"""))
    }

    @Test
    fun nullReasonIsTreatedAsEmpty() {
        assertEquals("", parse("""{"verdict":"on_task","confidence":0.5,"reason":null}""").reason)
    }

    @Test
    fun truncatedJsonRejected() {
        assertEquals(ERROR_PARSE, categoryOf("""{"verdict":"on_task","confidence":0.5,"reason":"cut off"""))
    }

    @Test
    fun plainTextRejected() {
        assertEquals(ERROR_PARSE, categoryOf("屏幕仍然服务于目的。"))
    }

    @Test
    fun blankTextRejected() {
        assertEquals(ERROR_PARSE, categoryOf("   "))
    }
}

class JudgeClientTest {
    private lateinit var server: MockWebServer
    private val jpeg = byteArrayOf(-1, -40, -1, -1, 2, 3)
    private val jpegBase64 = Base64.getEncoder().encodeToString(jpeg)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun base(): String = server.url("/").toString().trimEnd('/')

    private fun config(protocol: Protocol, baseUrl: String = base(), model: String = "model-x") =
        ProviderConfig(protocol, baseUrl, "key-123", model)

    private fun ok(content: String) = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody(content)

    private fun error(code: Int, body: String) = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun verdictJson(verdict: String, confidence: Double, reason: String): String =
        """{"verdict":"$verdict","confidence":$confidence,"reason":"$reason"}"""

    private suspend fun judgeOpenAi(purpose: String = "查资料") =
        JudgeClient(clock = { 0L }).judge(config(Protocol.OPENAI), purpose, jpeg)

    @Test
    fun openAiRequestShapeAndParsing() = runBlocking {
        server.enqueue(
            ok(
                """{"choices":[{"message":{"content":${JsonPrimitive(verdictJson("off_task", 0.91, "feed"))}},"finish_reason":"stop"}],""" +
                    """"usage":{"prompt_tokens":10,"completion_tokens":5}}""",
            ),
        )
        val result = judgeOpenAi() as JudgeResult.Ok
        assertEquals(Verdict.OFF_TASK, result.verdict)
        assertEquals(0.91, result.confidence, 1e-9)
        assertEquals("feed", result.reason)
        assertNull(result.errorCategory)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/chat/completions", request.path)
        assertEquals("Bearer key-123", request.getHeader("Authorization"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("model-x", body["model"]!!.jsonPrimitive.content)
        assertEquals("0", body["temperature"]!!.jsonPrimitive.content)
        assertEquals("1024", body["max_tokens"]!!.jsonPrimitive.content)
        assertEquals("json_object", body["response_format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val messages = body["messages"]!!.jsonArray
        assertEquals(2, messages.size)
        assertEquals("system", messages[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals(PromptBuilder.SYSTEM_PROMPT, messages[0].jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals("user", messages[1].jsonObject["role"]!!.jsonPrimitive.content)
        val parts = messages[1].jsonObject["content"]!!.jsonArray
        assertEquals("查资料", parts[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("image_url", parts[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(
            "data:image/jpeg;base64,$jpegBase64",
            parts[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun openAiAcceptsContentPartsArray() = runBlocking {
        server.enqueue(
            ok("""{"choices":[{"message":{"content":[{"type":"text","text":${JsonPrimitive(verdictJson("on_task", 0.8, "ok"))}}]}}]}"""),
        )
        val result = judgeOpenAi() as JudgeResult.Ok
        assertEquals(Verdict.ON_TASK, result.verdict)
        assertEquals("ok", result.reason)
    }

    @Test
    fun openAiDropsResponseFormatWhenRejected() = runBlocking {
        server.enqueue(error(400, """{"error":{"message":"response_format is not supported by this model"}}"""))
        server.enqueue(ok("""{"choices":[{"message":{"content":${JsonPrimitive(verdictJson("on_task", 0.7, "ok"))}}}]}"""))
        val result = judgeOpenAi() as JudgeResult.Ok
        assertEquals(Verdict.ON_TASK, result.verdict)

        val first = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val second = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertTrue(first.containsKey("response_format"))
        assertFalse(second.containsKey("response_format"))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun openAiSwitchesToMaxCompletionTokensWhenRejected() = runBlocking {
        server.enqueue(error(400, """{"error":{"message":"Unsupported parameter: 'max_tokens' is not supported with this model."}}"""))
        server.enqueue(ok("""{"choices":[{"message":{"content":${JsonPrimitive(verdictJson("on_task", 0.7, "ok"))}}}]}"""))
        val result = judgeOpenAi() as JudgeResult.Ok
        assertEquals(Verdict.ON_TASK, result.verdict)

        val first = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val second = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertTrue(first.containsKey("max_tokens"))
        assertFalse(second.containsKey("max_tokens"))
        assertEquals("1024", second["max_completion_tokens"]!!.jsonPrimitive.content)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun openAiDropsTemperatureWhenRejected() = runBlocking {
        server.enqueue(error(400, """{"error":{"message":"Unsupported parameter: 'temperature' is not supported with this model."}}"""))
        server.enqueue(ok("""{"choices":[{"message":{"content":${JsonPrimitive(verdictJson("on_task", 0.7, "ok"))}}}]}"""))
        val result = judgeOpenAi() as JudgeResult.Ok
        assertEquals(Verdict.ON_TASK, result.verdict)

        val first = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val second = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals("0", first["temperature"]!!.jsonPrimitive.content)
        assertFalse(second.containsKey("temperature"))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun openAiContentFilterIsUnclear() = runBlocking {
        server.enqueue(ok("""{"choices":[{"message":{"content":null},"finish_reason":"content_filter"}]}"""))
        val result = judgeOpenAi() as JudgeResult.Ok
        assertEquals(Verdict.UNCLEAR, result.verdict)
        assertEquals(ERROR_SAFETY, result.errorCategory)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun geminiRequestShapeAndParsing() = runBlocking {
        server.enqueue(
            ok(
                """{"candidates":[{"content":{"parts":[{"text":${JsonPrimitive(verdictJson("off_task", 0.95, "short video"))}}],
                    "role":"model"},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":9,"candidatesTokenCount":4}}""",
            ),
        )
        val result = JudgeClient(clock = { 0L }).judge(config(Protocol.GEMINI), "回复消息", jpeg) as JudgeResult.Ok
        assertEquals(Verdict.OFF_TASK, result.verdict)
        assertEquals("short video", result.reason)

        val request = server.takeRequest()
        assertEquals("/v1beta/models/model-x:generateContent", request.path)
        assertEquals("key-123", request.getHeader("x-goog-api-key"))
        assertNull(request.getHeader("Authorization"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals(
            PromptBuilder.SYSTEM_PROMPT,
            body["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
        )
        val parts = body["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray
        assertEquals("回复消息", parts[0].jsonObject["text"]!!.jsonPrimitive.content)
        val image = parts[1].jsonObject["inline_data"]!!.jsonObject
        assertEquals("image/jpeg", image["mime_type"]!!.jsonPrimitive.content)
        assertEquals(jpegBase64, image["data"]!!.jsonPrimitive.content)
        val generation = body["generationConfig"]!!.jsonObject
        assertEquals("application/json", generation["responseMimeType"]!!.jsonPrimitive.content)
        assertEquals("0", generation["temperature"]!!.jsonPrimitive.content)
        assertEquals("1024", generation["maxOutputTokens"]!!.jsonPrimitive.content)
    }

    @Test
    fun geminiKeepsVersionAlreadyInBaseUrl() = runBlocking {
        server.enqueue(ok("""{"candidates":[{"content":{"parts":[{"text":${JsonPrimitive(verdictJson("on_task", 0.6, ""))}}]}}]}"""))
        val client = JudgeClient(clock = { 0L })
        client.judge(config(Protocol.GEMINI, baseUrl = base() + "/v1beta"), "p", jpeg)
        assertEquals("/v1beta/models/model-x:generateContent", server.takeRequest().path)
    }

    @Test
    fun geminiPromptBlockIsUnclear() = runBlocking {
        server.enqueue(ok("""{"promptFeedback":{"blockReason":"SAFETY"}}"""))
        val result = JudgeClient(clock = { 0L }).judge(config(Protocol.GEMINI), "p", jpeg) as JudgeResult.Ok
        assertEquals(Verdict.UNCLEAR, result.verdict)
        assertEquals(ERROR_SAFETY, result.errorCategory)
    }

    @Test
    fun geminiSafetyFinishReasonIsUnclear() = runBlocking {
        server.enqueue(ok("""{"candidates":[{"content":{"parts":[{"text":${JsonPrimitive(verdictJson("off_task", 0.99, "x"))}}]},"finishReason":"SAFETY"}]}"""))
        val result = JudgeClient(clock = { 0L }).judge(config(Protocol.GEMINI), "p", jpeg) as JudgeResult.Ok
        assertEquals(Verdict.UNCLEAR, result.verdict)
        assertEquals(ERROR_SAFETY, result.errorCategory)
    }

    @Test
    fun anthropicRequestShapeAndParsing() = runBlocking {
        server.enqueue(
            ok(
                """{"content":[{"type":"text","text":${JsonPrimitive(verdictJson("on_task", 0.77, "reading"))}}],
                    "stop_reason":"end_turn","usage":{"input_tokens":12,"output_tokens":6}}""",
            ),
        )
        val result = JudgeClient(clock = { 0L }).judge(config(Protocol.ANTHROPIC), "写周报", jpeg) as JudgeResult.Ok
        assertEquals(Verdict.ON_TASK, result.verdict)
        assertEquals("reading", result.reason)

        val request = server.takeRequest()
        assertEquals("/v1/messages", request.path)
        assertEquals("key-123", request.getHeader("x-api-key"))
        assertEquals("2023-06-01", request.getHeader("anthropic-version"))
        assertNull(request.getHeader("Authorization"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("model-x", body["model"]!!.jsonPrimitive.content)
        assertEquals("1024", body["max_tokens"]!!.jsonPrimitive.content)
        assertEquals("0", body["temperature"]!!.jsonPrimitive.content)
        assertEquals(PromptBuilder.SYSTEM_PROMPT, body["system"]!!.jsonPrimitive.content)
        val content = body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        assertEquals("user", body["messages"]!!.jsonArray[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("写周报", content[0].jsonObject["text"]!!.jsonPrimitive.content)
        val source = content[1].jsonObject["source"]!!.jsonObject
        assertEquals("image", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("base64", source["type"]!!.jsonPrimitive.content)
        assertEquals("image/jpeg", source["media_type"]!!.jsonPrimitive.content)
        assertEquals(jpegBase64, source["data"]!!.jsonPrimitive.content)
    }

    @Test
    fun anthropicKeepsVersionAlreadyInBaseUrl() = runBlocking {
        server.enqueue(ok("""{"content":[{"type":"text","text":${JsonPrimitive(verdictJson("on_task", 0.6, ""))}}]}"""))
        val client = JudgeClient(clock = { 0L })
        client.judge(config(Protocol.ANTHROPIC, baseUrl = base() + "/v1"), "p", jpeg)
        assertEquals("/v1/messages", server.takeRequest().path)
    }

    @Test
    fun anthropicRefusalIsUnclear() = runBlocking {
        server.enqueue(ok("""{"content":[],"stop_reason":"refusal"}"""))
        val result = JudgeClient(clock = { 0L }).judge(config(Protocol.ANTHROPIC), "p", jpeg) as JudgeResult.Ok
        assertEquals(Verdict.UNCLEAR, result.verdict)
        assertEquals(ERROR_SAFETY, result.errorCategory)
    }

    @Test
    fun retriesOnceAfterServerError() = runBlocking {
        server.enqueue(error(500, "internal error"))
        server.enqueue(ok("""{"choices":[{"message":{"content":${JsonPrimitive(verdictJson("on_task", 0.5, "ok"))}}}]}"""))
        val result = judgeOpenAi() as JudgeResult.Ok
        assertEquals(Verdict.ON_TASK, result.verdict)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun givesUpAfterTwoAuthFailures() = runBlocking {
        server.enqueue(error(401, """{"error":{"message":"invalid_api_key"}}"""))
        server.enqueue(error(401, """{"error":{"message":"invalid_api_key"}}"""))
        val result = judgeOpenAi() as JudgeResult.Failed
        assertEquals(ERROR_AUTH, result.category)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun quotaErrorsAreClassified() = runBlocking {
        server.enqueue(error(429, "rate limit exceeded"))
        server.enqueue(error(429, "rate limit exceeded"))
        server.enqueue(error(403, """{"error":{"message":"quota exceeded"}}"""))
        server.enqueue(error(403, """{"error":{"message":"quota exceeded"}}"""))
        assertEquals(ERROR_QUOTA, (judgeOpenAi() as JudgeResult.Failed).category)
        assertEquals(ERROR_QUOTA, (judgeOpenAi() as JudgeResult.Failed).category)
    }

    @Test
    fun unknownFailureIsClassifiedAsOther() = runBlocking {
        server.enqueue(error(404, """{"error":{"message":"model not found"}}"""))
        server.enqueue(error(404, """{"error":{"message":"model not found"}}"""))
        assertEquals(ERROR_OTHER, (judgeOpenAi() as JudgeResult.Failed).category)
    }

    @Test
    fun parseFailureTwiceIsReportedAsParseError() = runBlocking {
        repeat(2) { server.enqueue(ok("""{"choices":[{"message":{"content":"我不知道"}}]}""")) }
        val result = judgeOpenAi() as JudgeResult.Failed
        assertEquals(ERROR_PARSE, result.category)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun malformedEnvelopeIsReportedAsParseError() = runBlocking {
        repeat(2) { server.enqueue(ok("<html>gateway</html>")) }
        assertEquals(ERROR_PARSE, (judgeOpenAi() as JudgeResult.Failed).category)
    }

    @Test
    fun connectionFailureIsNetworkError() = runBlocking {
        repeat(4) { server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)) }
        val result = judgeOpenAi() as JudgeResult.Failed
        assertEquals(ERROR_NETWORK, result.category)
    }

    @Test
    fun latencyIsMeasuredFromFirstAttempt() = runBlocking {
        server.enqueue(error(500, "internal error"))
        server.enqueue(ok("""{"choices":[{"message":{"content":${JsonPrimitive(verdictJson("on_task", 0.5, "ok"))}}}]}"""))
        var now = 0L
        val client = JudgeClient(clock = { now += 5; now })
        val result = client.judge(config(Protocol.OPENAI), "p", jpeg) as JudgeResult.Ok
        assertEquals(5L, result.latencyMs)
    }

    @Test
    fun resultsMapToEngineOutcomes() {
        val provider = config(Protocol.GEMINI, baseUrl = "https://example.invalid")
        val ok = JudgeResult.Ok(Verdict.OFF_TASK, 0.9, "feed", 820L).toOutcome(provider) as CheckOutcome.Judged
        assertEquals(Verdict.OFF_TASK, ok.verdict)
        assertEquals("gemini", ok.provider)
        assertEquals("model-x", ok.model)
        assertEquals(820L, ok.latencyMs)

        val blocked = JudgeResult.Ok(Verdict.UNCLEAR, 0.0, "", 300L, ERROR_SAFETY).toOutcome(provider)
        assertEquals(ERROR_SAFETY, (blocked as CheckOutcome.Judged).errorCategory)

        val failed = JudgeResult.Failed(ERROR_NETWORK, 45_000L).toOutcome(provider) as CheckOutcome.Failed
        assertEquals(ERROR_NETWORK, failed.category)
    }

    @Test
    fun requestsNeverCarryAnythingBeyondPurposePromptAndImage() = runBlocking {
        val bodies = mutableListOf<String>()
        val paths = mutableListOf<String>()
        Protocol.entries.forEach { protocol ->
            server.enqueue(
                ok(
                    when (protocol) {
                        Protocol.OPENAI -> """{"choices":[{"message":{"content":${JsonPrimitive(verdictJson("on_task", 1.0, ""))}}}]}"""
                        Protocol.GEMINI -> """{"candidates":[{"content":{"parts":[{"text":${JsonPrimitive(verdictJson("on_task", 1.0, ""))}}]}}]}"""
                        Protocol.ANTHROPIC -> """{"content":[{"type":"text","text":${JsonPrimitive(verdictJson("on_task", 1.0, ""))}}]}"""
                    },
                ),
            )
            JudgeClient(clock = { 0L }).judge(config(protocol), "sole purpose", jpeg)
            val request = server.takeRequest()
            bodies += request.body.readUtf8()
            paths += request.path.orEmpty()
        }
        bodies.forEachIndexed { i, body ->
            val values = stringValues(Json.parseToJsonElement(body)).toSet()
            val image = values.single { it.endsWith(jpegBase64) }
            assertTrue(image.length <= jpegBase64.length + "data:image/jpeg;base64,".length)
            // Gemini 把模型名放在 URL 路径里，OpenAI/Anthropic 放在请求体中。
            val expected = mutableSetOf("sole purpose", PromptBuilder.SYSTEM_PROMPT, image)
            if (!paths[i].contains("model-x")) expected += "model-x"
            assertEquals(expected, values - STRUCTURAL)
        }
    }

    private fun stringValues(element: JsonElement): List<String> = when (element) {
        is JsonObject -> element.values.flatMap { stringValues(it) }
        is kotlinx.serialization.json.JsonArray -> element.flatMap { stringValues(it) }
        is JsonNull -> emptyList()
        is JsonPrimitive -> if (element.isString) listOf(element.content) else emptyList()
    }

    private companion object {
        val STRUCTURAL = setOf(
            "system", "user", "text", "image", "image_url", "json_object",
            "base64", "image/jpeg", "application/json",
        )
    }
}
