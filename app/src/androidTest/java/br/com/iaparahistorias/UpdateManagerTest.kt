package br.com.iaparahistorias

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.UUID

class UpdateManagerTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application

    private fun exercise(status: Int, test: suspend (UpdateManager, () -> Int) -> Unit) = runBlocking {
        val alias = UUID.randomUUID().toString()
        val store = ApiKeyStore(app, alias)
        store.save("teste")
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            assertEquals("Bearer teste", chain.request().header("Authorization"))
            if (status == 0) throw IOException("offline")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("teste").code(status).body("""{"tag_name":"v9.0","body":"Uma novidade",
                    "assets":[{"name":"IAParaHistorias-99999.apk","id":42,"size":1024,
                    "state":"uploaded","digest":"sha256:${"a".repeat(64)}"}]}""".toResponseBody()).build()
        }.build()
        val manager = withContext(Dispatchers.Main) { UpdateManager(app, GitHubUpdates(client), store, alias) }
        try {
            withTimeout(10000) {
                manager.state.first { !it.busy }
                test(manager) { calls }
            }
        } finally {
            manager.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            store.remove()
            app.deleteSharedPreferences(alias)
        }
    }

    @Test fun automaticOfferAndManualCheck() = exercise(200) { manager, calls ->
        assertEquals(1, calls())
        assertTrue(manager.state.value.offer)
        assertEquals("Uma novidade", manager.state.value.release?.notes)
        assertTrue(manager.lastCheck.contains("disponível"))
        withContext(Dispatchers.Main) {
            manager.dismissOffer()
            assertFalse(manager.state.value.offer)
            manager.check()
            manager.check()
        }
        manager.state.first { !it.busy }
        assertFalse(manager.state.value.offer)
        assertEquals(2, calls())
        assertTrue(manager.configured)
    }

    @Test fun offlineIsSilent() = exercise(0) { manager, calls ->
        assertEquals(1, calls())
        assertFalse(manager.state.value.offer)
        assertTrue(manager.lastCheck.contains("conexão"))
    }

    @Test fun invalidStoredTokenUsesPublicApi() = runBlocking {
        val alias = UUID.randomUUID().toString()
        val store = ApiKeyStore(app, alias)
        store.save("teste")
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            val authorized = chain.request().header("Authorization") != null
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("teste").code(if (authorized) 401 else 200)
                .body("""{"tag_name":"v9.0","body":"Uma novidade","assets":[{"name":"IAParaHistorias-99999.apk","id":42,"size":1024,"state":"uploaded","digest":"sha256:${"a".repeat(64)}"}]}""".toResponseBody())
                .build()
        }.build()
        val manager = withContext(Dispatchers.Main) { UpdateManager(app, GitHubUpdates(client), store, alias) }
        try {
            withTimeout(10000) {
                val state = manager.state.first { !it.busy }
                assertEquals(2, calls)
                assertFalse(state.authError)
                assertTrue(state.offer)
                assertEquals("Uma novidade", state.release?.notes)
            }
        } finally {
            manager.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            store.remove()
            app.deleteSharedPreferences(alias)
        }
    }

    @Test fun dismissedOfferDoesNotRepeatUnlessForced() = exercise(200) { manager, calls ->
        assertTrue(manager.state.value.offer)
        withContext(Dispatchers.Main) {
            manager.dismissOffer(recordDismissal = true)
            manager.check(automatic = true)
        }
        manager.state.first { !it.busy }
        assertEquals(2, calls())
        assertFalse(manager.state.value.offer)
        withContext(Dispatchers.Main) {
            manager.check(automatic = true, forceOffer = true)
        }
        manager.state.first { !it.busy }
        assertEquals(3, calls())
        assertTrue(manager.state.value.offer)
    }

    @Test fun corruptedCredentialFallsBackToPublicApi() = runBlocking {
        val alias = UUID.randomUUID().toString()
        val store = ApiKeyStore(app, alias)
        store.save("teste")
        val file = java.io.File(app.noBackupFilesDir, "$alias.bin")
        val bytes = file.readBytes()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        file.writeBytes(bytes)
        var authorization: String? = "pendente"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            authorization = chain.request().header("Authorization")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("teste").code(200)
                .body("""{"tag_name":"v9.0","body":"Pública","assets":[{"name":"IAParaHistorias-99999.apk","id":42,"size":1024,"state":"uploaded","digest":"sha256:${"b".repeat(64)}"}]}""".toResponseBody())
                .build()
        }.build()
        val manager = withContext(Dispatchers.Main) { UpdateManager(app, GitHubUpdates(client), store, alias) }
        try {
            withTimeout(10000) {
                val state = manager.state.first { !it.busy }
                assertNull(authorization)
                assertFalse(state.authError)
                assertTrue(state.offer)
                assertEquals("Pública", state.release?.notes)
            }
        } finally {
            manager.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            store.remove()
            app.deleteSharedPreferences(alias)
        }
    }

    private fun releaseBody(code: Int) = """{"tag_name":"v9.9","body":"Notas","assets":[{"name":"IAParaHistorias-$code.apk","id":42,"size":1024,"state":"uploaded","digest":"sha256:${"a".repeat(64)}"}]}"""

    private fun githubWithRelease(code: Int): GitHubUpdates {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("teste").code(200).body(releaseBody(code).toResponseBody()).build()
        }.build()
        return GitHubUpdates(client)
    }

    private suspend fun checkRemote(code: Int) = runBlocking {
        val alias = UUID.randomUUID().toString()
        val store = ApiKeyStore(app, alias)
        val manager = withContext(Dispatchers.Main) { UpdateManager(app, githubWithRelease(code), store, alias) }
        try {
            withTimeout(10000) {
                val state = manager.state.first { !it.busy }
                if (code <= installedCode()) {
                    assertNull("versão $code não pode oferecer instalação", state.release)
                    assertNull(state.availableVersion)
                    assertFalse(state.offer)
                    assertFalse(state.ready)
                    assertTrue(state.message.contains("atualizado"))
                } else {
                    assertEquals(code.toLong(), state.release?.code?.toLong())
                    assertFalse(state.ready)
                }
            }
        } finally {
            manager.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            store.remove()
            app.deleteSharedPreferences(alias)
        }
    }

    private fun installedCode(): Long = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(
        app.packageManager.getPackageInfo(app.packageName, 0))

    @Test fun equalRemoteVersionStaysUpdated() = runBlocking {
        checkRemote(installedCode().toInt())
    }

    @Test fun newerRemoteVersionIsOfferedWithoutReadyInstall() = runBlocking {
        checkRemote((installedCode() + 1).toInt())
    }

    @Test fun olderRemoteVersionStaysUpdated() = runBlocking {
        checkRemote((installedCode() - 1).toInt())
    }

    @Test fun installedVersionChangesWhileOfferIsOpen() = runBlocking {
        val alias = UUID.randomUUID().toString()
        val store = ApiKeyStore(app, alias)
        val installed = app.packageManager.getPackageInfo(app.packageName, 0)
        val code = installedCode().toInt() + 1
        val manager = withContext(Dispatchers.Main) {
            UpdateManager(app, githubWithRelease(code), store, alias) { installed }
        }
        try {
            withTimeout(10000) {
                val initial = manager.state.first { !it.busy }
                assertTrue(initial.offer)
                assertEquals("9.9", initial.availableVersion)
                withContext(Dispatchers.Main) {
                    installed.versionName = "9.9"
                    if (android.os.Build.VERSION.SDK_INT >= 28) installed.longVersionCode = code.toLong()
                    else {
                        @Suppress("DEPRECATION")
                        installed.versionCode = code
                    }
                    manager.checkIfDue()
                    assertEquals("9.9", manager.version)
                    assertNull(manager.state.value.release)
                    assertNull(manager.state.value.availableVersion)
                    assertFalse(manager.state.value.offer)
                    assertFalse(manager.state.value.ready)
                    assertTrue(manager.lastCheck.contains("atualizado"))
                }
            }
        } finally {
            manager.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            store.remove()
            app.deleteSharedPreferences(alias)
        }
    }

    @Test fun staleDownloadedApkIsRemovedWhenUpToDate() = runBlocking {
        val alias = UUID.randomUUID().toString()
        val store = ApiKeyStore(app, alias)
        val apkFile = java.io.File(app.cacheDir, "updates/update.apk")
        apkFile.parentFile?.mkdirs()
        apkFile.writeBytes(byteArrayOf(1, 2, 3))
        val manager = withContext(Dispatchers.Main) {
            UpdateManager(app, githubWithRelease(installedCode().toInt()), store, alias)
        }
        try {
            withTimeout(10000) {
                val state = manager.state.first { !it.busy }
                assertTrue(state.message.contains("atualizado"))
                assertFalse(state.offer)
                assertFalse(state.ready)
                assertFalse("APK em cache deve ser removado", apkFile.exists())
            }
        } finally {
            manager.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            apkFile.delete()
            store.remove()
            app.deleteSharedPreferences(alias)
        }
    }

    @Test fun checksWithoutStoredToken() = runBlocking {
        val alias = UUID.randomUUID().toString()
        val store = ApiKeyStore(app, alias)
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            assertNull(chain.request().header("Authorization"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("teste").code(200)
                .body("""{"tag_name":"v1.0","body":"Atual","assets":[{"name":"IAParaHistorias-1.apk","id":7,"size":100,"state":"uploaded","digest":"sha256:${"c".repeat(64)}"}]}""".toResponseBody())
                .build()
        }.build()
        val manager = withContext(Dispatchers.Main) { UpdateManager(app, GitHubUpdates(client), store, alias) }
        try {
            withTimeout(10000) {
                val state = manager.state.first { !it.busy }
                assertEquals(1, calls)
                assertFalse(manager.configured)
                assertFalse(state.authError)
                assertFalse(state.offer)
                assertTrue(state.message.contains("atualizado"))
            }
        } finally {
            manager.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            app.deleteSharedPreferences(alias)
        }
    }
}
