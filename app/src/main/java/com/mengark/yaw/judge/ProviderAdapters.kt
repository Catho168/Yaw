package com.mengark.yaw.judge

import com.mengark.yaw.session.ERROR_AUTH
import com.mengark.yaw.session.ERROR_OTHER
import com.mengark.yaw.session.ERROR_PARSE
import com.mengark.yaw.session.ERROR_QUOTA
import com.mengark.yaw.session.Verdict
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject

internal val judgeJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

/**
 * 输出上限从 200 提到 1024：KIMI K3.1 / MiniMax M3 等推理型视觉模型
 * 会先消耗思考 token 再给出 JSON，200 会在 JSON 之前截断。
 * 非推理模型通常只输出几十个 token，实际成本几乎不变。
 */
internal const val MAX_OUTPUT_TOKENS = 1024

internal data class RequestOptions(
    val purpose: String,
    val jpegBase64: String,
    val model: String,
    val jsonFormat: Boolean,
    val legacyMaxTokens: Boolean,
    val temperature: Boolean,
)

internal interface ProviderAdapter {
    fun endpoint(baseUrl: String, model: String): String

    fun headers(apiKey: String): Map<String, String>

    fun body(options: RequestOptions): String

    fun parse(body: String): ParsedReply
}

internal fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

internal fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonObject.objectAt(key: String): JsonObject? = this[key] as? JsonObject

internal fun parseObject(body: String): JsonObject = try {
    judgeJson.parseToJsonElement(body).jsonObject
} catch (e: Exception) {
    throw JudgeException(ERROR_PARSE)
}

private val safetyFinishReasons = setOf(
    "content_filter", "sensitive", "safety", "refusal", "recitation",
    "prohibited_content", "blocklist", "spii",
)

private fun isSafetyReason(reason: String?): Boolean =
    reason != null && reason.lowercase() in safetyFinishReasons

private fun contentText(element: JsonElement?): String? = when (element) {
    null, is JsonNull -> null
    is JsonPrimitive -> element.content
    is JsonArray -> element.mapNotNull { (it as? JsonObject)?.string("text") }.joinToString("\n")
    is JsonObject -> element.string("text")
}

internal object OpenAiCompatAdapter : ProviderAdapter {
    override fun endpoint(baseUrl: String, model: String): String = baseUrl.trimEnd('/') + "/chat/completions"

    override fun headers(apiKey: String): Map<String, String> = mapOf("Authorization" to "Bearer $apiKey")

    override fun body(options: RequestOptions): String {
        val userContent = JsonArray(
            listOf(
                JsonObject(mapOf("type" to JsonPrimitive("text"), "text" to JsonPrimitive(options.purpose))),
                JsonObject(
                    mapOf(
                        "type" to JsonPrimitive("image_url"),
                        "image_url" to JsonObject(
                            mapOf("url" to JsonPrimitive("data:image/jpeg;base64,${options.jpegBase64}")),
                        ),
                    ),
                ),
            ),
        )
        val fields = mutableMapOf<String, JsonElement>(
            "model" to JsonPrimitive(options.model),
            (if (options.legacyMaxTokens) "max_tokens" else "max_completion_tokens") to JsonPrimitive(MAX_OUTPUT_TOKENS),
            "messages" to JsonArray(
                listOf(
                    JsonObject(
                        mapOf("role" to JsonPrimitive("system"), "content" to JsonPrimitive(PromptBuilder.SYSTEM_PROMPT)),
                    ),
                    JsonObject(mapOf("role" to JsonPrimitive("user"), "content" to userContent)),
                ),
            ),
        )
        // 部分推理模型（GPT-5.x 等）不接受 temperature，400 后由 JudgeClient 去掉重试。
        if (options.temperature) fields["temperature"] = JsonPrimitive(0)
        if (options.jsonFormat) {
            fields["response_format"] = JsonObject(mapOf("type" to JsonPrimitive("json_object")))
        }
        return JsonObject(fields).toString()
    }

    override fun parse(body: String): ParsedReply {
        val root = parseObject(body)
        (root["error"] as? JsonObject)?.let { throw JudgeException(classifyErrorBody(it.toString())) }
        val first = root.array("choices")?.firstOrNull() as? JsonObject
            ?: throw JudgeException(ERROR_PARSE)
        val finish = first.string("finish_reason")
        val text = contentText(first.objectAt("message")?.get("content"))
        if (text.isNullOrBlank()) {
            if (isSafetyReason(finish)) return ParsedReply.SafetyBlocked
            throw JudgeException(ERROR_PARSE)
        }
        return OutcomeParser.parse(text)
    }
}

internal object GeminiNativeAdapter : ProviderAdapter {
    override fun endpoint(baseUrl: String, model: String): String {
        val base = baseUrl.trimEnd('/')
        val version = if (base.endsWith("/v1beta") || base.endsWith("/v1")) "" else "/v1beta"
        return "$base$version/models/$model:generateContent"
    }

    override fun headers(apiKey: String): Map<String, String> = mapOf("x-goog-api-key" to apiKey)

