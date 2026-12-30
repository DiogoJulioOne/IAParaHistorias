package br.com.iaparahistorias

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class ApiKeyStore(context: Context, private val alias: String = "gemini_api_v1") {
    private val file = AtomicFile(File(context.noBackupFilesDir, "$alias.bin"))
    private val store get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun encryptionKey(): SecretKey {
        val existing = store.getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(spec)
            generateKey()
        }
    }

    fun hasKey() = file.baseFile.exists()

    fun save(value: String) = synchronized(lock) {
        require(value.isNotBlank() && value.length <= 1024)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey())
        val bytes = value.toByteArray()
        val encrypted = try { cipher.doFinal(bytes) } finally { bytes.fill(0) }
        check(cipher.iv.size == IV_SIZE)
        val output = file.startWrite()
        try {
            output.write(cipher.iv)
            output.write(encrypted)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    fun read(): String? = synchronized(lock) {
        if (!hasKey()) return@synchronized null
        val stored = file.readFully()
        require(stored.size > IV_SIZE + 16)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val key = requireNotNull(store.getKey(alias, null) as? SecretKey)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, stored, 0, IV_SIZE))
        val bytes = cipher.doFinal(stored, IV_SIZE, stored.size - IV_SIZE)
        try { bytes.decodeToString() } finally { bytes.fill(0) }
    }

    fun remove() = synchronized(lock) {
        store.deleteEntry(alias)
        file.delete()
    }

    private companion object {
        const val IV_SIZE = 12
        val lock = Any()
    }
}
