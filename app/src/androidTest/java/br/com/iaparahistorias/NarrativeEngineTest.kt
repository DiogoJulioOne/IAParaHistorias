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
        val requests = mutableListOf<GenerationRequest>()
        var hold: CompletableDeferred<Unit>? = null
        var fail: Failure? = null
        override suspend fun validate(key: String) = ModelResult.Available(listOf(GEMINI))
        override fun generate(request: GenerationRequest) = flow {
            requests.add(request)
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
            studio.viewModelScope.cancel()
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
            withContext(Dispatchers.Main) { studio.ask(saved, "continue", CHAT, 300) }
            studio.running.first { !it }
            assertTrue(provider.requests.last().prompt.contains(opening.text))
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
