package br.com.iaparahistorias

import android.content.Intent
import android.content.res.Configuration
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.UUID

class NarrativeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val path = UUID.randomUUID().toString()
    private lateinit var room: Stories
    private val db get() = room.library()

    @Before fun start() {
        room = Room.databaseBuilder(app, Stories::class.java, path).addMigrations(migration, continuityMigration, openingMigration, memoryMigration, embeddingMigration, summaryMigration).build()
    }

    @After fun finish() {
        room.close()
        app.deleteDatabase(path)
    }

    private suspend fun story(mode: String = AUTHOR): Book {
        val item = Book(title = "A ponte", summary = "", genre = "", style = "", cover = "", mode = mode)
        return item.copy(id = db.saveBook(item))
    }

    private suspend fun context(book: Book, prompt: String, limit: Int, viewer: String = "") =
        db.candidates(book.id, prompt, viewer).memory.joinToString("\n") { it.body }.take(limit)

    @Test fun persistenceAndIsolation() = runBlocking {
        val a = story()
        val b = story()
        db.save(Entry(book = a.id, kind = MEMORY, text = "O medalhão de Lia", status = "Aprovada"))
        room.close()
        start()
        assertTrue(context(a, "medalhão", 4000).contains("Lia"))
        assertFalse(context(b, "medalhão", 4000).contains("Lia"))
    }

    @Test fun longStory() = runBlocking {
        val book = story()
        val chapters = (1..250).map { number ->
            Entry(id = number.toLong(), book = book.id, kind = CHAPTER, number = number,
                title = "Travessia", status = OFFICIAL,
                text = if (number == 1) "O monarca guardou a chave de âmbar." else "A jornada continua.")
        }
        db.importBooks(listOf(book.copy(id = 0) to chapters))
        val saved = db.books().first().first { it.id != book.id }
        val context = context(saved, "O rei", 4000)
        assertTrue(context.contains("âmbar"))
        assertTrue(context.length <= 4000)
    }

    @Test fun individualKnowledge() = runBlocking {
        val book = story(IMMERSIVE)
        val secret = Entry(book = book.id, kind = KNOWLEDGE, title = "Chave", text = "escondida em Roma",
            status = "Aprovada", audience = "Lia", category = "Sabe")
        db.save(secret)
        db.save(secret.copy(audience = "Rui", category = "Desconhece", text = "Segredo em Paris"))
        assertTrue(context(book, "Chave", 4000, "Lia").contains("Roma"))
        val context = context(book, "Chave", 4000, "Rui")
        assertFalse(context.contains("Roma") || context.contains("Paris"))
        assertFalse(secret.visibleTo(PLAYER_ONLY))
    }

    @Test fun correctionAndContradictions() = runBlocking {
        val book = story()
        val first = db.save(Entry(book = book.id, kind = MEMORY, title = "Cor", text = "verde", status = "Aprovada"))
        val update = first.copy(id = 0, text = "azul")
        assertTrue(update.conflicts(first))
        db.save(update.copy(id = first.id, status = "Corrigida"), true)
        val context = context(book, "Cor", 4000)
        assertTrue(context.contains("azul"))
        assertFalse(context.contains("verde"))
        assertEquals("verde", db.versions(book.id, first.id).first().text)
    }

    @Test fun approveAndRestore() = runBlocking {
        val book = story()
        val draft = db.save(Entry(book = book.id, kind = CHAPTER, status = DRAFT, text = "A torre"))
        assertFalse(context(book, "torre", 4000).contains("torre"))
        db.save(draft.copy(status = OFFICIAL), true)
        assertEquals("A torre", db.candidates(book.id, "torre").excerpt)
        assertEquals(OFFICIAL, db.candidates(book.id, "torre").active!!.status)
        db.save(draft.copy(text = "O castelo"), true)
        val old = db.versions(book.id, draft.id).first()
        db.save(old.copy(id = draft.id, parent = 0, kind = CHAPTER, status = DRAFT), true)
        assertEquals("A torre", db.get(book.id, draft.id)!!.text)
    }

    @Test fun backupRoundTrip() = runBlocking {
        val book = story()
        val chapter = db.save(Entry(book = book.id, kind = CHAPTER, status = OFFICIAL, text = "A torre"))
        db.save(chapter.copy(text = "O castelo", status = DRAFT), true)
        val file = java.io.File(app.cacheDir, UUID.randomUUID().toString())
        try {
            val backup = Backup(app, db)
            backup.export(android.net.Uri.fromFile(file))
            backup.restore(android.net.Uri.fromFile(file))
            val restored = db.books().first().first { it.id != book.id }
            val item = db.entries(restored.id, CHAPTER).first().single()
            assertEquals("O castelo", item.text)
            assertEquals("A torre", db.versions(restored.id, item.id).single().text)
        } finally { file.delete() }
    }

    @Test fun themesAndNavigation() {
        val prefs = app.getSharedPreferences("configuracao", 0)
        val previous = prefs.all["dark"] as? Boolean
        try {
            for (legacyDark in listOf(false, true)) {
                prefs.edit().putBoolean("dark", legacyDark).commit()
                val intent = Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val screen = instrumentation.startActivitySync(intent)
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    val night = screen.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                    assertEquals(Configuration.UI_MODE_NIGHT_YES, night)
                    assertEquals(0xff101013.toInt(), screen.getColor(R.color.paper))
                    (screen.findViewById<LinearLayout>(R.id.regnumNav).getChildAt(1) as LinearLayout)
                        .performClick()
                    assertEquals(View.VISIBLE, screen.findViewById<Button>(R.id.action).visibility)
                    screen.findViewById<View>(R.id.back).performClick()
                    assertEquals(View.VISIBLE, screen.findViewById<View>(R.id.home).visibility)
                    screen.finish()
                }
                instrumentation.waitForIdleSync()
            }
        } finally {
            val editor = prefs.edit()
            if (previous == null) editor.remove("dark") else editor.putBoolean("dark", previous)
            editor.commit()
        }
    }
}
