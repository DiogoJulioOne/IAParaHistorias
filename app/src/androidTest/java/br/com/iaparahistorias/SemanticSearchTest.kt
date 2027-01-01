package br.com.iaparahistorias

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class SemanticSearchTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var room: Stories
    private val db get() = room.library()
    private val search get() = SemanticMemorySearch(room, ::local)
    private fun local() = LocalEmbeddings(app.assets)

    @Before fun open() {
        room = Room.inMemoryDatabaseBuilder(app, Stories::class.java).build()
    }

    @After fun close() = room.close()

    private suspend fun story() = db.saveBook(Book(title = "Porto", summary = "", genre = "", style = "", cover = ""))
    private suspend fun index(book: Long) = EmbeddingIndexer(room.embeddings(), local()).index(book)
    private suspend fun memory(book: Long, text: String, status: String = OFFICIAL) =
        db.save(Entry(book = book, kind = MEMORY, text = text, status = status))

    @Test fun realSearchRespectsStoryStatesAndFilters() = runBlocking {
        val book = story()
        val other = story()
        val text = "O anel de ouro foi escondido no templo."
        val original = memory(book, text)
        memory(book, text, DRAFT)
        memory(other, text)
        memory(book, "ouro do castelo", DISCARDED)
        memory(book, "ouro do reino", REVIEW)
        memory(book, "ouro do porto", "Em discussão")
        memory(book, "ouro da mina", SUGGESTION)
        memory(book, "ouro da ilha", DRAFT)
        memory(book, "12345")
        index(book)
        index(other)
        val state = db.state(book)
        val entries = db.all(book)
        val hits = search.search(book, text, 10)
        assertEquals(4, hits.size)
        assertEquals(original.id, hits.first().source.owner)
        assertEquals(1.0, hits.first().similarity, 1e-6)
        assertEquals(setOf(OFFICIAL, "Em discussão", SUGGESTION, DRAFT), hits.map { it.source.status }.toSet())
        assertTrue(hits.zipWithNext().all { (a, b) -> a.similarity >= b.similarity })
        assertEquals(hits.take(2), search.search(book, text, 2))
        assertEquals(hits.take(1), search.search(book, text, filter = SemanticFilter(onlyFacts = true)))
        assertTrue(search.search(book, text, filter = SemanticFilter(kinds = setOf(CHAPTER))).isEmpty())
        assertTrue(search.search(book, text, filter = SemanticFilter(categories = setOf("Mortes"))).isEmpty())
        assertTrue(search.search(book, "   ").isEmpty())
        assertTrue(search.search(book, "12345").isEmpty())
        assertTrue(search.search(book, text, 0).isEmpty())
        assertEquals(state, db.state(book))
        assertEquals(entries, db.all(book))
        db.removeBook(db.book(book)!!)
        assertTrue(search.search(book, text).isEmpty())
        assertEquals(1, search.search(other, text).size)
    }

    @Test fun privacyUsesSubjectAndRejectsAmbiguousNames() = runBlocking {
        val book = story()
        val lia = db.save(Entry(book = book, kind = CHARACTER, title = "Lia", text = """{"Apelidos":"Falcão, Luz"}""",
            audience = "Lia", status = OFFICIAL))
        val lina = db.save(lia.copy(id = 0, title = "Lina", audience = "Lina", text = """{"Apelidos":"Luz"}"""))
        val secret = db.save(Entry(book = book, kind = KNOWLEDGE, category = "Segredo", status = OFFICIAL,
            text = "A chave do poço", metadata = """{"subject":${lia.id}}""", audience = "Lia"))
        val note = db.save(Entry(book = book, kind = DIARY, text = "O poço", audience = PLAYER_ONLY))
        val public = memory(book, "A praça do poço")
        db.save(Entry(book = book, kind = MEMORY, category = "Segredos", text = "A senha do poço"))
        db.save(Entry(book = book, kind = KNOWLEDGE, text = "A porta do poço", category = "Desconhece", audience = "Lia"))
        index(book)
        suspend fun owners(viewer: String) = search.search(book, "poço", 20, SemanticFilter(viewer)).map { it.source.owner }.toSet()
        assertEquals(setOf(public.id), owners(PUBLIC))
        assertEquals(setOf(public.id, lina.id), owners("Lina"))
        assertEquals(setOf(public.id, lia.id, secret.id), owners("Falcão"))
        assertEquals(setOf(public.id, note.id), owners(PLAYER_ONLY))
        for (viewer in listOf("Luz", "", PRIVATE, "Outro")) assertTrue(owners(viewer).isEmpty())
    }

    @Test fun correctionsAndConcurrentChangesAreRevalidated() = runBlocking {
        val book = story()
        val old = memory(book, "O rei morreu no rio.")
        val chapter = db.save(Entry(book = book, kind = CHAPTER, text = old.text, status = OFFICIAL))
        val derived = db.save(Entry(book = book, kind = MEMORY, text = "O funeral", sourceId = chapter.id))
        index(book)
        val corrected = db.save(old.copy(text = "O rei sobreviveu.", status = "Corrigida"))
        assertEquals(listOf(derived.id), search.search(book, old.text).map { it.source.owner })
        db.save(chapter.copy(text = "O rei viajou para o norte."), true)
        assertEquals(REVIEW, db.get(book, derived.id)!!.status)
        index(book)
        val hits = search.search(book, old.text)
        assertEquals(setOf(chapter.id, corrected.id), hits.map { it.source.owner }.toSet())
        assertTrue(hits.none { old.text in it.source.body })
        assertEquals(corrected.revision, hits.single { it.source.owner == corrected.id }.revision)

        val scanned = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        val delayed = SemanticMemorySearch(room, ::local) {
            scanned.complete(Unit)
            proceed.await()
        }
        val task = async { delayed.search(book, corrected.text) }
        withTimeout(5000) { scanned.await() }
        db.save(corrected.copy(status = DISCARDED))
        proceed.complete(Unit)
        assertEquals(listOf(chapter.id), task.await().map { it.source.owner })
    }

    @Test fun simulatedTiesAndIncompatibleVectors() = runBlocking {
        val book = story()
        val first = memory(book, "Coroa")
        val second = memory(book, "Anel")
        val third = memory(book, "Cajado", "Corrigida")
        memory(book, "Coroa")
        val fake = object : EmbeddingProvider {
            override val model = EmbeddingModel("test", "1", 2)
            override suspend fun initialize() {}
            override suspend fun embed(texts: List<String>) = texts.map { floatArrayOf(1f, 0f) }
            override fun close() {}
        }
        EmbeddingIndexer(room.embeddings(), fake).index(book)
        val engine = SemanticMemorySearch(room, { fake })
        val expected = listOf(third.id, first.id, second.id)
        assertEquals(expected, engine.search(book, "ouro").map { it.source.owner })
        assertEquals(expected.take(2), engine.search(book, "ouro", 2).map { it.source.owner })
        assertTrue(search.search(book, "ouro").isEmpty())
        val sql = room.openHelper.writableDatabase
        sql.execSQL("UPDATE Embedding SET version='2' WHERE id=1")
        sql.execSQL("UPDATE Embedding SET vector=zeroblob(8) WHERE id=2")
        sql.execSQL("UPDATE Embedding SET vector=x'0000c07f00000000' WHERE id=3")
        assertTrue(engine.search(book, "ouro").isEmpty())
    }

    @Test fun unavailableModelLeavesFtsAvailable() = runBlocking {
        val book = story()
        memory(book, "A adaga de prata")
        index(book)
        val broken = SemanticMemorySearch(room, { LocalEmbeddings { byteArrayOf(1) } })
        assertTrue(runCatching { broken.search(book, "adaga") }.exceptionOrNull() is SemanticModelUnavailable)
        assertTrue(db.candidates(book, "adaga").memory.any { "adaga" in it.body })
    }
}
