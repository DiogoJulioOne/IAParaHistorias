package br.com.iaparahistorias

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupInfrastructureTest {
    @get:Rule val folder = TemporaryFolder()

    private fun manifestJson(entries: JSONArrayLike = JSONArrayLike()): JSONObject = JSONObject()
        .put("format", BACKUP_FORMAT).put("formatVersion", BACKUP_FORMAT_VERSION)
        .put("createdAt", 1L)
        .put("app", JSONObject().put("versionName", "4.0").put("versionCode", 24))
        .put("scopes", org.json.JSONArray(listOf(BACKUP_SECTION_STORIES)))
        .put("entries", entries.array)

    private inner class JSONArrayLike {
        val array = org.json.JSONArray()
        fun entry(path: String, content: String): JSONArrayLike {
            array.put(JSONObject().put("path", path).put("size", content.toByteArray().size.toLong())
                .put("sha256", sha256Bytes(content.toByteArray())))
            return this
        }
    }

    private fun sha256Bytes(bytes: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun write(name: String, content: String): File =
        File(folder.root, name).apply { parentFile?.mkdirs(); writeText(content) }

    @Test fun manifestRoundTrip() {
        val file = write("a.txt", "hello")
        val manifest = BackupManifest(123L, "4.0", 24, listOf(BACKUP_SECTION_STORIES),
            listOf(BackupManifestEntry("a.txt", file.length(), sha256(file))))
        val parsed = BackupManifest.parse(manifest.toJson())
        assertEquals(manifest.createdAt, parsed.createdAt)
        assertEquals(manifest.entries, parsed.entries)
        assertEquals(manifest.scopes, parsed.scopes)
        assertEquals(24L, parsed.appVersionCode)
    }

    @Test fun manifestRejectsWrongFormatAndVersion() {
        assertThrows(BackupException::class.java) {
            BackupManifest.parse(JSONObject().put("format", "other").put("formatVersion", 1))
        }
        assertThrows(BackupException::class.java) {
            BackupManifest.parse(manifestJson().put("formatVersion", BACKUP_FORMAT_VERSION + 1))
        }
        assertThrows(BackupException::class.java) {
            BackupManifest.parse(manifestJson().put("formatVersion", 0))
        }
    }

    @Test fun manifestRejectsUnsafePaths() {
        for (path in listOf("../evil", "a/../../b", "/abs", "C:\\win", "a\\b", "a//b", "", "a/./b")) {
            assertFalse("path should be rejected: $path", isSafeEntryPath(path))
            val bad = manifestJson(JSONArrayLike().entry(path, "x"))
            assertThrows("manifest should reject $path", BackupException::class.java) {
                BackupManifest.parse(bad)
            }
        }
        assertTrue(isSafeEntryPath("stories.json"))
        assertTrue(isSafeEntryPath("magic-library/payload.bin"))
    }

    @Test fun manifestRejectsDuplicateEntriesAndBadDigest() {
        val dup = manifestJson(JSONArrayLike().entry("a.txt", "x").entry("a.txt", "x"))
        assertThrows(BackupException::class.java) { BackupManifest.parse(dup) }
        val badDigest = JSONObject().put("format", BACKUP_FORMAT).put("formatVersion", 1)
            .put("app", JSONObject()).put("scopes", org.json.JSONArray())
            .put("entries", org.json.JSONArray(listOf(
                JSONObject().put("path", "a.txt").put("size", 1).put("sha256", "zz"))))
        assertThrows(BackupException::class.java) { BackupManifest.parse(badDigest) }
    }

    @Test fun archiveRoundTrip() {
        val root = File(folder.root, "root").apply { mkdirs() }
        write("root/stories.json", """{"version":2,"stories":[]}""")
        File(root, "magic-library").mkdirs()
        write("root/magic-library/payload.bin", "magic-bytes")
        val entries = listOf("magic-library/payload.bin", "stories.json").map { path ->
            val f = File(root, path)
            BackupManifestEntry(path, f.length(), sha256(f))
        }
        val manifest = BackupManifest(1L, "t", 1, listOf(BACKUP_SECTION_STORIES, BACKUP_SECTION_MAGIC), entries)
        val zip = File(folder.root, "out.zip")
        BackupArchive.pack(root, manifest, zip)
        assertTrue(BackupArchive.isZip(zip))

        val parsed = BackupManifest.parse(BackupArchive.readManifest(zip))
        assertEquals(2, parsed.entries.size)

        val dest = File(folder.root, "extracted")
        val files = BackupArchive.extract(zip, dest)
        assertEquals(3, files.size) // manifest.json + 2 payloads
        assertTrue(File(dest, "manifest.json").isFile)
        assertEquals("""{"version":2,"stories":[]}""", File(dest, "stories.json").readText())
        assertEquals("magic-bytes", File(dest, "magic-library/payload.bin").readText())
    }

    @Test fun archiveRejectsTraversalEntries() {
        val zip = File(folder.root, "evil.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("../evil.txt"))
            z.write("pwned".toByteArray())
            z.closeEntry()
        }
        assertThrows(BackupException::class.java) {
            BackupArchive.extract(zip, File(folder.root, "dest"))
        }
        assertFalse(File(folder.root, "evil.txt").exists())
    }

    @Test fun archiveRejectsNonZip() {
        val fake = write("fake.zip", "not a zip at all")
        assertFalse(BackupArchive.isZip(fake))
    }

    @Test fun cipherRoundTrip() {
        val plain = write("plain.zip", "payload-data")
        val encrypted = File(folder.root, "secret.iapb")
        BackupCipher.encrypt(plain, "senha-forte", encrypted)
        assertTrue(BackupCipher.isEncrypted(encrypted))
        assertFalse(BackupCipher.isEncrypted(plain))

        val out = File(folder.root, "decrypted.zip")
        BackupCipher.decrypt(encrypted, "senha-forte", out)
        assertEquals("payload-data", out.readText())
    }

    @Test fun cipherRejectsWrongPasswordAndTruncation() {
        val plain = write("plain2.zip", "payload-data")
        val encrypted = File(folder.root, "secret2.iapb")
        BackupCipher.encrypt(plain, "right", encrypted)
        assertThrows(BackupException::class.java) {
            BackupCipher.decrypt(encrypted, "wrong", File(folder.root, "bad.zip"))
        }
        val truncated = File(folder.root, "trunc.iapb")
        encrypted.copyTo(truncated)
        truncated.writeBytes(truncated.readBytes().dropLast(10).toByteArray())
        assertThrows(BackupException::class.java) {
            BackupCipher.decrypt(truncated, "right", File(folder.root, "bad2.zip"))
        }
    }

    @Test fun manifestChecksumDetectsTampering() {
        // Zip whose stories.json content does not match the manifest digest/size.
        val original = "original".toByteArray()
        val manifest = BackupManifest(1L, "t", 1, listOf(BACKUP_SECTION_STORIES),
            listOf(BackupManifestEntry("stories.json", original.size.toLong(), sha256Bytes(original))))
        val zip = File(folder.root, "tamper.zip")
        java.util.zip.ZipOutputStream(zip.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("manifest.json"))
            z.write(manifest.toJson().toString().toByteArray())
            z.closeEntry()
            z.putNextEntry(ZipEntry("stories.json"))
            z.write("tampered!".toByteArray())
            z.closeEntry()
        }
        val dest = File(folder.root, "verify")
        BackupArchive.extract(zip, dest)
        val target = File(dest, "stories.json")
        assertNotEquals(manifest.entries.single().sha256, sha256(target))
        assertNotEquals(manifest.entries.single().size, target.length())
    }
}
