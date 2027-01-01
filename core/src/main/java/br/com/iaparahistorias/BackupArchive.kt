package br.com.iaparahistorias

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** ZIP container for versioned backups. Entries are stored deflated; integrity comes from the manifest. */
object BackupArchive {

    /** Writes manifest.json first, then every file in [files] (path relative to [root]). Atomic via .part rename. */
    fun pack(root: File, manifest: BackupManifest, out: File) {
        val part = File(out.parentFile, out.name + ".part")
        FileOutputStream(part).use { raw ->
            ZipOutputStream(raw.buffered()).use { zip ->
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(manifest.toJson().toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                for (entry in manifest.entries) {
                    val file = File(root, entry.path)
                    require(file.isFile && file.length() == entry.size) { "Arquivo de backup ausente: ${entry.path}" }
                    zip.putNextEntry(ZipEntry(entry.path))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
        if (!part.renameTo(out)) {
            part.copyTo(out, overwrite = true)
            part.delete()
        }
        part.delete()
    }

    /** Extracts every entry into [dest], validating names and sizes. Caller must verify checksums. */
    fun extract(archive: File, dest: File): List<File> {
        val extracted = mutableListOf<File>()
        var total = 0L
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (!isSafeEntryPath(name)) throw BackupException("Entrada insegura no backup: $name")
                val target = File(dest, name)
                if (!target.canonicalFile.path.startsWith(dest.canonicalFile.path + File.separator))
                    throw BackupException("Entrada fora do diretório de restauração: $name")
                if (entry.isDirectory) {
                    if (!target.isDirectory && !target.mkdirs()) throw BackupException("Não foi possível criar pasta no backup.")
                    zip.closeEntry()
                    continue
                }
                if (entry.size > BACKUP_MAX_ENTRY_BYTES) throw BackupException("Entrada grande demais: $name")
                total += entry.size
                if (total > BACKUP_MAX_TOTAL_BYTES || extracted.size >= BACKUP_MAX_ENTRIES)
                    throw BackupException("Backup excede os limites de restauração.")
                target.parentFile?.mkdirs()
                val output = target.outputStream()
                try {
                    val buffer = ByteArray(65536)
                    var written = 0L
                    while (true) {
                        val count = zip.read(buffer)
                        if (count == -1) break
                        written += count
                        if (written > BACKUP_MAX_ENTRY_BYTES) throw BackupException("Entrada grande demais: $name")
                        output.write(buffer, 0, count)
                    }
                    if (entry.size >= 0 && written != entry.size)
                        throw BackupException("Arquivo incompleto no backup: $name")
                } finally {
                    output.close()
                }
                extracted.add(target)
                zip.closeEntry()
            }
        }
        return extracted
    }

    /** Reads the first zip entry (manifest.json) without extracting the rest. */
    fun readManifest(archive: File): org.json.JSONObject {
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "manifest.json") {
                    val bytes = zip.readBytes()
                    return org.json.JSONObject(String(bytes, Charsets.UTF_8))
                }
                zip.closeEntry()
            }
        }
        throw BackupException("Manifesto ausente no backup.")
    }

    fun isZip(file: File): Boolean {
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() < 4) return false
            val head = ByteArray(4)
            raf.readFully(head)
            return head.contentEquals(byteArrayOf(0x50, 0x4b, 0x03, 0x04)) ||
                head.contentEquals(byteArrayOf(0x50, 0x4b, 0x05, 0x06))
        }
    }
}
