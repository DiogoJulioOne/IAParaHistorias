package br.com.iaparahistorias

import android.os.Bundle
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.*
import org.junit.Assert.*
import java.util.UUID

class NarrativeSummariesTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val path = UUID.randomUUID().toString()
    private lateinit var room: Stories
    private val db get() = room.library()
    private val dao get() = room.summaries()
    private val worker get() = NarrativeSummaries(room)

    @Before fun open() {
        room = Room.databaseBuilder(app, Stories::class.java, path).build()
    }

    @After fun close() {
        room.close()
        app.deleteDatabase(path)
    }

    private suspend fun story(mode: String = AUTHOR) = db.saveBook(Book(title = "A ponte", summary = "Uma dívida",
        genre = "Fantasia", style = "", cover = "", mode = mode))

    private suspend fun chapter(book: Long, number: Int, body: String, parent: Long = 0) =
        db.save(Entry(book = book, kind = CHAPTER, number = number, text = body, parent = parent,
            title = "Capítulo $number", status = OFFICIAL))

    @Test fun hierarchyAndPersistence() = runBlocking {
        val id = story()
        val arc = db.save(Entry(book = id, kind = ARCS, title = "Cerco", text = "A torre resiste.", status = OFFICIAL))
        val first = chapter(id, 1, "Lia jurou voltar.", arc.id)
        val scene = db.save(Entry(book = id, kind = SCENE, text = "Lia entrou na torre. Rui ficou ferido.",
            number = 1, parent = first.id, status = OFFICIAL))
        val second = chapter(id, 2, "Rui decidiu partir.", arc.id)
        db.save(Entry(book = id, kind = LINKS, text = "Lia confia em Rui.", status = OFFICIAL))
        val before = db.all(id)
        assertEquals(6, worker.refresh(id))
        val nodes = dao.nodes(id)
        assertEquals(setOf("SCENE", "CHAPTER", "ARC", "STORY"), nodes.map { it.level }.toSet())
        val root = nodes.single { it.level == "STORY" }
        assertTrue(root.content.contains("Uma dívida"))
        assertTrue(root.content.contains("Rui ficou ferido"))
        assertTrue(root.content.contains("Lia confia em Rui"))
        val refs = dao.links(id).groupBy { it.summary }
        fun originals(key: Long): List<Long> = refs.getValue(key).flatMap { it.entryId?.let(::listOf) ?: originals(it.childId!!) }
        assertEquals(before.map { it.id }.toSet(), originals(root.id).toSet())
        assertEquals(scene.revision, refs.values.flatten().single { it.entryId == scene.id }.revision)
        assertEquals(0, worker.refresh(id))
        room.close()
        open()
        assertEquals(nodes, dao.nodes(id))
        assertEquals(before, db.all(id))
        assertEquals(second.id, db.candidates(id, "continue").active!!.id)
        assertEquals(0, worker.refresh(id))
        db.removeBook(db.book(id)!!)
        assertTrue(dao.nodes(id).isEmpty())
        assertTrue(dao.links(id).isEmpty())
    }

    @Test fun onlyAffectedBranchIsRebuilt() = runBlocking {
        val id = story()
        val first = chapter(id, 1, "A chave era de prata.")
        val next = chapter(id, 2, "A ponte abriu.")
        val fact = db.save(Entry(book = id, kind = MEMORY, text = "A chave era de prata.", status = OFFICIAL,
            sourceId = first.id))
        worker.refresh(id)
        val original = dao.nodes(id)
        db.save(first.copy(status = "Corrigida", text = "A chave era de ouro."), true)
        assertEquals(REVIEW, db.get(id, fact.id)!!.status)
        assertTrue(db.candidates(id, "chave").summaries.isEmpty())
        val unaffected = original.filter { it.slot == next.id || it.slot == -next.id && it.level == "SCENE" }
        assertEquals(unaffected, dao.nodes(id).filter { it.id in unaffected.map { node -> node.id } })
        assertEquals(4, worker.refresh(id))
        assertTrue(dao.nodes(id).all { "prata" !in it.content && it.state == "READY" })
        assertEquals(first.text, db.versions(id, first.id).single().text)
        db.remove(first)
        worker.refresh(id)
        assertTrue(dao.nodes(id).none { "chave" in it.content })
        assertTrue(dao.links(id).none { it.entryId == first.id })
    }

    @Test fun privacyAndDrafts() = runBlocking {
        val id = story(IMMERSIVE)
        val other = story()
        chapter(other, 1, "O tesouro de outro reino.")
        chapter(id, 1, "A ponte abriu.")
        val secret = db.save(Entry(book = id, kind = KNOWLEDGE, audience = "Lia", text = "O cofre secreto.",
            status = OFFICIAL))
        for (status in listOf(DRAFT, SUGGESTION, "Em discussão", DISCARDED, REVIEW)) {
            db.save(Entry(book = id, kind = SCENE, status = status, text = "Alternativa $status"))
        }
        db.save(Entry(book = id, kind = MEMORY, text = "Senha reservada", category = "Segredos", status = OFFICIAL))
        db.save(Entry(book = id, kind = MEMORY, text = "Plano distante", status = OFFICIAL,
            metadata = """{"presentation":"Planejado"}"""))
        worker.refresh(id)
        assertTrue(dao.nodes(other).isEmpty())
        assertTrue(dao.links(id).none { it.entryId == secret.id })
        assertTrue(dao.nodes(id).none { node ->
            listOf("tesouro", "cofre", "Alternativa", "Senha", "Plano").any { it in node.content }
        })
        assertTrue(db.candidates(id, "continue", "Rui").summaries.isEmpty())
        assertEquals(DRAFT, db.all(id).first { it.status == DRAFT }.status)
        assertTrue(db.candidates(id, "continue", PUBLIC).summaries.isNotEmpty())
    }

    @Test fun interruptionAndConcurrentEdits() = runBlocking {
        val id = story()
        val first = chapter(id, 1, "A torre caiu.")
        repeat(5) { chapter(id, it + 2, "Rui partiu na manhã $it.") }
        var batches = 0
        val interrupted = NarrativeSummaries(room) {
            if (++batches == 2) throw CancellationException()
        }
        assertTrue(runCatching { interrupted.refresh(id) }.exceptionOrNull() is CancellationException)
        assertEquals(8, dao.nodes(id).size)
        assertTrue(db.candidates(id, "continue").summaries.isEmpty())
        assertEquals(7, worker.refresh(id))
        assertEquals(0, worker.refresh(id))
        db.save(first.copy(text = "A torre resistiu."), true)
        val racing = NarrativeSummaries(room) {
            db.save(db.get(id, first.id)!!.copy(text = "A torre foi evacuada."), true)
        }
        assertEquals(0, racing.refresh(id))
        assertTrue(db.candidates(id, "continue").summaries.isEmpty())
        worker.refresh(id)
        assertTrue(dao.nodes(id).none { "resistiu" in it.content })
        val root = dao.nodes(id).single { it.level == "STORY" }
        dao.put(root.copy(content = "Uma invenção"))
        assertTrue(db.candidates(id, "continue").summaries.isEmpty())
        assertEquals("REVIEW", dao.nodes(id).single { it.id == root.id }.state)
        assertEquals(1, worker.refresh(id))
    }

    @Test fun activeBookAndPause() = runBlocking {
        val first = story()
        val other = story()
        chapter(first, 1, "O castelo abriu.")
        chapter(other, 1, "O castelo fechou.")
        val active = MutableStateFlow<Long?>(first)
        val running = MutableStateFlow(true)
        val task = launch { worker.observe(active, running) }
        delay(500)
        assertTrue(dao.nodes(first).isEmpty())
        running.value = false
        withTimeout(10000) { while (dao.nodes(first).none { it.level == "STORY" }) delay(50) }
        assertTrue(dao.nodes(other).isEmpty())
        task.cancelAndJoin()
    }

    @Test fun extractionFailureLeavesSummariesAvailable() = runBlocking {
        val id = story()
        val entry = chapter(id, 1, "Lia jurou guardar a pérola.")
        chapter(id, 2, "O portão se fechou.")
        val book = db.book(id)!!
        val requests = mutableListOf<GenerationRequest>()
        val provider = object : AIProvider {
            override suspend fun validate(key: String) = ModelResult.Available(listOf(GEMINI))
            override fun generate(request: GenerationRequest) = kotlinx.coroutines.flow.flow {
                requests.add(request)
                when (requests.size) {
                    1 -> emit(GenerationEvent.Error(Failure.QUOTA))
                    2 -> {
                        emit(GenerationEvent.Fragment("{"))
                        emit(GenerationEvent.Complete)
                    }
                    else -> emit(GenerationEvent.Fragment("Resposta incompleta"))
                }
            }
        }
        worker.refresh(id)
        val nodes = dao.nodes(id)
        assertTrue(requests.isEmpty())
        repeat(3) {
            val result = runCatching { MemoryExtractor(provider).extract(book, listOf(entry), emptyList(), GEMINI) }
            assertTrue(result.isFailure)
            assertEquals(0, worker.refresh(id))
            assertEquals(nodes, dao.nodes(id))
            assertTrue(db.candidates(id, "continue").summaries.isNotEmpty())
        }
        assertEquals(3, requests.size)
        assertTrue(requests.all { it.json })
    }

    @Test fun scaleAndContext() = runBlocking {
        val id = story(NARRATOR)
        val first = chapter(id, 1, "Lia jurou guardar a pérola. " + "As ondas batiam no cais. ".repeat(80))
        var count = 1
        for (size in listOf(10, 25, 50, 100)) {
            while (count < size) {
                count++
                chapter(id, count, "Rui atravessou o vale $count. " + "Os sinos ecoavam no vale. ".repeat(75))
            }
            val query = "Continue."
            val before = db.candidates(id, query)
            val oldContext = ContextAssembler.assemble(before, 16000, "", "")
            val generated = worker.refresh(id)
            val readStart = System.nanoTime()
            val nodes = dao.nodes(id)
            val readMs = (System.nanoTime() - readStart) / 1e6
            val current = db.candidates(id, query)
            val context = ContextAssembler.assemble(current, 16000, "", "")
            assertTrue(context.length <= 16000)
            assertEquals(before.state, current.state)
            assertTrue(context.contains("pérola"))
            assertTrue(context.contains("Rui atravessou o vale $size"))
            assertTrue(nodes.any { it.level == "STORY" && it.content.contains("pérola") })
            val links = dao.links(id)
            val bytes = nodes.sumOf { (it.content + it.hash + it.contentHash + it.level + it.state + it.model)
                .toByteArray().size } + links.sumOf { it.hash.toByteArray().size }
            val previous = db.get(id, first.id)!!
            db.save(previous.copy(text = previous.text.replace("pérola", "pérola de número $size"), status = "Corrigida"))
            val changed = worker.refresh(id)
            assertEquals(4, changed)
            assertEquals(0, worker.refresh(id))
            val message = "chapters=$size before=${oldContext.length} after=${context.length} nodes=${nodes.size} " +
                "new=$generated bytes=$bytes readMs=$readMs changed=$changed"
            InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("summaryScale", message) })
        }
    }

    @Test fun continuationAndBudget() = runBlocking {
        for (mode in modes) {
            val id = story(mode)
            val viewer = if (mode == IMMERSIVE) PUBLIC else ""
            val early = chapter(id, 1, "Lia jurou guardar a pérola. " + "A chuva molhou o chão. ".repeat(90))
            repeat(4) { chapter(id, 2 + it, "O portão foi fechado. " + "O vento soprou. ".repeat(100)) }
            db.save(Entry(book = id, kind = MEMORY, text = """{"location":"Cais","event":"O sino tocou",
                "dialogue":"Aguarde","present":[1],"injuries":"Corte","goal":"Resgatar Rui","hooks":"Bruma",
                "pending":"Abrir o portão","conflicts":"Cerco"}""", category = SCENE_NOTE, status = OFFICIAL))
            val state = db.state(id)
            worker.refresh(id)
            for (query in listOf("Continue.", "Continua.", "Prossiga.", "Continue de onde paramos.")) {
                assertEquals(IntentKind.CONTINUE, ContinuityManager.intent(CHAT, query))
                val current = db.candidates(id, query, viewer)
                val context = ContextAssembler.assemble(current, 16000, viewer, "")
                assertTrue(context.length <= 16000)
                assertTrue(context.contains("pérola"))
                for (field in listOf("Cais", "O sino tocou", "Aguarde", "Corte", "Resgatar Rui", "Bruma", "Cerco"))
                    assertTrue(field, context.contains(field))
                assertTrue(ContextAssembler.assemble(current, 2000, viewer, "").length <= 2000)
            }
            val direct = db.candidates(id, "pérola", viewer)
            assertTrue(early.id in direct.direct)
            assertTrue(ContextAssembler.assemble(direct, 16000, viewer, "").contains(early.text.take(200)))
            assertEquals(state, db.state(id))
        }
    }
}
