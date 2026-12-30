package br.com.iaparahistorias

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class GitHubUpdatesTest {
    private val content = "arquivo de teste".toByteArray()
    private val digest = MessageDigest.getInstance("SHA-256").digest(content).toHexString()
    private val release = Release("2.7", 9, "Novidades", 42, content.size.toLong(), digest)

    private fun api(handler: (Request, Response.Builder) -> Response) =
        GitHubUpdates(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            handler(request, Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .message("teste").code(200).body(content.toResponseBody()))
        }.build())

    @Test fun metadataUsesAssetVersionAndDigest() = runBlocking {
        val client = api { request, response ->
            assertEquals("/repos/DiogoJulioOne/IAParaHistorias/releases/latest", request.url.encodedPath)
            assertEquals("Bearer teste", request.header("Authorization"))
            response.body("""{"tag_name":"v2.7","body":"Novidades","assets":[
                {"name":"IAParaHistorias-9.apk.sha256"},
                {"name":"IAParaHistorias-9.apk","state":"uploaded","id":42,
                "size":${content.size},"digest":"sha256:$digest"}]}""".toResponseBody()).build()
        }
        assertEquals(release, client.latest("teste"))
    }

    @Test fun downloadDoesNotForwardCredentials() = runBlocking {
        val client = api { request, response ->
            if (request.url.host == "api.github.com") {
                assertEquals("Bearer teste", request.header("Authorization"))
                assertEquals("application/octet-stream", request.header("Accept"))
                response.code(302).header("Location", "https://release-assets.githubusercontent.com/test").build()
            } else {
                assertNull(request.header("Authorization"))
                response.build()
            }
        }
        val file = File.createTempFile("download", ".part")
        try {
            var progress = 0
            client.download("teste", release, file) { progress = it }
            assertArrayEquals(content, file.readBytes())
            assertEquals(100, progress)
        } finally { file.delete() }
        Unit
    }

    @Test fun rejectUnsafeRedirectAndDamagedFile() = runBlocking {
        val file = File.createTempFile("download", ".part")
        try {
            val redirect = api { _, response ->
                response.code(302).header("Location", "https://githubusercontent.com.example.org/test").build()
            }
            val direct = api { _, response -> response.build() }
            for ((client, asset) in listOf(redirect to release, direct to release.copy(size = 200),
                direct to release.copy(digest = "0".repeat(64)))) {
                assertTrue(runCatching { client.download("teste", asset, file) {} }.exceptionOrNull() is UpdateError)
            }
        } finally { file.delete() }
        Unit
    }

    @Test fun cancellationStopsTheNetworkRead() = kotlinx.coroutines.runBlocking {
        val entered = java.util.concurrent.CountDownLatch(1)
        val client = GitHubUpdates(OkHttpClient.Builder().addInterceptor { chain ->
            entered.countDown()
            while (!chain.call().isCanceled()) Thread.sleep(5)
            throw java.io.IOException("cancelado")
        }.build())
        val file = File.createTempFile("download", ".part")
        try {
            val job = launch { client.download("teste", release, file) {} }
            kotlinx.coroutines.yield()
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
        } finally { file.delete() }
        Unit
    }

    @Test fun errorsNeverDisplayServerBody() = runBlocking {
        for (status in listOf(401, 403, 404, 429, 500)) {
            val client = api { _, response -> response.code(status).body("privado".toResponseBody()).build() }
            val error = runCatching { client.latest("teste") }.exceptionOrNull()
            assertTrue(error is UpdateError)
            assertFalse(error!!.message.orEmpty().contains("privado"))
            assertEquals(status in listOf(401, 403), (error as UpdateError).authentication)
        }
    }

    @Test fun publicReleaseOmitsAuthorization() = runBlocking {
        val client = api { request, response ->
            assertNull(request.header("Authorization"))
            response.body("""{"tag_name":"v2.7","body":"Novidades","assets":[
                {"name":"IAParaHistorias-9.apk","state":"uploaded","id":42,
                "size":${content.size},"digest":"sha256:$digest"}]}""".toResponseBody()).build()
        }
        assertEquals(release, client.latest(null))
        assertEquals(release, client.latest(""))
    }

    @Test fun rateLimitWaitsWithoutAskingForCredentials() = runBlocking {
        val client = api { _, response ->
            response.code(403).header("X-RateLimit-Remaining", "0")
                .header("X-RateLimit-Reset", "1893456000")
                .body("limite interno".toResponseBody()).build()
        }
        val error = runCatching { client.latest(null) }.exceptionOrNull() as UpdateError
        assertFalse(error.authentication)
        assertTrue(error.message.orEmpty().contains("Limite"))
        assertFalse(error.message.orEmpty().contains("limite interno"))
        assertEquals(1_893_456_000_000L, error.retryAt)
        assertEquals(1_893_456_000_000L, client.quietUntil)
    }
}
