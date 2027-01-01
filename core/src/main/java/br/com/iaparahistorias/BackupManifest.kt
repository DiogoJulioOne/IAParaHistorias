package br.com.iaparahistorias

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

const val BACKUP_FORMAT = "iapbackup"
const val BACKUP_FORMAT_VERSION = 1
const val BACKUP_SECTION_STORIES = "stories"
const val BACKUP_SECTION_MAGIC = "magic-library"

const val BACKUP_MAX_ENTRIES = 8192
const val BACKUP_MAX_TOTAL_BYTES = 4L * 1024 * 1024 * 1024
const val BACKUP_MAX_ENTRY_BYTES = 512L * 1024 * 1024

class BackupException(message: String) : java.io.IOException(message)

data class BackupManifestEntry(val path: String, val size: Long, val sha256: String)

data class BackupManifest(
    val createdAt: Long,
    val appVersionName: String,
    val appVersionCode: Long,
    val scopes: List<String>,
    val entries: List<BackupManifestEntry>
) {
    fun toJson(): JSONObject = JSONObject()
        .put("format", BACKUP_FORMAT)
        .put("formatVersion", BACKUP_FORMAT_VERSION)
        .put("createdAt", createdAt)
        .put("app", JSONObject().put("versionName", appVersionName).put("versionCode", appVersionCode))
        .put("scopes", JSONArray(scopes))
        .put("entries", JSONArray(entries.map {
            JSONObject().put("path", it.path).put("size", it.size).put("sha256", it.sha256)
        }))

    companion object {
        fun parse(raw: JSONObject): BackupManifest {
            if (raw.optString("format") != BACKUP_FORMAT) throw BackupException("Formato de backup não reconhecido.")
            val version = raw.optInt("formatVersion", -1)
            if (version < 1 || version > BACKUP_FORMAT_VERSION)
                throw BackupException("Versão de backup incompatível ($version).")
            val app = raw.optJSONObject("app") ?: JSONObject()
            val entries = raw.optJSONArray("entries") ?: JSONArray()
            if (entries.length() > BACKUP_MAX_ENTRIES) throw BackupException("Backup com entradas demais.")
            val seen = HashSet<String>()
            val list = (0 until entries.length()).map { i ->
                val item = entries.getJSONObject(i)
                val path = item.getString("path")
                if (!isSafeEntryPath(path) || !seen.add(path))
                    throw BackupException("Caminho inválido no manifesto: $path")
                val size = item.getLong("size")
                if (size < 0 || size > BACKUP_MAX_ENTRY_BYTES) throw BackupException("Tamanho inválido: $path")
                val digest = item.optString("sha256")
                if (!digest.matches(Regex("[a-f0-9]{64}"))) throw BackupException("Integridade ausente: $path")
                BackupManifestEntry(path, size, digest)
            }
            val scopes = raw.optJSONArray("scopes")?.let { array ->
                (0 until array.length()).map { array.getString(it) }
            } ?: listOf(BACKUP_SECTION_STORIES)
            return BackupManifest(raw.optLong("createdAt"), app.optString("versionName"),
                app.optLong("versionCode"), scopes, list)
        }
    }
}

/** Rejects absolute paths, traversal, separators and drive prefixes inside archives. */
fun isSafeEntryPath(path: String): Boolean {
    if (path.isEmpty() || path.length > 512 || path.startsWith("/") || path.startsWith("\\")) return false
    if (path.contains('\\') || path.contains(':') || path.contains('\u0000')) return false
    return path.split('/').none { it.isEmpty() || it == "." || it == ".." }
}

fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(65536)
        while (true) {
            val count = input.read(buffer)
            if (count == -1) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
