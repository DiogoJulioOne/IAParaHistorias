package br.com.iaparahistorias

import android.content.Context
import android.os.Build
import br.com.iaparahistorias.magic.MagicLibraryBackup
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Versioned backup container (format "iapbackup") on top of the existing JSON export.
 *
 * A backup is a ZIP archive with a signed-content manifest (SHA-256 per entry) and
 * an optional AES-256-GCM encryption layer. Stories are stored as the same JSON
 * payload produced by [Backup], keeping full compatibility with the legacy
 * Configurações → Dados export/import. The Biblioteca Mágica plugs in through
 * [MagicLibraryBackup]; no production schema is assumed here.
 *
 * Restore is additive and non-destructive: it validates the manifest and every
 * checksum before touching the database, and the stories import runs inside the
 * existing Room transaction. Credentials (Gemini key, GitHub token) are never
 * part of the payload.
 */
class VersionedBackup(
    private val context: Context,
    private val db: Library,
    private val magicBackup: MagicLibraryBackup? = null,
    private val magicDatabase: File? = null
) {
    private val backup = Backup(context, db)

    /** Writes a backup file to [dest]. [password] enables whole-archive encryption. */
    suspend fun create(dest: File, scopes: Set<String> = setOf(BACKUP_SECTION_STORIES),
                       password: String? = null): File {
        require(dest.parentFile?.isDirectory == true) { "Destino de backup inválido." }
        val pass = password?.takeIf { it.isNotBlank() }
        val staging = stagingDir()
        try {
            val included = mutableListOf<String>()
            if (BACKUP_SECTION_STORIES in scopes) {
                File(staging, "stories.json").writeText(backup.exportPayload().toString())
                included += BACKUP_SECTION_STORIES
            }
            magicBackup?.let { impl ->
                val source = magicDatabase
                if (BACKUP_SECTION_MAGIC in scopes && source != null && source.isFile) {
                    val payload = File(staging, "magic-library/payload.bin")
                    payload.parentFile?.mkdirs()
                    impl.export(source, payload)
                    included += BACKUP_SECTION_MAGIC
                }
            }
            val files = staging.walkTopDown().filter { it.isFile }
                .map { it.relativeTo(staging).path.replace(File.separatorChar, '/') }.toList().sorted()
            require(files.isNotEmpty()) { "Não há dados para exportar no escopo informado." }
            val (name, code) = appVersion()
            val entries = files.map { path ->
                val file = File(staging, path)
                BackupManifestEntry(path, file.length(), sha256(file))
            }
            val manifest = BackupManifest(System.currentTimeMillis(), name, code, included, entries)
            val zip = File(staging.parentFile, ".${UUID.randomUUID()}.zip")
            var temp: File? = zip
            try {
                BackupArchive.pack(staging, manifest, zip)
                val final = if (pass != null) {
                    val cipher = File(staging.parentFile, ".${UUID.randomUUID()}.iapb")
                    temp = cipher
                    BackupCipher.encrypt(zip, pass, cipher)
                    cipher
                } else zip
                if (!final.renameTo(dest)) {
                    final.copyTo(dest, overwrite = true)
                    final.delete()
                }
            } finally {
                temp?.delete()
                zip.delete()
            }
            return dest
        } finally {
            staging.deleteRecursively()
        }
    }

    /** Reads and validates the manifest without extracting payloads. */
    fun inspect(file: File, password: String? = null): BackupManifest {
        require(file.isFile) { "Arquivo de backup não encontrado." }
        val work = stagingDir()
        try {
            val zip = materializeZip(file, password, work)
            return BackupManifest.parse(BackupArchive.readManifest(zip))
        } finally {
            work.deleteRecursively()
        }
    }

    /**
     * Validates and applies a backup. Only supported scopes are restored; a backup
     * containing scopes this version cannot handle fails before any data is touched.
     * Returns the manifest of the applied backup.
     */
    suspend fun restore(file: File, password: String? = null): BackupManifest {
        require(file.isFile) { "Arquivo de backup não encontrado." }
        val work = stagingDir()
        try {
            val zip = materializeZip(file, password, work)
            require(BackupArchive.isZip(zip)) { "O arquivo não é um backup válido." }
            val manifest = BackupManifest.parse(BackupArchive.readManifest(zip))
            require(manifest.scopes.all { it == BACKUP_SECTION_STORIES || it == BACKUP_SECTION_MAGIC }) {
                "Backup contém escopos não suportados por esta versão."
            }
            val extracted = File(work, "extracted")
            extracted.mkdirs()
            BackupArchive.extract(zip, extracted)
            for (entry in manifest.entries) {
                val target = File(extracted, entry.path)
                require(target.isFile && target.length() == entry.size && sha256(target) == entry.sha256) {
                    "Integridade do backup falhou em: ${entry.path}"
                }
            }
            if (BACKUP_SECTION_MAGIC in manifest.scopes) {
                val impl = magicBackup
                requireNotNull(impl) { "Este backup inclui a Biblioteca Mágica, ainda não suportada." }
                val payload = manifest.entries.map { File(extracted, it.path) }
                    .firstOrNull { it.path.contains("magic-library/") }
                requireNotNull(payload?.takeIf { it.isFile }) { "Dados da Biblioteca Mágica ausentes no backup." }
                impl.restore(requireNotNull(magicDatabase), payload)
            }
            if (BACKUP_SECTION_STORIES in manifest.scopes) {
                val payload = File(extracted, "stories.json")
                require(payload.isFile) { "Backup sem dados de histórias." }
                backup.importPayload(JSONObject(payload.readText()))
            }
            return manifest
        } finally {
            work.deleteRecursively()
        }
    }

    private fun materializeZip(file: File, password: String?, work: File): File {
        val zip = File(work, "archive.zip")
        if (BackupCipher.isEncrypted(file)) {
            val pass = requireNotNull(password?.takeIf { it.isNotBlank() }) {
                "Este backup está protegido por senha."
            }
            BackupCipher.decrypt(file, pass, zip)
        } else {
            file.copyTo(zip)
        }
        return zip
    }

    private fun stagingDir(): File =
        File(context.filesDir, ".backup-${UUID.randomUUID()}").also { it.mkdirs() }

    @Suppress("DEPRECATION")
    private fun appVersion(): Pair<String, Long> {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else info.versionCode.toLong()
        return (info.versionName ?: "") to code
    }
}
