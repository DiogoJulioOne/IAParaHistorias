package br.com.iaparahistorias

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.RoomDatabase
import androidx.test.platform.app.InstrumentationRegistry
import br.com.iaparahistorias.magic.MagicLibraryDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

// A fixture verifies the Room boundary without defining the production library schema.
@Entity
internal data class IsolationMarker(@PrimaryKey val id: Long)

@Database(entities = [IsolationMarker::class], version = 1, exportSchema = false)
internal abstract class IsolationDatabase : MagicLibraryDatabase()

class DatabaseIsolationTest {
    private inline fun <T : RoomDatabase, R> T.withDatabase(action: (T) -> R): R =
        try { action(this) } finally { close() }

    @Test fun separateFilesAndIndependentReopening() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(app.cacheDir, UUID.randomUUID().toString())
        assertTrue(directory.mkdir())
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getDatabasePath(name: String): File = File(directory, name)
        }
        val stories = context.getDatabasePath(StoryDatabase.FILE_NAME)
        val library = context.getDatabasePath(MagicLibraryDatabase.FILE_NAME)
        try {
            assertEquals("literatura.db", stories.name)
            assertNotEquals(stories, library)
            val id = StoryDatabase.open(context).withDatabase { db ->
                db.library().saveBook(Book(title = "Teste", summary = "", genre = "", style = "", cover = ""))
            }
            assertTrue(stories.isFile)
            assertFalse(library.exists())
            MagicLibraryDatabase.builder(context, IsolationDatabase::class.java).build().withDatabase { db ->
                db.openHelper.writableDatabase.execSQL("INSERT INTO IsolationMarker(id) VALUES(1)")
            }
            assertTrue(library.isFile)
            StoryDatabase.open(context).withDatabase { db ->
                assertEquals("Teste", db.library().book(id)?.title)
                assertEquals(7, db.openHelper.readableDatabase.version)
                db.openHelper.readableDatabase.query("SELECT name FROM sqlite_master WHERE name='IsolationMarker'")
                    .use { assertEquals(0, it.count) }
            }
            MagicLibraryDatabase.builder(context, IsolationDatabase::class.java).build().withDatabase { db ->
                db.openHelper.readableDatabase.query("SELECT id FROM IsolationMarker").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(1L, it.getLong(0))
                }
                db.openHelper.readableDatabase.query("SELECT name FROM sqlite_master WHERE name='Book'")
                    .use { assertEquals(0, it.count) }
            }
        } finally {
            SQLiteDatabase.deleteDatabase(library)
            SQLiteDatabase.deleteDatabase(stories)
            assertTrue(directory.delete())
        }
    }
}
