package br.com.iaparahistorias

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.buffer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class GeminiProviderTest {
    private val key = "fake-test-credential"
    private val prompt = GenerationRequest("Teste", GeminiModels.DEFAULT)
    private val fragment = """data: {"candidates":[{"content":{"parts":[{"text":"Olá"}]}}]}""" + "\n\n"
    private val end = """data: {"candidates":[{"finishReason":"STOP"}]}""" + "\n\n"

    private fun provider(interceptor: Interceptor) = GeminiProvider({ key },
        OkHttpClient.Builder().addInterceptor(interceptor).build())

    private fun reply(chain: Interceptor.Chain, code: Int, text: String) =
        Response.Builder().request(chain.request()).code(code).protocol(Protocol.HTTP_1_1)
            .message("test").body(text.toResponseBody()).build()

    @Test fun headerOnlyAndPaginatedModels() = runBlocking {
        val requests = mutableListOf<Request>()
        val api = provider { chain ->
            val request = chain.request()
            requests.add(request)
            val page = if (request.url.queryParameter("pageToken") == null)
                """{"models":[{"name":"models/gemini-3.8-flash","supportedGenerationMethods":["countTokens"]}],"nextPageToken":"p"}"""
            else """{"models":[{"name":"models/gemini-3.6-flash","supportedGenerationMethods":["generateContent"]}]}"""
            reply(chain, 200, page)
        }
        assertEquals(ModelResult.Available(listOf("gemini-3.6-flash")), api.validate(key))
        assertEquals(2, requests.size)
        assertTrue(requests.all { it.url.isHttps && it.header("x-goog-api-key") == key && key !in it.url.toString() })
        assertEquals(ModelResult.Error(Failure.MISSING_KEY), api.validate(""))
        assertEquals(ModelResult.Error(Failure.INVALID_KEY), api.validate("a\nb"))
        assertEquals(2, requests.size)
    }

    @Test fun sseAndCompletion() = runBlocking {
        var request: Request? = null
        val api = provider { chain ->
            request = chain.request()
            reply(chain, 200, ": comment\r\n" + fragment +
                """data: {"candidates":[{"content":{"parts":[{"text":"interno","thought":true},{"text":" mundo"}]}}]}""" +
                "\n\n" + end)
        }
        assertEquals(listOf(GenerationEvent.Fragment("Olá"), GenerationEvent.Fragment(" mundo"),
            GenerationEvent.Complete), api.generate(prompt).toList())
        assertEquals("sse", request!!.url.queryParameter("alt"))
        assertEquals(key, request!!.header("x-goog-api-key"))
        assertFalse(request!!.url.toString().contains(key))
        val buffer = okio.Buffer()
        request!!.body!!.writeTo(buffer)
        assertFalse(buffer.readUtf8().contains(key))
    }

    @Test fun errorsDoNotLeakCredentialsOrSwitchModels() = runBlocking {
        for ((status, failure) in listOf(400 to Failure.INVALID_KEY, 403 to Failure.PERMISSION,
            404 to Failure.MODEL, 429 to Failure.QUOTA, 503 to Failure.UNAVAILABLE)) {
            val calls = mutableListOf<String>()
            val api = provider { chain ->
                calls.add(chain.request().url.encodedPath)
                reply(chain, status, key)
            }
            assertEquals(GenerationEvent.Error(failure), api.generate(prompt).single())
            assertEquals(if (status == 503) 2 else 1, calls.size)
            assertTrue(calls.all { GeminiModels.DEFAULT in it })
        }
        assertEquals(GenerationEvent.Error(Failure.MISSING_KEY), GeminiProvider({ null }).generate(prompt).single())
    }

    @Test fun incompleteBlockedAndEmptyStreams() = runBlocking {
        for ((data, expected) in listOf(
            fragment to Failure.INTERRUPTED, end to Failure.EMPTY,
            """data: {"promptFeedback":{"blockReason":"SAFETY"}}""" to Failure.BLOCKED,
            """data: {"candidates":[{"finishReason":"MAX_TOKENS"}]}""" to Failure.LIMIT,
            "data: {" to Failure.INVALID_RESPONSE)) {
            var count = 0
            val events = provider { chain -> count++; reply(chain, 200, data) }.generate(prompt).toList()
            assertEquals(GenerationEvent.Error(expected), events.last())
            assertEquals(1, count)
            assertFalse(events.contains(GenerationEvent.Complete))
        }
    }

    @Test fun transientFailures() = runBlocking {
        var count = 0
        val api = provider { chain ->
            if (++count == 1) throw java.io.IOException()
            reply(chain, 200, fragment + end)
        }
        assertEquals(GenerationEvent.Complete, api.generate(prompt).toList().last())
        assertEquals(2, count)
        val timeout = provider { throw java.net.SocketTimeoutException() }
        assertEquals(GenerationEvent.Error(Failure.TIMEOUT), timeout.generate(prompt).single())
        val invalid = provider { chain -> reply(chain, 401, key) }
        assertEquals(ModelResult.Error(Failure.INVALID_KEY), invalid.validate(key))
    }

    @Test fun doesNotRetryAfterPartialText() = runBlocking {
        var attempts = 0
        val api = provider { chain ->
            attempts++
            val partial = fragment.toByteArray()
            val body = object : ResponseBody() {
                override fun contentType() = null
                override fun contentLength() = -1L
                override fun source(): okio.BufferedSource = (object : okio.Source {
                    private var sent = false
                    override fun read(sink: okio.Buffer, byteCount: Long): Long {
                        if (!sent) {
                            sent = true
                            sink.write(partial)
                            return partial.size.toLong()
                        }
                        throw java.io.IOException("dropped mid-stream")
                    }
                    override fun timeout() = okio.Timeout.NONE
                    override fun close() {}
                }).buffer()
            }
            Response.Builder().request(chain.request()).code(200).protocol(Protocol.HTTP_1_1)
                .message("test").body(body).build()
        }
        val events = api.generate(prompt).toList()
        assertEquals(listOf(GenerationEvent.Fragment("Olá"), GenerationEvent.Error(Failure.CONNECTION)), events)
        assertEquals(1, attempts)
    }

    @Test fun sseErrorPacketStopsWithoutRetry() = runBlocking {
        var attempts = 0
        val api = provider { chain ->
            attempts++
            reply(chain, 200, fragment + """data: {"error":{"code":503,"message":"unavailable"}}""" + "\n\n")
        }
        val events = api.generate(prompt).toList()
        assertEquals(listOf(GenerationEvent.Fragment("Olá"), GenerationEvent.Error(Failure.UNAVAILABLE)), events)
        assertEquals(1, attempts)
    }

    @Test fun cancellationCancelsHttpCall() = runBlocking {
        val entered = CountDownLatch(1)
        val call = AtomicReference<Call>()
        val api = provider { chain ->
            call.set(chain.call())
            entered.countDown()
            while (!chain.call().isCanceled()) Thread.sleep(5)
            throw java.io.IOException()
        }
        val collect = launch(Dispatchers.IO) { api.generate(prompt).collect() }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        collect.cancelAndJoin()
        assertTrue(call.get().isCanceled())
    }
}
