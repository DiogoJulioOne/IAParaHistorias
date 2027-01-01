package br.com.iaparahistorias

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.UUID

class ContinuityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val path = UUID.randomUUID().toString()
    private lateinit var room: Stories
    private val db get() = room.library()

    @Before fun open() {
        room = Room.databaseBuilder(app, Stories::class.java, path)
            .addMigrations(migration, continuityMigration, openingMigration, memoryMigration, embeddingMigration, summaryMigration).build()
    }

    @After fun close() {
        room.close()
        app.deleteDatabase(path)
    }

    private suspend fun story(): Book {
        val book = Book(title = "A ponte", summary = "", genre = "", style = "", cover = "")
        return book.copy(id = db.saveBook(book))
    }

    @Test fun activeDraftSurvivesReopening() = runBlocking {
        val book = story()
        val first = db.save(Entry(book = book.id, kind = CHAPTER, number = 1, status = DRAFT, text = "Lia abriu a porta"))
        db.save(Entry(book = book.id, kind = CHAPTER, number = 9, status = OFFICIAL, text = "Fim"))
        db.activate(book.id, first.id)
        val before = db.state(book.id)!!
        db.save(first)
        assertEquals(before, db.state(book.id))
        room.close()
        open()
        val saved = db.candidates(book.id, "continue")
        assertEquals(before, saved.state)
        assertEquals(first.id, saved.active!!.id)
        assertEquals("Lia abriu a porta", saved.excerpt)
        val other = story()
        assertEquals("", db.candidates(other.id, "continue").excerpt)
        assertNull(db.get(other.id, first.id))
        assertFalse(db.candidates(other.id, "continue").memory.any { it.body.contains("Lia") })
    }

    @Test fun suggestionNeedsExplicitApplication() = runBlocking {
        val book = story()
        val draft = db.save(Entry(book = book.id, kind = CHAPTER, status = DRAFT, text = "A porta"))
        val base = db.state(book.id)!!
        val message = db.save(Entry(book = book.id, kind = CHAT, status = "Gerando", category = "Continuar",
            parent = draft.id, original = draft.text))
        val reply = message.copy(text = "Abriu.", status = SUGGESTION)
        assertTrue(db.finish(base, reply, Patch(book.id, draft.id)) { true })
        assertEquals(base, db.state(book.id))
        assertEquals(draft, db.get(book.id, draft.id))
        val next = db.applySuggestion(reply)!!
        assertEquals(DRAFT, next.status)
        assertEquals("A porta\n\nAbriu.", next.text)
        assertEquals(base.canonRev, db.state(book.id)!!.canonRev)
        assertEquals(base.workingRev + 1, db.state(book.id)!!.workingRev)
        assertNull(db.applySuggestion(reply))
        db.save(next.copy(status = OFFICIAL), true)
        assertEquals(base.canonRev + 1, db.state(book.id)!!.canonRev)
    }

    @Test fun changedCanonInvalidatesPreviouslyCompletedSuggestion() = runBlocking {
        val book = story()
        val draft = db.save(Entry(book = book.id, kind = CHAPTER, status = DRAFT, text = "A porta"))
        val base = db.state(book.id)!!
        val message = db.save(Entry(book = book.id, kind = CHAT, status = "Gerando", category = "Continuar",
            parent = draft.id, original = draft.text))
        val reply = message.copy(text = "Abriu.", status = SUGGESTION)
        assertTrue(db.finish(base, reply, Patch(book.id, draft.id)) { true })
        db.save(Entry(book = book.id, kind = MEMORY, title = "A porta", text = "Trancada", status = "Aprovada"))
        assertNull(db.applySuggestion(reply))
        assertEquals(draft, db.get(book.id, draft.id))
        assertEquals(base.canonRev + 1, db.state(book.id)!!.canonRev)
        assertEquals(base.workingRev, db.state(book.id)!!.workingRev)
    }

    @Test fun staleAndCancelledResponses() = runBlocking {
        val book = story()
        val draft = db.save(Entry(book = book.id, kind = CHAPTER, status = DRAFT, text = "A porta"))
        val base = db.state(book.id)!!
        val message = db.save(Entry(book = book.id, kind = CHAT, status = "Gerando"))
        db.save(draft.copy(text = "Na praça"))
        val updated = db.state(book.id)!!
        val patch = Patch(book.id, draft.id, "Torre")
        assertFalse(db.finish(base, message.copy(status = SUGGESTION, text = "Resposta"), patch) { true })
        assertEquals("Resposta", db.get(book.id, message.id)!!.text)
        assertEquals(updated, db.state(book.id))
        val cancelled = db.save(message.copy(id = 0))
        assertFalse(db.finish(updated, cancelled.copy(status = "Cancelada", text = "Parcial"), patch) { false })
        assertEquals(updated, db.state(book.id))
        assertEquals("Na praça", db.get(book.id, draft.id)!!.text)
        assertEquals("Parcial", db.get(book.id, cancelled.id)!!.text)
    }

    @Test fun streamRequiresMatchingDone() {
        val state = SceneState(5, 9, canonRev = 1, workingRev = 3)
        val stream = GenerationStream("id", state)
        val fragment = GenerationEvent.Fragment("Texto")
        assertThrows(IllegalArgumentException::class.java) { stream.receive("antigo", fragment) }
        assertEquals("Texto", stream.receive("id", fragment))
        assertThrows(IllegalStateException::class.java) { stream.completed() }
        stream.receive("id", GenerationEvent.Complete)
        assertEquals(Patch(5, 9), stream.completed())
        assertThrows(IllegalArgumentException::class.java) { stream.receive("id", fragment) }
    }

    @Test fun openingPersistsAndRetriesOnlyAfterFailure() = runBlocking {
        val book = Book(title = "Luz", genre = "Mistério", summary = "A investigação", style = "Breve",
            cover = "", opening = "Vento na estação")
        val saved = db.createStory(book, "As luzes se apagam às seis", null, GEMINI)
        val first = db.opening(saved.id)!!
        assertFalse(db.retryOpening(saved.id, GEMINI))
        room.close()
        open()
        assertEquals(saved.opening, db.book(saved.id)!!.opening)
        assertEquals(first, db.opening(saved.id))
        db.recoverInterrupted()
        assertTrue(db.retryOpening(saved.id, ALTERNATIVE))
        assertFalse(db.retryOpening(saved.id, GEMINI))
        val base = db.state(saved.id)!!
        val result = db.opening(saved.id)!!.copy(status = SUGGESTION, text = "A luz piscou.")
        assertTrue(db.finish(base, result, Patch(saved.id, null)) { true })
        assertFalse(db.retryOpening(saved.id, GEMINI))
        assertEquals(1, db.all(saved.id).count { it.category == OPENING })
        assertEquals(base, db.state(saved.id))
        val context = db.candidates(saved.id, "continue")
        assertEquals("A luz piscou.", context.recent.single().text)
        assertTrue(context.memory.any { it.body.contains("seis") })
        assertTrue(ContextAssembler.assemble(context, 16000, "", "").contains("Vento na estação"))
    }

    @Test fun migrateFromVersionSix() = migrationFrom(6)
    @Test fun migrateFromVersionFive() = migrationFrom(5)
    @Test fun migrateFromVersionFour() = migrationFrom(4)
    @Test fun migrateFromVersionThree() = migrationFrom(3)
    @Test fun migrateFromVersionTwo() = migrationFrom(2)

    private fun migrationFrom(version: Int) = runBlocking {
        room.close()
        val asset = "br.com.iaparahistorias.Stories/$version.json"
        val schema = instrumentation.context.assets.open(asset).bufferedReader().use { JSONObject(it.readText()) }
        val entities = schema.getJSONObject("database").getJSONArray("entities")
        SQLiteDatabase.openOrCreateDatabase(app.getDatabasePath(path), null).use { sqlite ->
            for (i in 0 until entities.length()) {
                val table = entities.getJSONObject(i)
                sqlite.execSQL(table.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")))
                for (key in listOf("indices", "contentSyncTriggers")) {
                    val list = table.optJSONArray(key) ?: continue
                    for (j in 0 until list.length()) {
                        sqlite.execSQL(if (key == "indices") list.getJSONObject(j).getString("createSql")
                            .replace("\${TABLE_NAME}", table.getString("tableName")) else list.getString(j))
                    }
                }
            }
            sqlite.execSQL("INSERT INTO Book(id,title,summary,genre,style,cover,created,updated,mode) VALUES (1,'História','','','','',1,1,'Autor')")
            sqlite.execSQL("""INSERT INTO Entry(book,kind,title,text,status,category,image,number,parent,time,usage,original)
                VALUES (1,'Capítulos','A torre','A chave','Rascunho','','',1,0,1,'',''),
                (1,'Personagens','Lia','{}','Aprovada','','',0,0,1,'',''),
                (1,'Memória','Fato','Livro','Aprovada','','',0,0,1,'',''),
                (1,'Conversa','Você','Olá','Conversa','','',0,0,1,'','')""")
            if (version >= 3) sqlite.execSQL("INSERT INTO SceneState(storyId,activeChapterId,sceneIndex,location,povMode,presentCharacterIds,immediateGoal,openConflicts,narrativeHooks,canonRev,workingRev,updatedAt) VALUES(1,1,0,'','','[]','','[]','[]',5,7,1)")
            sqlite.version = version
        }
        open()
        assertEquals("História", db.book(1)!!.title)
        assertEquals("", db.book(1)!!.opening)
        assertNull(db.opening(1))
        if (version >= 3) assertEquals(7L, db.state(1)!!.workingRev)
        assertEquals(4, db.all(1).size)
        assertEquals("A chave", db.candidates(1, "continue").excerpt)
        assertEquals("Lia", db.get(1, 2)!!.title)
    }
}
