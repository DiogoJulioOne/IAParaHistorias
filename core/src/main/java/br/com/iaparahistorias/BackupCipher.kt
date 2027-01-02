package br.com.iaparahistorias

import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Optional whole-archive encryption for backups.
 * Layout: magic "IAPB" | version 0x01 | salt(16) | iv(12) | AES-256-GCM ciphertext of the ZIP bytes.
 * Uses platform JCA primitives (PBKDF2WithHmacSHA256 + AES/GCM); no custom algorithms.
 */
object BackupCipher {
    private const val MAGIC = "IAPB"
    private const val VERSION: Byte = 1
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val ITERATIONS = 210_000
    private const val KEY_BITS = 256

    fun isEncrypted(file: File): Boolean {
        file.inputStream().use { input ->
            val head = ByteArray(4)
            return input.read(head) == 4 && String(head, Charsets.US_ASCII) == MAGIC
        }
    }

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded, "AES")
    }

    fun encrypt(zip: File, password: String, out: File) {
        require(password.isNotBlank()) { "Senha de backup vazia." }
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        val body = cipher.doFinal(zip.readBytes())
        out.outputStream().use { output ->
            output.write(MAGIC.toByteArray(Charsets.US_ASCII))
            output.write(byteArrayOf(VERSION))
            output.write(salt)
            output.write(iv)
            output.write(body)
        }
    }

    fun decrypt(file: File, password: String, out: File) {
        file.inputStream().use { input ->
            val magic = ByteArray(4)
            if (input.read(magic) != 4 || String(magic, Charsets.US_ASCII) != MAGIC)
                throw BackupException("Arquivo de backup corrompido.")
            val version = input.read()
            if (version != VERSION.toInt()) throw BackupException("Criptografia de backup incompatível.")
            val salt = ByteArray(SALT_BYTES).also { readFully(input, it) }
            val iv = ByteArray(IV_BYTES).also { readFully(input, it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
            val plain = try {
                cipher.doFinal(input.readBytes())
            } catch (_: Exception) {
                throw BackupException("Senha incorreta ou backup corrompido.")
            }
            out.writeBytes(plain)
        }
    }

    private fun readFully(input: java.io.InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val count = input.read(buffer, offset, buffer.size - offset)
            if (count == -1) throw BackupException("Backup criptografado incompleto.")
            offset += count
        }
    }
}
