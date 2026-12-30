package br.com.iaparahistorias

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.UUID

class MemoryTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val path = UUID.randomUUID().toString()
    private lateinit var room: Stories
    private val db get() = room.library()

    @Before fun open() {
        room = Room.databaseBuilder(app, Stories::class.java, path).build()
    }

    @After fun close() {
        room.close()
        app.deleteDatabase(path)
    }

    private suspend fun story(mode: String = IMMERSIVE): Book {
        val book = Book(title = "Os oito faróis", summary = "Disputa pelo conselho", genre = "Fantasia",
            style = "Épico", cover = "", mode = mode, opening = "No cais")
        return book.copy(id = db.saveBook(book))
    }

    @Test fun campaignSurvivesReopening() = runBlocking {
        val book = story()
        val id = book.id
        val player = db.save(Entry(book = id, kind = PLAYER, title = "Íris", audience = PLAYER_ONLY,
            text = "{}", status = "Aprovada"))
        val cast = listOf("Lia", "Rui", "Nara", "Ari", "Teo", "Nilo", "Vera", "Coral").mapIndexed { i, name ->
            db.save(Entry(book = id, kind = CHARACTER, title = name, audience = name, status = "Aprovada",
                text = JSONObject().put("Apelidos", "Farol $i").put("Títulos", "Guardião $i")
                    .put("Personalidade", "Perfil $i").toString()))
        }
        val identities = Identities(db.entities(id))
        assertEquals(9, db.entities(id).size)
        assertEquals(cast[0].id, identities.resolve("Farol 0")!!.id)
        assertEquals(cast[1].id, identities.resolve("Guardião 1")!!.id)
        assertNull(identities.resolve("Lí"))
        assertNull(Identities(cast + cast[0].copy(id = 99)).resolve("Farol 0"))
        for (name in listOf("Liga de Sal", "Conselho de Bronze")) {
            db.save(Entry(book = id, kind = ORGANIZATION, title = name, status = "Aprovada", text = "Facção $name"))
        }
        val rule = db.save(Entry(book = id, kind = RULES, title = "Chama", text = "Só acende sob a lua", status = OFFICIAL))
        val first = db.save(Entry(book = id, kind = TIMELINE, title = "Juramento", number = 1,
            text = "O medalhão de obsidiana pertence à Liga", status = "Já ocorreu",
            metadata = """{"presentation":"Flashback","readerOrder":7,"date":"Dia da maré"}"""))
        val pending = db.save(Entry(book = id, kind = PENDING, title = "Missão", text = "Salvar a ponte", status = "Aprovada"))
        val scene = db.save(Entry(book = id, kind = SCENE, title = "Cerco", text = "A ponte rangeu", status = DRAFT))
        assertEquals(listOf(MemoryLayer.PERMANENT, MemoryLayer.LONG, MemoryLayer.MEDIUM, MemoryLayer.IMMEDIATE),
            listOf(rule, first, pending, scene).map { it.layer() })
        val relation = db.save(Entry(book = id, kind = LINKS, title = "Lealdade", status = OFFICIAL,
            text = "Lia confia em Rui", metadata = """{"subject":${cast[0].id},"target":${cast[1].id}}"""))
        val reverse = relation.copy(id = 0, text = "Rui desconfia de Lia",
            metadata = """{"subject":${cast[1].id},"target":${cast[0].id}}""")
        assertFalse(relation.conflicts(reverse))
        db.save(reverse)
        db.save(relation.copy(text = "Lia desconfia após a traição"), true)
        assertEquals(relation.text, db.versions(id, relation.id).single().text)
        for ((i, category) in listOf("Sabe", "Suspeita", "Desconhece").withIndex()) {
            db.save(Entry(book = id, kind = KNOWLEDGE, title = "Traição", category = category,
                audience = cast[i].title, status = "Aprovada", text = listOf("O traidor é Teo", "Suspeita de Teo", "Identidade oculta")[i],
                metadata = """{"subject":${cast[i].id},"learned":"Carta","when":"Cerco"}"""))
        }
        val old = db.save(Entry(book = id, kind = MEMORY, title = "Olhos", text = "olhos azuis", status = OFFICIAL))
        val corrected = db.save(old.copy(text = "olhos verdes", status = "Corrigida"))
        assertTrue(corrected.supersedesId > 0)
        repeat(25) { db.save(Entry(book = id, kind = CHAT, title = "Você", text = "Diálogo $it")) }
        val answer = db.save(Entry(book = id, kind = CHAT, title = GEMINI, category = CHAT,
            text = "O sino tocou", status = SUGGESTION))
        val batch = parseMemory("""{"records":[],"scene":{"location":"Cais","event":"O sino tocou",
            "present":[${player.id},${cast[0].id}],"absent":[${cast[7].id}],"injuries":"Lia ferida",
            "actions":"Cerco à ponte","goal":"Recuperar obsidiana","pending":"Abrir portão"}}""",
            book, listOf(answer), db.entities(id))
        assertTrue(db.consolidate(db.state(id)!!, listOf(answer), batch))
        room.close()
        open()
        fun context(c: Candidates) = ContextAssembler.assemble(c, 16000, "", "")
        val resumed = db.candidates(id, "continue", PUBLIC)
        val prompt = context(resumed)
        for (term in listOf("Cais", "Lia ferida", "Abrir portão", "Só acende sob a lua", "obsidiana",
            "Liga de Sal", "Conselho de Bronze", "olhos verdes", "A ponte rangeu", "Salvar a ponte")) {
            assertTrue(term, prompt.contains(term))
        }
        assertFalse(prompt.contains("olhos azuis") || prompt.contains("traidor é Teo"))
        assertTrue(context(db.candidates(id, "Traição", "Farol 0")).contains("traidor é Teo"))
        val suspect = context(db.candidates(id, "Traição", "Rui"))
        assertTrue(suspect.contains("Suspeita de Teo"))
        assertFalse(suspect.contains("traidor é Teo"))
        assertFalse(context(db.candidates(id, "Traição", "Nara")).contains("Teo"))
        val other = story()
        assertFalse(context(db.candidates(other.id, "obsidiana")).contains("obsidiana"))
        db.removeBook(book)
        assertNull(db.state(id))
        assertTrue(db.all(id).isEmpty())
        assertNotNull(db.book(other.id))
    }

    @Test fun sourceRevisionAndIndependentEvidence() = runBlocking {
        val book = story(AUTHOR)
        val id = book.id
        val source = db.save(Entry(book = id, kind = CHAPTER, text = "A torre caiu. Lia fugiu.", status = OFFICIAL))
        val fact = db.save(Entry(book = id, kind = MEMORY, title = "Torre", text = "A torre caiu.", status = OFFICIAL,
            sourceId = source.id, metadata = """{"evidence":"A torre caiu."}"""))
        val escape = db.save(fact.copy(id = 0, title = "Fuga", text = "Lia fugiu.", metadata = """{"evidence":"Lia fugiu."}"""))
        val independent = db.save(fact.copy(id = 0, title = "Carta", sourceId = 0))
        val rewritten = db.save(source.copy(text = "A torre caiu. Lia ficou."), true)
        assertEquals(rewritten.revision, db.get(id, fact.id)!!.sourceRevision)
        assertEquals(REVIEW, db.get(id, escape.id)!!.status)
        assertEquals(independent, db.get(id, independent.id))
        assertFalse(db.candidates(id, "fugiu").memory.any { it.body.contains("fugiu") })
        assertTrue(db.versions(id, escape.id).isNotEmpty())
        assertTrue(runCatching { db.save(fact.copy(id = 0, book = story().id)) }.isFailure)
    }

    @Test fun preserveAgencyAndRejectStaleBatches() = runBlocking {
        val book = story()
        val id = book.id
        val player = db.save(Entry(book = id, kind = PLAYER, title = "Íris", text = "{}", audience = PLAYER_ONLY))
        db.save(Entry(book = id, kind = CHAT, title = "Você", text = "Abro a janela"))
        val source = db.save(Entry(book = id, kind = CHAT, title = GEMINI, status = SUGGESTION, category = CHAT,
            text = "O guarda recuou."))
        val raw = """{"records":[{"kind":"Memória","title":"Ação","text":"Íris atacou",
            "source":${source.id},"subject":${player.id},"evidence":"O guarda recuou."}],
            "scene":{"location":"Sala","actions":"A jogadora atacou","dialogue":"Íris gritou"}}"""
        val batch = parseMemory(raw, book, listOf(source), db.entities(id))
        assertTrue(batch.records.isEmpty())
        val old = db.state(id)!!
        db.save(Entry(book = id, kind = RULES, title = "Lei", text = "Silêncio", status = OFFICIAL))
        assertFalse(db.consolidate(old, listOf(source), batch))
        assertEquals("", db.state(id)!!.location)
        assertTrue(db.consolidate(db.state(id)!!, listOf(source), batch))
        assertEquals("Abro a janela", db.state(id)!!.actions)
        assertEquals("", db.state(id)!!.dialogue)
        val state = db.state(id)!!
        val restored = restoreState(100, state.exportState().toString(), mapOf(source.id to 80L))
        assertEquals(80L, restored.sourceId)
        assertEquals(state.location, restored.location)
        assertEquals(state.workingRev, restored.workingRev)
    }

    @Test fun extractionIsValidatedAndNeverApprovesAuthorProposals() = runBlocking {
        val book = story(AUTHOR)
        val source = db.save(Entry(book = book.id, kind = CHAT, title = GEMINI, text = "A porta abriu.",
            category = CHAT, status = SUGGESTION))
        val input = """{"records":[{"kind":"Memória","title":"Porta","text":"A porta abriu.",
            "source":${source.id},"evidence":"A porta abriu."}],"scene":{"location":"Porto"}}"""
        val batch = parseMemory(input, book, listOf(source), emptyList())
        for (bad in listOf(input.replace("abriu.", "fechou."), input.replace("Memória", "Versão"),
            input.replace("location", "id"), input.replace("source", "unknown"), "{}")) {
            assertTrue(runCatching { parseMemory(bad, book, listOf(source), emptyList()) }.isFailure)
        }
        val base = db.state(book.id)!!
        assertTrue(db.consolidate(base, listOf(source), batch))
        assertFalse(db.consolidate(base, listOf(source), batch))
        assertEquals("", db.state(book.id)!!.location)
        assertEquals(base.canonRev, db.state(book.id)!!.canonRev)
        assertTrue(db.all(book.id).filter { it.kind == MEMORY }.all { it.status == SUGGESTION })
        assertTrue(db.pendingTurns(book.id).isEmpty())
    }
}
