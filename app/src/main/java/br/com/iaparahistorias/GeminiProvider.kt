package br.com.iaparahistorias

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

object GeminiModels {
    const val DEFAULT = "gemini-3.8-flash"
    val freeText = listOf(DEFAULT, "gemini-3.6-flash", "gemini-3.5-flash-lite")
}

private class RequestFailed(val reason: Failure) : Exception()

class GeminiProvider(
    private val readKey: () -> String?,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(150, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()
) : AIProvider {
    private val root = "https://generativelanguage.googleapis.com/v1beta/models"

    private fun authenticated(key: String, url: String): Request.Builder {
        if (key.isBlank()) throw RequestFailed(Failure.MISSING_KEY)
        if (key.any { it !in '!'..'~' }) throw RequestFailed(Failure.INVALID_KEY)
        return Request.Builder().url(url).header("x-goog-api-key", key)
    }

    private fun <T> exchange(request: Request, parse: (Response, (T) -> Unit) -> Unit): Flow<T> = callbackFlow {
        val call = client.newCall(request)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                close(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        if (!it.isSuccessful) throw RequestFailed(httpFailure(it.code))
                        parse(it) { event -> trySendBlocking(event).getOrThrow() }
                    }
                    close()
                } catch (e: Exception) {
                    close(e)
                }
            }
        })
        awaitClose { call.cancel() }
    }

    override suspend fun validate(key: String): ModelResult {
        val available = mutableSetOf<String>()
        var token = ""
        val pages = mutableSetOf<String>()
        return try {
            do {
                if (!pages.add(token) || pages.size > 10) throw RequestFailed(Failure.INVALID_RESPONSE)
                val url = authenticated(key, root).build().url.newBuilder()
                if (token.isNotBlank()) url.addQueryParameter("pageToken", token)
                val page = exchange<JSONObject>(authenticated(key, url.build().toString()).build()) { response, emit ->
                    emit(JSONObject(requireNotNull(response.body).string()))
                }.single()
                val models = page.getJSONArray("models")
                for (i in 0 until models.length()) {
                    val model = models.getJSONObject(i)
                    val methods = model.optJSONArray("supportedGenerationMethods") ?: continue
                    if ((0 until methods.length()).any { methods.optString(it) == "generateContent" }) {
                        available.add(model.getString("name").removePrefix("models/"))
                    }
                }
                token = page.optString("nextPageToken")
            } while (token.isNotBlank())
            val options = GeminiModels.freeText.filter { it in available }
            if (options.isEmpty()) ModelResult.Error(Failure.MODEL) else ModelResult.Available(options)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ModelResult.Error(failure(e))
        }
    }

    override fun generate(request: GenerationRequest): Flow<GenerationEvent> = flow {
        val key = try { readKey() } catch (e: Exception) { throw RequestFailed(Failure.STORAGE) }
        if (key.isNullOrBlank()) throw RequestFailed(Failure.MISSING_KEY)
        if (request.model !in GeminiModels.freeText) throw RequestFailed(Failure.MODEL)
        val parts = JSONArray().put(JSONObject().put("text", request.prompt))
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .put("generationConfig", JSONObject().put("maxOutputTokens", request.maxTokens))
        if (request.json) body.getJSONObject("generationConfig").put("responseMimeType", "application/json")
        if (request.instructions.isNotBlank()) {
            body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", request.instructions))))
        }
        val http = authenticated(key, "$root/${request.model}:streamGenerateContent?alt=sse")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        var received = false
        exchange<GenerationEvent>(http) { response, send ->
            val source = requireNotNull(response.body).source()
            parseStream(source::readUtf8Line, send)
        }.retryWhen { error, attempt ->
            val retry = !received && attempt == 0L &&
                failure(error) in setOf(Failure.CONNECTION, Failure.UNAVAILABLE)
            if (retry) delay(1200)
            retry
        }.collect {
            if (it is GenerationEvent.Fragment) received = true
            emit(it)
        }
    }.catch { emit(GenerationEvent.Error(failure(it))) }.flowOn(kotlinx.coroutines.Dispatchers.IO)

    private fun failure(error: Throwable) = when (error) {
        is RequestFailed -> error.reason
        is SocketTimeoutException, is java.io.InterruptedIOException -> Failure.TIMEOUT
        is IOException -> Failure.CONNECTION
        else -> Failure.INVALID_RESPONSE
    }

    private fun httpFailure(status: Int) = when (status) {
        400, 401 -> Failure.INVALID_KEY
        403 -> Failure.PERMISSION
        404 -> Failure.MODEL
        429 -> Failure.QUOTA
        in 500..599 -> Failure.UNAVAILABLE
        else -> Failure.INVALID_RESPONSE
    }

    private fun parseStream(readLine: () -> String?, send: (GenerationEvent) -> Unit) {
        val data = mutableListOf<String>()
        var hasText = false
        var stopped = false
        fun packet() {
            if (data.isEmpty()) return
            val event = JSONObject(data.joinToString("\n"))
            data.clear()
            event.optJSONObject("error")?.let { throw RequestFailed(httpFailure(it.optInt("code"))) }
            if (event.optJSONObject("promptFeedback")?.has("blockReason") == true) throw RequestFailed(Failure.BLOCKED)
            val candidate = event.optJSONArray("candidates")?.optJSONObject(0) ?: return
            if (stopped) throw RequestFailed(Failure.INTERRUPTED)
            when (candidate.optString("finishReason")) {
                "" -> Unit
                "STOP" -> stopped = true
                "MAX_TOKENS" -> throw RequestFailed(Failure.LIMIT)
                else -> throw RequestFailed(Failure.BLOCKED)
            }
            val parts = candidate.optJSONObject("content")?.optJSONArray("parts") ?: return
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                val text = if (part.isNull("text")) "" else part.optString("text")
                if (text.isNotEmpty() && !part.optBoolean("thought")) {
                    hasText = hasText || text.isNotBlank()
                    send(GenerationEvent.Fragment(text))
                }
            }
        }
        while (true) {
            val line = readLine() ?: break
            if (line.isEmpty()) packet()
            else if (line.startsWith("data:")) data.add(line.substring(5).trimStart())
        }
        packet()
        if (!stopped) throw RequestFailed(Failure.INTERRUPTED)
        if (!hasText) throw RequestFailed(Failure.EMPTY)
        send(GenerationEvent.Complete)
    }
}
