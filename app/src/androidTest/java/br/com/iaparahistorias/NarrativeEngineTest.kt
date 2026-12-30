package br.com.iaparahistorias

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class NarrativeEngineTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application

    private class TestProvider : AIProvider {
        val requests = java.util.concurrent.CopyOnWriteArrayList<GenerationRequest>()
        var memoryReply: String? = null
        var hold: CompletableDeferred<Unit>? = null
        var fail: Failure? = null
        override suspend fun validate(key: String) = ModelResult.Available(listOf(GEMINI))
        override fun generate(request: GenerationRequest) = flow {
            requests.add(request)
            if (request.json) {
                emit(GenerationEvent.Fragment(requireNotNull(memoryReply)))
                emit(GenerationEvent.Complete)
                return@flow
            }
            emit(GenerationEvent.Fragment("Primeiro trecho"))
            hold?.await()
            val error = fail
            if (error != null) emit(GenerationEvent.Error(error))
            else {
                emit(GenerationEvent.Fragment(" e conclusão."))
                emit(GenerationEvent.Complete)
            }
        }
    }

    private fun exercise(test: suspend (Studio, TestProvider) -> Unit) = runBlocking {
        val path = UUID.randomUUID().toString()
        val room = Room.databaseBuilder(app, Stories::class.java, path).build()
        val provider = TestProvider()
        val studio = Studio(app, room.library(), provider)
        try { withTimeout(20000) { test(studio, provider) } }
        finally {
            studio.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            room.close()
            app.deleteDatabase(path)
        }
    }

    private fun book(mode: String) = Book(title = "Marés", summary = "Uma antiga dívida", style = "Lírico",
        genre = "Mistério", cover = "", opening = "Ao amanhecer", mode = mode)

    private suspend fun create(studio: Studio, mode: String): Book {
        val saved = CompletableDeferred<Book>()
        withContext(Dispatchers.Main) {
            studio.create(book(mode), "A maré sobe à noite", null) { saved.complete(it) }
            studio.create(book(mode), "", null) { error("Duplicação") }
        }
        return saved.await()
    }

    @Test fun automaticOpeningAndContinuation() = exercise { studio, provider ->
        for (mode in modes) {
            val saved = create(studio, mode)
            studio.running.first { !it }
            assertEquals(1, studio.db.all(saved.id).count { it.category == OPENING })
            val opening = studio.db.opening(saved.id)!!
            assertEquals(SUGGESTION, opening.status)
            assertEquals("Primeiro trecho e conclusão.", opening.text)
            val request = provider.requests.last()
            for (field in listOf("Marés", mode, "Lírico", "Mistério", "Ao amanhecer", "dívida", "maré sobe"))
                assertTrue(request.prompt.contains(field))
            when (mode) {
                AUTHOR -> assertTrue(request.instructions.contains("coautora"))
                NARRATOR -> assertTrue(request.instructions.contains("terceira pessoa"))
                IMMERSIVE -> assertTrue(request.instructions.contains("Nunca decida ações"))
            }
            val before = studio.db.state(saved.id)
            withContext(Dispatchers.Main) {
                studio.continueStory(saved)
                studio.continueStory(saved)
            }
            studio.running.first { !it }
            val continued = provider.requests.last()
            assertTrue(continued.prompt.contains(opening.text))
            assertTrue(continued.instructions.contains("Continue a partir"))
            assertTrue(continued.instructions.contains("${studio.responseWords} palavras"))
            assertEquals(request.model, continued.model)
            val timing = studio.timings.getValue(saved.id)
            assertTrue(timing.contextChars > 0)
            assertTrue(timing.firstFragmentMs!! in timing.preparationMs..timing.totalMs)
            assertEquals(before, studio.db.state(saved.id))
            assertEquals(3, studio.db.entries(saved.id, CHAT).first().size)
        }
        assertEquals(6, provider.requests.size)
    }

    @Test fun cancellationAndStaleRevision() = exercise { studio, provider ->
        provider.hold = CompletableDeferred()
        val saved = create(studio, AUTHOR)
        val db = studio.db
        val before = db.state(saved.id)
        db.entries(saved.id, CHAT).first { it.singleOrNull()?.text == "Primeiro trecho" }
        withContext(Dispatchers.Main) { studio.cancel() }
        studio.running.first { !it }
        assertEquals("Cancelada", db.opening(saved.id)!!.status)
        assertEquals(before, db.state(saved.id))
        provider.hold = CompletableDeferred()
        withContext(Dispatchers.Main) { studio.ask(saved, "Inicie", OPENING, 350) }
        db.entries(saved.id, CHAT).first { it.singleOrNull()?.status == "Gerando" && it.single().text.isNotBlank() }
        db.save(Entry(book = saved.id, kind = MEMORY, text = "Nova regra", status = "Aprovada"))
        val updated = db.state(saved.id)
        provider.hold!!.complete(Unit)
        studio.running.first { !it }
        assertEquals(updated, db.state(saved.id))
        assertTrue(db.opening(saved.id)!!.status.contains("desatualizada"))
        assertEquals(2, provider.requests.size)
    }

    @Test fun failureKeepsStoryAndRetryUsesSameEntry() = exercise { studio, provider ->
        provider.fail = Failure.QUOTA
        val saved = create(studio, NARRATOR)
        studio.running.first { !it }
        val first = studio.db.opening(saved.id)!!
        assertTrue(first.status.contains("Limite"))
        assertEquals("Primeiro trecho", first.text)
        provider.fail = null
        withContext(Dispatchers.Main) { studio.ask(saved, "Inicie", OPENING, 350) }
        studio.running.first { !it }
        assertEquals(first.id, studio.db.opening(saved.id)!!.id)
        assertEquals(SUGGESTION, studio.db.opening(saved.id)!!.status)
        assertEquals(2, provider.requests.size)
    }

    @Test fun deleteDuringOpeningIsIsolated() = exercise { studio, provider ->
        val other = create(studio, NARRATOR)
        studio.running.first { !it }
        val before = studio.db.all(other.id)
        provider.hold = CompletableDeferred()
        val victim = create(studio, IMMERSIVE)
        val db = studio.db
        db.entries(victim.id, CHAT).first { it.singleOrNull()?.text == "Primeiro trecho" }
        for (kind in listOf(CHAPTER, CHARACTER, MEMORY, PLAN, SCENE, DIARY)) {
            db.save(Entry(book = victim.id, kind = kind, title = "Registro", text = "Exclusivo"))
        }
        withContext(Dispatchers.Main) { studio.deleteBook(victim) }
        provider.hold!!.complete(Unit)
        assertNull(db.book(victim.id))
        assertNull(db.state(victim.id))
        assertTrue(db.all(victim.id).isEmpty())
        assertFalse(studio.running.value)
        assertNull(studio.lastContext[victim.id])
        assertEquals(before, db.all(other.id))
        assertTrue(runCatching { db.saveBook(victim) }.isFailure)
        assertNull(db.book(victim.id))
    }

    @Test fun lengthAndMemoryUseIndependentSettings() = exercise { studio, provider ->
        val prefs = studio.preferences
        val previous = prefs.all
        try {
            prefs.edit().putInt("font", 27).putInt("responseWords", 725)
                .putString("memory", ALTERNATIVE).putString("directModel", GEMINI).commit()
            val saved = create(studio, AUTHOR)
            studio.running.first { !it }
            assertTrue(provider.requests.last().instructions.contains("725 palavras"))
            assertEquals(GEMINI, provider.requests.last().model)
            withContext(Dispatchers.Main) { studio.ask(saved, "Sugira uma ficha", MEMORY, 725) }
            studio.running.first { !it }
            assertEquals(ALTERNATIVE, provider.requests.last().model)
            prefs.edit().putInt("font", 16).commit()
            withContext(Dispatchers.Main) { studio.continueStory(saved) }
            studio.running.first { !it }
            assertEquals(GEMINI, provider.requests.last().model)
            assertTrue(provider.requests.last().instructions.contains("725 palavras"))
            assertEquals(16, prefs.getInt("font", 0))
        } finally {
            val editor = prefs.edit()
            for (key in listOf("font", "responseWords", "memory", "directModel")) {
                when (val old = previous[key]) {
                    is Int -> editor.putInt(key, old)
                    is String -> editor.putString(key, old)
                    else -> editor.remove(key)
                }
            }
            editor.commit()
        }
    }

    @Test fun openingUsesPublicCastAndPlanning() = exercise { studio, provider ->
        val db = studio.db
        val saved = db.createStory(book(IMMERSIVE), "Porto", null, GEMINI)
        db.save(Entry(book = saved.id, kind = CHARACTER, title = "Lia", text = "Guarda do porto", status = "Aprovada"))
        db.save(Entry(book = saved.id, kind = CHARACTER, title = "Segredo", text = "Infiltrado", audience = PRIVATE))
        db.save(Entry(book = saved.id, kind = PLAN, text = "Partir amanhã"))
        db.recoverInterrupted()
        withContext(Dispatchers.Main) { studio.ask(saved, "Inicie", OPENING, 250, viewer = PUBLIC) }
        studio.running.first { !it }
        val request = provider.requests.single()
        assertTrue(request.prompt.contains("Guarda do porto"))
        assertTrue(request.prompt.contains("Plano futuro"))
        assertFalse(request.prompt.contains("Infiltrado"))
        assertTrue(request.instructions.contains("Nunca decida ações"))
    }

    @Test fun oneExtractionForThreeTurns() = exercise { studio, provider ->
        provider.memoryReply = """{"records":[],"scene":{"location":"Ponte","event":"Sino"}}"""
        val saved = create(studio, NARRATOR)
        studio.running.first { !it }
        repeat(2) {
            withContext(Dispatchers.Main) { studio.continueStory(saved) }
            studio.running.first { !it }
        }
        while (studio.db.state(saved.id)?.location != "Ponte") delay(20)
        assertEquals(3, provider.requests.count { !it.json })
        assertEquals(1, provider.requests.count { it.json })
        assertTrue(studio.db.pendingTurns(saved.id).isEmpty())
        withContext(Dispatchers.Main) { studio.continueStory(saved) }
        studio.running.first { !it }
        assertTrue(provider.requests.last().prompt.contains("Ponte"))
        assertEquals(5, provider.requests.size)
    }

    @Test fun contextIsScopedAndBounded() = exercise { studio, _ ->
        val db = studio.db
        val id = db.saveBook(book(AUTHOR))
        val other = db.saveBook(book(AUTHOR))
        db.save(Entry(book = other, kind = MEMORY, status = "Aprovada", text = "Outro universo"))
        db.save(Entry(book = id, kind = PLAN, text = "Viagem ao norte", status = "Em discussão"))
        db.save(Entry(book = id, kind = CHARACTER, title = "Lia", text = "Desconfiada", status = "Aprovada"))
        db.save(Entry(book = id, kind = MEMORY, status = "Aprovada", text = "A chave de âmbar"))
        db.save(Entry(book = id, kind = MEMORY, status = DISCARDED, text = "Excluir"))
        db.save(Entry(book = id, kind = CHAPTER, status = DRAFT, text = "x".repeat(22000) + "Fim"))
        val context = ContextAssembler.assemble(db.candidates(id, "continue"), 4000, "", "Ritmo lento")
        assertTrue(context.length <= 4000)
        for (value in listOf("Fim", "Rascunho", "Plano futuro", "Desconfiada", "âmbar", "Ritmo lento"))
            assertTrue(value, context.contains(value))
        assertFalse(context.contains("Outro universo") || context.contains("Excluir"))
    }
}
