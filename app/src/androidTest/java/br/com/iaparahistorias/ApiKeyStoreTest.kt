package br.com.iaparahistorias

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.KeyStore
import java.util.UUID

class ApiKeyStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun encryptedReplaceAndRemove() {
        val alias = UUID.randomUUID().toString()
        val store = ApiKeyStore(context, alias)
        val file = File(context.noBackupFilesDir, "$alias.bin")
        val fake = "fake-only-" + UUID.randomUUID()
        try {
            assertNull(store.read())
            store.save(fake)
            val original = file.readBytes()
            assertFalse(original.decodeToString().contains(fake))
            assertEquals(fake, ApiKeyStore(context, alias).read())
            val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(alias, null)
            assertNull(key.encoded)
            store.save(fake)
            assertFalse(original.take(12) == file.readBytes().take(12))
            store.save("replacement")
            assertEquals("replacement", store.read())
            val corrupt = file.readBytes()
            corrupt[corrupt.lastIndex] = (corrupt.last().toInt() xor 1).toByte()
            file.writeBytes(corrupt)
            assertTrue(runCatching { store.read() }.isFailure)
        } finally { store.remove() }
        assertFalse(file.exists())
        assertNull(store.read())
    }

    @Test fun acrossProcessRestart() {
        val phase = InstrumentationRegistry.getArguments().getString("phase") ?: return
        val store = ApiKeyStore(context, "fake_restart_test")
        val fake = "test-only-no-network"
        if (phase == "save") store.save(fake)
        else try { assertEquals(fake, store.read()) } finally { store.remove() }
    }
}
