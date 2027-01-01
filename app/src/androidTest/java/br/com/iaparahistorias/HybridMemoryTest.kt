package br.com.iaparahistorias

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class HybridMemoryTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var room: Stories
    private val db get() = room.library()
    private fun local() = LocalEmbeddings(app.assets)
    private fun search() = HybridMemorySearch(room, SemanticMemorySearch(room, ::local))

    @Before fun open() {
        room = Room.inMemoryDatabaseBuilder(app, Stories::class.java).build()
    }

    @After fun close() = room.close()

    private suspend fun story(mode: String = AUTHOR) =
        db.saveBook(Book(title = "Arco", summary = "", genre = "", style = "", cover = "", mode = mode))

    private suspend fun index(book: Long) = EmbeddingIndexer(room.embeddings(), local()).index(book)
    private suspend fun save(book: Long, text: String, status: String = OFFICIAL) =
        db.save(Entry(book = book, kind = MEMORY, text = text, status = status))

    @Test fun fallbackAndNoEvidence() = runBlocking {
        val id = story()
        val memory = save(id, "O anel de prata caiu no rio.")
        val query = "anel"
        val unavailable = SemanticMemorySearch(room, { LocalEmbeddings { byteArrayOf(1) } })
        val engine = SemanticMemorySearch(room, ::local)
        val incomplete = search().search(id, query)
        assertTrue(incomplete.fallback)
        index(id)
        val suspended = SemanticMemorySearch(room, ::local) { awaitCancellation() }
        val cases = listOf(HybridMemorySearch(room, unavailable), HybridMemorySearch(room, suspended, 100),
            HybridMemorySearch(room, engine, resourcesAvailable = { false }))
        for (test in cases) {
            val result = test.search(id, query)
            assertTrue(result.fallback)
            assertEquals(incomplete.matches, result.matches)
            assertEquals(memory.id, result.matches.single().owner)
        }
        assertTrue(search().search(id, "123").fallback)
        assertTrue(search().search(id, "Quem inventou o rádio?").matches.isEmpty())
        assertTrue(search().search(id, "Quem inventou o rádio?").snapshot.memory.isEmpty())
        assertFalse(search().search(id, query).fallback)
        save(id, "O segundo anel foi perdido.")
        val pending = search().search(id, query)
        assertTrue(pending.fallback)
        assertEquals(2, pending.matches.size)
    }

    @Test fun privacyAndRevisions() = runBlocking {
        val id = story(IMMERSIVE)
        val other = story()
        save(other, "O tesouro do farol")
        val person = db.save(Entry(book = id, kind = CHARACTER, title = "Nila", text = "{}", audience = "Nila"))
        db.save(Entry(book = id, kind = KNOWLEDGE, text = "O tesouro secreto", audience = "Nila",
            metadata = """{"subject":${person.id}}""", status = OFFICIAL))
        db.save(Entry(book = id, kind = DIARY, text = "Tesouro do jogador", audience = PLAYER_ONLY))
        val source = db.save(Entry(book = id, kind = CHAPTER, text = "Tesouro na ponte", status = OFFICIAL))
        val dependent = db.save(Entry(book = id, kind = MEMORY, text = "Tesouro na ponte", sourceId = source.id))
        val old = save(id, "O tesouro é de prata.")
        save(id, "Tesouro descartado", DISCARDED)
        save(id, "Tesouro em revisão", REVIEW)
        val states = listOf(DRAFT, SUGGESTION, "Em discussão")
        states.forEach { save(id, "O tesouro de $it", it) }
        index(id)
        index(other)
        db.save(source.copy(text = "O portão abriu."), true)
        db.save(old.copy(text = "O tesouro é de ouro.", status = "Corrigida"))
        assertEquals(REVIEW, db.get(id, dependent.id)!!.status)
        index(id)
        val before = db.all(id)
        val result = search().search(id, "tesouro")
        assertTrue(result.matches.map { it.status }.containsAll(states))
        assertTrue(result.context.contains("de ouro"))
        for (word in listOf("prata", "farol", "secreto", "jogador", "ponte", "descartado", "em revisão")) {
            assertFalse(word, result.context.contains(word))
        }
        assertTrue(search().search(id, "tesouro", "Nila").context.contains("tesouro secreto"))
        assertTrue(search().search(id, "tesouro", PLAYER_ONLY).context.contains("Tesouro do jogador"))
        assertEquals(before, db.all(id))
    }

    @Test fun cancellationAndChangeDuringSearch() = runBlocking {
        val id = story()
        val old = save(id, "A chave da torre")
        index(id)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val engine = SemanticMemorySearch(room, ::local) {
            started.complete(Unit)
            release.await()
        }
        val search = HybridMemorySearch(room, engine, 10000)
        val task = async { search.search(id, "chave") }
        withTimeout(5000) { started.await() }
        db.save(old.copy(status = DISCARDED))
        release.complete(Unit)
        assertTrue(task.await().matches.isEmpty())
        val waiting = CompletableDeferred<Unit>()
        val blocked = SemanticMemorySearch(room, ::local) {
            waiting.complete(Unit)
            awaitCancellation()
        }
        save(id, "A chave do templo")
        index(id)
        val cancelled = async { HybridMemorySearch(room, blocked, 10000).search(id, "chave") }
        withTimeout(5000) { waiting.await() }
        cancelled.cancelAndJoin()
        assertTrue(cancelled.isCancelled)
    }

    @Test fun modesAndContextBudget() = runBlocking {
        for (mode in modes) {
            val id = story(mode)
            val scene = db.save(Entry(book = id, kind = SCENE, text = "O portão se fechou.", status = OFFICIAL))
            val rule = db.save(Entry(book = id, kind = RULES, text = "A magia tem um preço.", status = OFFICIAL))
            repeat(4) { save(id, "portão $it " + "madeira ".repeat(150)) }
            index(id)
            val state = db.state(id)
            val result = search().search(id, "Continue a cena do portão", limit = 2000)
            assertEquals(mode, result.snapshot.book.mode)
            assertEquals(scene.id, result.snapshot.active!!.id)
            assertEquals(state, result.snapshot.state)
            assertTrue(result.context.length <= 2000)
            assertTrue(result.context.contains(scene.text))
            assertTrue(result.context.contains(rule.text))
            assertEquals(result.snapshot.memory.size, result.snapshot.memory.distinctBy { it.body.trim() }.size)
            assertEquals(state, db.state(id))
        }
    }
}
