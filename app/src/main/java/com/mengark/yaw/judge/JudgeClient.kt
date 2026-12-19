package com.mengark.yaw.judge

import com.mengark.yaw.session.ERROR_NETWORK
import com.mengark.yaw.session.ERROR_OTHER
import com.mengark.yaw.session.ERROR_SAFETY
import com.mengark.yaw.session.CheckOutcome
import com.mengark.yaw.session.Verdict
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

private const val MAX_ATTEMPTS = 2
private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

class JudgeClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build(),
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    suspend fun judge(config: ProviderConfig, purpose: String, jpeg: ByteArray): JudgeResult {
        val adapter = adapterFor(config.protocol)
        val base64 = Base64.getEncoder().encodeToString(jpeg)
        val started = clock()
        var jsonFormat = true
        var legacyMaxTokens = true
        var temperature = true
        var attempts = 0
        var lastCategory = ERROR_OTHER
        while (attempts < MAX_ATTEMPTS) {
            attempts++
            try {
                val options = RequestOptions(purpose, base64, config.model, jsonFormat, legacyMaxTokens, temperature)
                val builder = Request.Builder().url(adapter.endpoint(config.baseUrl, config.model))
                adapter.headers(config.apiKey).forEach { (name, value) -> builder.header(name, value) }
                val request = builder.post(adapter.body(options).toRequestBody(JSON_MEDIA)).build()
                val reply = execute(request)
                if (reply.code !in 200..299) {
                    val lowered = reply.body.lowercase()
                    if (reply.code == 400 && jsonFormat && "response_format" in lowered) {
                        jsonFormat = false
                        attempts--
                        continue
                    }
                    if (reply.code == 400 && legacyMaxTokens && "max_tokens" in lowered) {
                        legacyMaxTokens = false
                        attempts--
                        continue
                    }
                    if (reply.code == 400 && temperature && "temperature" in lowered) {
                        temperature = false
                        attempts--
                        continue
                    }
                    lastCategory = classifyHttp(reply.code, reply.body)
                    continue
                }
                val latency = clock() - started
                return when (val parsed = adapter.parse(reply.body)) {
                    is ParsedReply.VerdictReply -> JudgeResult.Ok(
                        parsed.verdict,
                        parsed.confidence,
                        parsed.reason,
                        latency,
                    )

                    ParsedReply.SafetyBlocked -> JudgeResult.Ok(Verdict.UNCLEAR, 0.0, "", latency, ERROR_SAFETY)
                }
            } catch (e: JudgeException) {
                lastCategory = e.category
            } catch (e: IOException) {
                lastCategory = ERROR_NETWORK
            }
        }
        return JudgeResult.Failed(lastCategory, clock() - started)
    }

    private suspend fun execute(request: Request): HttpReply = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                val reply = response.use {
                    HttpReply(it.code, runCatching { it.body?.string().orEmpty() }.getOrDefault(""))
                }
                if (cont.isActive) cont.resumeWith(Result.success(reply))
            }
        })
    }
}

private data class HttpReply(val code: Int, val body: String)

fun JudgeResult.toOutcome(config: ProviderConfig): CheckOutcome = when (this) {
    is JudgeResult.Ok -> CheckOutcome.Judged(
        verdict = verdict,
        confidence = confidence,
        reason = reason,
        provider = config.protocol.key,
        model = config.model,
        latencyMs = latencyMs,
        errorCategory = errorCategory,
    )

    is JudgeResult.Failed -> CheckOutcome.Failed(category)
}
