package br.com.iaparahistorias

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.iaparahistorias.magic.MagicLibraryBackup
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class VersionedBackupTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val path = UUID.randomUUID().toString()
    private lateinit var room: Stories
    private val db get() = room.library()

    @Before fun start() {
        room = Room.databaseBuilder(app, Stories::class.java, path)
            .addMigrations(migration, continuityMigration, openingMigration, memoryMigration,
                embeddingMigration, summaryMigration).build()
    }

    private val extraDbs = mutableListOf<Pair<Stories, String>>()

    @After fun finish() {
        room.close()
        app.deleteDatabase(path)
        for ((extra, name) in extraDbs) {
            extra.close()
            app.deleteDatabase(name)
        }
        extraDbs.clear()
    }

    private suspend fun story(): Book {
        val item = Book(title = "A ponte", summary = "", genre = "", style = "", cover = "", mode = AUTHOR)
        return item.copy(id = db.saveBook(item))
    }

    private fun outFile(name: String = "backup") = File(app.cacheDir, "$name-${UUID.randomUUID()}")

    @Test fun storiesRoundTripPreservesData() = runBlocking {
        val image = File(app.filesDir, "cover-${UUID.randomUUID()}.png")
        image.writeBytes(byteArrayOf(1, 2, 3, 4, 5))
        try {
            val book = story().let { db.book(it.id)!!.copy(cover = image.path) }
            db.saveBook(book)
            db.save(Entry(book = book.id, kind = CHAPTER, status = OFFICIAL, text = "A torre",
                title = "Cap. 1", number = 1))
            db.save(Entry(book = book.id, kind = MEMORY, status = "Aprovada", text = "O medalhão de Lia",
                image = image.path))

            val file = outFile()
            try {
                VersionedBackup(app, db).create(file)
                val manifest = VersionedBackup(app, db).inspect(file)
                assertTrue(manifest.scopes.contains(BACKUP_SECTION_STORIES))
                assertTrue(manifest.entries.any { it.path == "stories.json" })

                val other = isolatedDb()
                val restored = VersionedBackup(app, other.library()).restore(file)
                assertTrue(restored.scopes.contains(BACKUP_SECTION_STORIES))
                val copy = other.library().books().first().single()
                assertEquals("A ponte", copy.title)
                val chapters = other.library().entries(copy.id, CHAPTER).first()
                assertEquals("A torre", chapters.single().text)
                val memory = other.library().entries(copy.id, MEMORY).first().single()
                assertEquals("O medalhão de Lia", memory.text)
                assertTrue(image.readBytes().contentEquals(File(memory.image).readBytes()))
                assertEquals(1, db.books().first().size) // original untouched
            } finally { file.delete() }
        } finally { image.delete() }
    }

    @Test fun corruptFileRejectedAndNothingImported() = runBlocking {
        val file = outFile()
        file.writeBytes("isto não é um backup".toByteArray())
        try {
            val other = isolatedDb()
            try {
                assertThrows(Exception::class.java) {
                    kotlinx.coroutines.runBlocking { VersionedBackup(app, other.library()).restore(file) }
                }
                assertTrue(other.library().books().first().isEmpty())
            } finally { other.close() }
        } finally { file.delete() }
    }

    @Test fun truncatedBackupRejected() = runBlocking {
        val book = story()
        val file = outFile()
        try {
            VersionedBackup(app, db).create(file)
            val bytes = file.readBytes()
            file.writeBytes(bytes.take(bytes.size / 2).toByteArray())
            val other = isolatedDb()
            try {
                assertThrows(Exception::class.java) {
                    kotlinx.coroutines.runBlocking { VersionedBackup(app, other.library()).restore(file) }
                }
                assertTrue(other.library().books().first().isEmpty())
            } finally { other.close() }
        } finally { file.delete() }
    }

    @Test fun incompatibleManifestVersionRejected() = runBlocking {
        val file = File(app.cacheDir, "v99-${UUID.randomUUID()}.zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(JSONObject().put("format", BACKUP_FORMAT).put("formatVersion", 99)
                .put("app", JSONObject()).put("scopes", org.json.JSONArray(listOf("stories")))
                .put("entries", org.json.JSONArray()).toString().toByteArray())
            zip.closeEntry()
        }
        try {
            val thrown = assertThrows(BackupException::class.java) {
                VersionedBackup(app, db).inspect(file)
            }
            assertNotNull(thrown)
        } finally { file.delete() }
    }

    @Test fun missingEntryFailsBeforeImport() = runBlocking {
        val file = File(app.cacheDir, "ghost-${UUID.randomUUID()}.zip")
        val payload = """{"version":2,"stories":[]}"""
        val ghostSha = "0".repeat(64)
        val manifest = JSONObject().put("format", BACKUP_FORMAT).put("formatVersion", BACKUP_FORMAT_VERSION)
            .put("createdAt", 1L).put("app", JSONObject().put("versionName", "t").put("versionCode", 1))
            .put("scopes", org.json.JSONArray(listOf("stories")))
            .put("entries", org.json.JSONArray(listOf(
                JSONObject().put("path", "stories.json").put("size", payload.toByteArray().size.toLong())
                    .put("sha256", sha256String(payload.toByteArray())),
                JSONObject().put("path", "ghost.bin").put("size", 3L).put("sha256", ghostSha))))
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.toString().toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("stories.json"))
            zip.write(payload.toByteArray())
            zip.closeEntry()
        }
        try {
            val other = isolatedDb()
            try {
                assertThrows(Exception::class.java) {
                    kotlinx.coroutines.runBlocking { VersionedBackup(app, other.library()).restore(file) }
                }
                assertTrue(other.library().books().first().isEmpty())
            } finally { other.close() }
        } finally { file.delete() }
    }

    @Test fun encryptedBackupRequiresPassword() = runBlocking {
        story()
        val file = outFile()
        try {
            VersionedBackup(app, db).create(file, password = "segr3do")
            assertTrue(BackupCipher.isEncrypted(file))
            assertThrows(Exception::class.java) {
                kotlinx.coroutines.runBlocking { VersionedBackup(app, db).restore(file) }
            }
            assertThrows(Exception::class.java) {
                kotlinx.coroutines.runBlocking { VersionedBackup(app, db).restore(file, "errada") }
            }
            val other = isolatedDb()
            try {
                VersionedBackup(app, other.library()).restore(file, "segr3do")
                assertEquals(1, other.library().books().first().size)
            } finally { other.close() }
        } finally { file.delete() }
    }

    @Test fun archiveContainsOnlyPayloadEntries() = runBlocking {
        story()
        val file = outFile()
        try {
            VersionedBackup(app, db).create(file)
            val names = mutableListOf<String>()
            java.util.zip.ZipInputStream(file.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    names += entry.name
                    zip.closeEntry()
                }
            }
            assertEquals(listOf("manifest.json", "stories.json"), names.sorted())
            val stories = java.util.zip.ZipInputStream(file.inputStream()).use { zip ->
                generateSequence { zip.nextEntry }.first { it.name == "stories.json" }
                zip.readBytes().toString(Charsets.UTF_8)
            }
            val lower = stories.lowercase()
            assertFalse(lower.contains("apikey") || lower.contains("api_key") || lower.contains("gemini_key"))
        } finally { file.delete() }
    }

    @Test fun magicScopePlumbing() = runBlocking {
        val magicDb = File(app.cacheDir, "magic-${UUID.randomUUID()}.db")
        magicDb.writeBytes("magic-data".toByteArray())
        val fake = object : MagicLibraryBackup {
            override fun hasContent(databaseFile: File) = databaseFile.isFile
            override fun export(databaseFile: File, dest: File) { dest.writeBytes(databaseFile.readBytes()) }
            override fun validate(payload: File) = payload.isFile
            override fun restore(databaseFile: File, payload: File) { databaseFile.writeBytes(payload.readBytes()) }
        }
        val file = outFile()
        try {
            VersionedBackup(app, db, fake, magicDb)
                .create(file, scopes = setOf(BACKUP_SECTION_MAGIC), password = null)
            val manifest = VersionedBackup(app, db, fake, magicDb).inspect(file)
            assertTrue(manifest.scopes.contains(BACKUP_SECTION_MAGIC))
            assertTrue(manifest.entries.any { it.path.startsWith("magic-library/") })

            val restoredMagic = File(app.cacheDir, "magic-out-${UUID.randomUUID()}.db")
            try {
                restoredMagic.writeBytes("old".toByteArray())
                VersionedBackup(app, db, fake, restoredMagic).restore(file)
                assertEquals("magic-data", restoredMagic.readText())
            } finally { restoredMagic.delete() }
        } finally { file.delete(); magicDb.delete() }
    }

    private fun isolatedDb(): Stories {
        val name = UUID.randomUUID().toString()
        val instance = Room.databaseBuilder(app, Stories::class.java, name)
            .addMigrations(migration, continuityMigration, openingMigration, memoryMigration,
                embeddingMigration, summaryMigration).build()
        extraDbs += instance to name
        return instance
    }

    private fun sha256String(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