    override fun body(options: RequestOptions): String = JsonObject(
        mapOf(
            "systemInstruction" to JsonObject(
                mapOf("parts" to JsonArray(listOf(JsonObject(mapOf("text" to JsonPrimitive(PromptBuilder.SYSTEM_PROMPT)))))),
            ),
            "contents" to JsonArray(
                listOf(
                    JsonObject(
                        mapOf(
                            "role" to JsonPrimitive("user"),
                            "parts" to JsonArray(
                                listOf(
                                    JsonObject(mapOf("text" to JsonPrimitive(options.purpose))),
                                    JsonObject(
                                        mapOf(
                                            "inline_data" to JsonObject(
                                                mapOf(
                                                    "mime_type" to JsonPrimitive("image/jpeg"),
                                                    "data" to JsonPrimitive(options.jpegBase64),
                                                ),
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
            "generationConfig" to JsonObject(
                mapOf(
                    "temperature" to JsonPrimitive(0),
                    "maxOutputTokens" to JsonPrimitive(MAX_OUTPUT_TOKENS),
                    "responseMimeType" to JsonPrimitive("application/json"),
                ),
            ),
        ),
    ).toString()

    override fun parse(body: String): ParsedReply {
        val root = parseObject(body)
        (root["error"] as? JsonObject)?.let { throw JudgeException(classifyErrorBody(it.toString())) }
        (root.objectAt("promptFeedback"))?.string("blockReason")?.let {
            if (it.isNotBlank()) return ParsedReply.SafetyBlocked
        }
        val first = root.array("candidates")?.firstOrNull() as? JsonObject
            ?: return ParsedReply.SafetyBlocked
        if (isSafetyReason(first.string("finishReason"))) return ParsedReply.SafetyBlocked
        val text = contentText(first.objectAt("content")?.get("parts"))
        if (text.isNullOrBlank()) throw JudgeException(ERROR_PARSE)
        return OutcomeParser.parse(text)
    }
}

internal object AnthropicNativeAdapter : ProviderAdapter {
    override fun endpoint(baseUrl: String, model: String): String {
        val base = baseUrl.trimEnd('/')
        return if (base.endsWith("/v1")) "$base/messages" else "$base/v1/messages"
    }

    override fun headers(apiKey: String): Map<String, String> = mapOf(
        "x-api-key" to apiKey,
        "anthropic-version" to "2023-06-01",
    )

    override fun body(options: RequestOptions): String = JsonObject(
        mapOf(
            "model" to JsonPrimitive(options.model),
            "max_tokens" to JsonPrimitive(MAX_OUTPUT_TOKENS),
            "temperature" to JsonPrimitive(0),
            "system" to JsonPrimitive(PromptBuilder.SYSTEM_PROMPT),
            "messages" to JsonArray(
                listOf(
                    JsonObject(
                        mapOf(
                            "role" to JsonPrimitive("user"),
                            "content" to JsonArray(
                                listOf(
                                    JsonObject(mapOf("type" to JsonPrimitive("text"), "text" to JsonPrimitive(options.purpose))),
                                    JsonObject(
                                        mapOf(
                                            "type" to JsonPrimitive("image"),
                                            "source" to JsonObject(
                                                mapOf(
                                                    "type" to JsonPrimitive("base64"),
                                                    "media_type" to JsonPrimitive("image/jpeg"),
                                                    "data" to JsonPrimitive(options.jpegBase64),
                                                ),
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        ),
    ).toString()

    override fun parse(body: String): ParsedReply {
        val root = parseObject(body)
        (root["error"] as? JsonObject)?.let { throw JudgeException(classifyErrorBody(it.toString())) }
        if (isSafetyReason(root.string("stop_reason"))) return ParsedReply.SafetyBlocked
        val text = contentText(root["content"])
        if (text.isNullOrBlank()) throw JudgeException(ERROR_PARSE)
        return OutcomeParser.parse(text)
    }
}

internal fun adapterFor(protocol: Protocol): ProviderAdapter = when (protocol) {
    Protocol.OPENAI -> OpenAiCompatAdapter
    Protocol.GEMINI -> GeminiNativeAdapter
    Protocol.ANTHROPIC -> AnthropicNativeAdapter
}

internal fun classifyHttp(code: Int, body: String): String = when (code) {
    401 -> ERROR_AUTH
    403 -> if (body.contains("quota", ignoreCase = true)) ERROR_QUOTA else ERROR_AUTH
    402, 429 -> ERROR_QUOTA
    else -> classifyErrorBody(body)
}

private fun classifyErrorBody(body: String): String {
    val lower = body.lowercase()
    return when {
        "insufficient_quota" in lower || "quota" in lower || "rate limit" in lower ||
            "rate_limit" in lower || "余额" in body || "额度" in body -> ERROR_QUOTA

        "invalid_api_key" in lower || "invalid api key" in lower || "incorrect api key" in lower ||
            "unauthorized" in lower || "authentication" in lower -> ERROR_AUTH

        else -> ERROR_OTHER
    }
}

internal object OutcomeParser {
    private val names = Verdict.entries.associateBy { it.name.lowercase() }

    fun parse(text: String?): ParsedReply.VerdictReply {
        if (text.isNullOrBlank()) throw JudgeException(ERROR_PARSE)
        var index = text.indexOf('{')
        while (index >= 0) {
            val end = matchingBrace(text, index) ?: break
            tryParse(text.substring(index, end + 1))?.let { return it }
            index = text.indexOf('{', index + 1)
        }
        throw JudgeException(ERROR_PARSE)
    }

    private fun tryParse(candidate: String): ParsedReply.VerdictReply? {
        val root = try {
            judgeJson.parseToJsonElement(candidate).jsonObject
        } catch (e: Exception) {
            return null
        }
        val verdictName = root["verdict"]?.let { it as? JsonPrimitive }?.content?.trim()?.lowercase()
        val verdict = names[verdictName] ?: return null
        val confidenceElement = root["confidence"] as? JsonPrimitive ?: return null
        val confidence = confidenceElement.doubleOrNull ?: return null
        if (!confidence.isFinite() || confidence < 0.0 || confidence > 1.0) return null
        if (!root.containsKey("reason")) return null
        val reason = (root["reason"] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.content
            ?: ""
        return ParsedReply.VerdictReply(verdict, confidence, reason.trim())
    }

    private fun matchingBrace(text: String, start: Int): Int? {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '\\' -> escaped = true
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }
}
