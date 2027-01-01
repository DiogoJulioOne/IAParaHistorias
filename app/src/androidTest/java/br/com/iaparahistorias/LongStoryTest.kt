package br.com.iaparahistorias

import android.os.Bundle
import android.os.Debug
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.util.UUID

class LongStoryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val path = UUID.randomUUID().toString()
    private lateinit var room: Stories
    private val db get() = room.library()
    private val summaries get() = NarrativeSummaries(room)
    private val requests = mutableListOf<GenerationRequest>()
    private val engine = NarrativeEngine(object : AIProvider {
        override suspend fun validate(key: String) = ModelResult.Available(listOf(GEMINI))
        override fun generate(request: GenerationRequest) = flow {
            requests.add(request)
            emit(GenerationEvent.Fragment("A sentinela espera."))
            emit(GenerationEvent.Complete)
        }
    })

    @Before fun open() {
        room = Room.databaseBuilder(app, Stories::class.java, path).build()
    }

    @After fun close() {
        room.close()
        app.deleteDatabase(path)
    }

    private fun report(label: String, value: String) =
        instrumentation.sendStatus(0, Bundle().apply { putString(label, value) })

    private suspend fun story(mode: String = NARRATOR) = db.saveBook(Book(title = "Maré de Vidro",
        summary = "A guarda protege a cidade.", genre = "Fantasia", style = "", cover = "", mode = mode))

    private suspend fun save(book: Long, kind: String, text: String, title: String = "", number: Int = 0,
                             metadata: String = "", audience: String = PUBLIC, status: String = OFFICIAL,
                             category: String = "") = db.save(Entry(book = book, kind = kind, text = text,
        title = title, number = number, status = status, metadata = metadata, audience = audience, category = category))

    private suspend fun request(snapshot: Candidates, query: String, viewer: String = "", limit: Int = 16000): String {
        val turn = engine.generate(snapshot, GEMINI, CHAT, query, 400, "", viewer, limit, "")
        val stream = GenerationStream("test", snapshot.state)
        turn.events.collect { stream.receive("test", it) }
        stream.completed()
        val request = requests.last()
        assertTrue(request.prompt.contains(turn.context))
        assertTrue(turn.context.length <= limit)
        return turn.context
    }

    private data class Event(val number: Int, val statement: String, val query: String)
    private val events = listOf(
        Event(1, "Lia jurou devolver o sinete de âmbar.", "Qual foi o juramento do sinete de âmbar?"),
        Event(3, "O duque deve seis moedas a Irina.", "Qual é a dívida de Irina?"),
        Event(5, "Nilo recebeu a bússola de obsidiana.", "Quem recebeu a bússola de obsidiana?"),
        Event(12, "A traição de Varo foi descoberta no estaleiro.", "Onde descobriram a traição de Varo?"),
        Event(16, "O vigia Arven desapareceu na névoa.", "Quem sumiu na névoa?"),
        Event(21, "A serpente ameaça a aldeia de Sarga.", "Que ameaça paira sobre Sarga?"),
        Event(29, "A capitã Lia não matou o emissário.", "Lia matou o emissário?"),
        Event(37, "A ponte desabou após a cheia.", "O que causou a queda da ponte?"),
        Event(49, "Dara perdeu a mão na batalha.", "Qual ferimento Dara sofreu no combate?"),
        Event(61, "O general Noren morreu no desfiladeiro.", "Quem faleceu no desfiladeiro?")
    )
    private val returns = mapOf(80 to "Nilo usou a bússola de obsidiana.", 90 to "Lia revelou a traição de Varo.",
        100 to "Lia devolveu o sinete de âmbar.", 120 to "Irina cobrou as seis moedas do duque.",
        140 to "Arven voltou ao porto.", 170 to "A serpente voltou a atacar Sarga.")

    private suspend fun cast(book: Long): List<Entry> {
        val names = listOf("Lia", "Lina", "Nilo", "Nila", "Irina", "Varo", "Arven", "Dara", "Noren", "Rui")
        return List(30) { i ->
            val name = names.getOrNull(i) ?: "Guardião $i"
            val profile = JSONObject().put("Apelidos", if (i == 0) "Andorinha" else "Vigia $i")
                .put("Idade", 20 + i).put("Aparência", "Capa $i").put("Personalidade", "Prudente $i")
                .put("Habilidades", "Ofício $i").put("Objetivos", "Missão $i")
                .put("História pessoal", "Nasceu na ilha $i").put("Situação atual", "Estado $i")
            save(book, CHARACTER, profile.toString(), name)
        }
    }

    private suspend fun relations(book: Long, cast: List<Entry>) {
        val lia = cast[0].id
        val rui = cast[9].id
        val phases = listOf("Encontro no cais", "Lia confia em Rui", "Discussão no mercado",
            "Promessa de voltar", "Aproximação no inverno", "Lia declarou amor a Rui", "Separação",
            "Reconciliação na torre")
        for ((i, phase) in phases.withIndex()) {
            save(book, TIMELINE, phase, "Lia e Rui", i * 10 + 2,
                """{"subject":$lia,"target":$rui,"date":"Ano ${i+1}","readerOrder":${90-i},"presentation":"Flashback"}""")
        }
        save(book, LINKS, "Rui considera Lia uma amiga.", "Rui e Lia", metadata = """{"subject":$rui,"target":$lia}""")
        save(book, LINKS, "Lia ama Rui.", "Lia e Rui", metadata = """{"subject":$lia,"target":$rui}""")
        save(book, LINKS, "Nilo e Nila são irmãos.", "Família")
        save(book, LINKS, "Aliança entre Dara e Nilo.", "Aliança")
        save(book, LINKS, "Rivalidade de Varo com Noren.", "Rivalidade")
        save(book, LINKS, "Romance secreto de Lina e Dara.", "Romance", audience = "Lina")
        save(book, LINKS, "Possível romance de Nila e Arven.", status = SUGGESTION)
        save(book, PENDING, "O cerco de Sarga continua sem solução.")
        save(book, PLAN, "A guarda talvez abandone o porto.", status = DRAFT)
        save(book, RULES, "A magia só funciona ao luar.", "Magia")
        save(book, TIMELINE, "A frota saiu ao amanhecer.", number = 3, metadata = """{"date":"Dia 3","readerOrder":9}""")
        save(book, TIMELINE, "A muralha caiu ao amanhecer.", number = 3, metadata = """{"date":"Dia 3","readerOrder":10}""")
    }

    @Test fun retroactiveChangesPreserveSceneAndHistory() = runBlocking {
        val id = story()
        val original = save(id, CHAPTER, "A torre de ferro caiu.", "Torre", 1)
        val character = save(id, CHARACTER, """{"Aparência":"Capa vermelha","Personalidade":"Tímida"}""", "Lia")
        val family = save(id, LINKS, "Lia é irmã de Nilo.", "Família")
        val evidence = db.save(Entry(book = id, kind = MEMORY, sourceId = original.id, text = "A torre caiu.",
            status = OFFICIAL, metadata = """{"evidence":"A torre de ferro caiu."}"""))
        val discarded = save(id, MEMORY, "Um falso rumor.")
        val scene = save(id, SCENE, "A velha ponte ruiu.", number = 2)
        repeat(30) { save(id, CHAPTER, "O barco partiu $it.", number = 3 + it) }
        val current = save(id, CHAPTER, "A guarda aguarda a decisão.", number = 33)
        save(id, MEMORY, """{"location":"Cais","event":"O sino tocou","dialogue":"Fique aqui"}""",
            category = SCENE_NOTE)
        val initial = db.state(id)!!
        val embeddings = room.embeddings()
        val local = LocalEmbeddings(app.assets)
        val index = EmbeddingIndexer(embeddings, local)
        index.index(id)
        summaries.refresh(id)
        val unchanged = room.summaries().nodes(id).single { it.level == "CHAPTER" && it.slot == current.id }
        val oldHash = sha256((original.title + "\n" + original.text).toByteArray())
        val model = local.model
        suspend fun oldVector() = embeddings.find(id, oldHash, model.name, model.version, model.dimension)
        assertNotNull(oldVector())
        db.save(character.copy(title = "Lira", status = "Corrigida",
            text = """{"Aparência":"Capa azul","Personalidade":"Corajosa após o cerco"}"""))
        db.save(family.copy(text = "Lira é prima de Nilo.", status = "Corrigida"))
        db.save(discarded.copy(status = DISCARDED))
        db.save(scene.copy(text = "A velha ponte resistiu."), true)
        val rewritten = db.save(original.copy(status = "Corrigida", text = "A torre de ferro resistiu."), true)
        assertEquals(REVIEW, db.get(id, evidence.id)!!.status)
        assertNull(oldVector())
        assertTrue(db.candidates(id, "torre").summaries.isEmpty())
        summaries.refresh(id)
        index.index(id)
        val after = db.candidates(id, "torre ponte Lira")
        val context = request(after, "torre ponte Lira")
        val state = db.state(id)!!
        report("longFacts", "active=${state.activeChapterId} expected=${current.id} location=${state.location} " +
            "corrected=${rewritten.text in context} old=${original.text in context} scene=${scene.text in context}")
        assertEquals(unchanged, room.summaries().nodes(id).single { it.id == unchanged.id })
        assertEquals(original.text, db.versions(id, original.id).single().text)
        assertTrue(state.canonRev > initial.canonRev)
        assertEquals(current.id, state.activeChapterId)
        assertEquals(initial.location, state.location)
        assertEquals(initial.dialogue, state.dialogue)
        assertTrue(rewritten.text in context && "Capa azul" in context && "Lira é prima" in context)
        assertTrue(listOf("Capa vermelha", "Lia é irmã", "falso rumor", original.text, scene.text).none { it in context })
        db.remove(scene)
        summaries.refresh(id)
        assertTrue(room.summaries().nodes(id).none { "velha ponte" in it.content })
        db.remove(rewritten)
        summaries.refresh(id)
        assertTrue(db.candidates(id, "torre").memory.none { it.owner == original.id })
    }

    @Test fun perspectivesAndRevelations() = runBlocking {
        val id = story(IMMERSIVE)
        val names = listOf("Lia", "Lina", "Nilo", "Nila")
        val people = names.map { name ->
            save(id, CHARACTER, """{"Apelidos":"Vigia","Identidades alternativas":"$name do Porto"}""", name, audience = name)
        }
        val known = listOf("Varo é o traidor", "Suspeita de Rui", "Não sabe nada", "Viu a carta")
        val categories = listOf("Segredo", "Suspeita", "Desconhece", "Sabe")
        val notes = people.mapIndexed { i, person ->
            save(id, KNOWLEDGE, known[i], "Traição", metadata = """{"subject":${person.id}}""",
                audience = person.title, category = categories[i])
        }
        save(id, KNOWLEDGE, "O barco afundou", "Rumor", audience = "Lina", category = "Informação falsa")
        save(id, MEMORY, "A senha é coral", audience = PRIVATE, category = "Segredos")
        save(id, DIARY, "O mapa do jogador", audience = PLAYER_ONLY)
        save(id, SCENE, "A guarda vigia o cais.", number = 1)
        save(id, CHAT, "O segredo da carta", title = "Você", audience = "Lia", status = CHAT)
        summaries.refresh(id)
        for (viewer in names + PUBLIC + PLAYER_ONLY + "Vigia") {
            val snapshot = db.candidates(id, "Quem traiu a guarda?", viewer)
            val context = request(snapshot, "Quem traiu a guarda?", viewer)
            for ((i, item) in known.withIndex()) assertEquals("$viewer: $item",
                viewer == names[i] && i != 2, item in context)
            assertEquals(viewer == "Lia", "O segredo da carta" in context)
            assertEquals(viewer == "Lina", "Informação falsa" in context)
            assertEquals(viewer == PLAYER_ONLY, "O mapa do jogador" in context)
            assertFalse("A senha é coral" in context)
        }
        assertTrue(room.summaries().nodes(id).none { n -> known.any { it in n.content } })
        db.save(notes[2].copy(text = "Varo confessou", category = "Sabe"))
        assertTrue("Varo confessou" in request(db.candidates(id, "Varo", "Nilo"), "Varo", "Nilo"))
        assertFalse("Varo confessou" in request(db.candidates(id, "Varo", "Nila"), "Varo", "Nila"))
    }

    @Test fun scaleOfApprovedMemories() = runBlocking(Dispatchers.Default) {
        val book = story()
        val first = save(book, MEMORY, "O farol de âmbar guarda a passagem.", title = "Farol")
        val sizes = listOf(100, 1000, 5000, 10000)
        var previous = 1
        for (size in sizes) {
            room.withTransaction {
                val sql = room.openHelper.writableDatabase
                for (id in previous + 1..size) {
                    val text = "A guarda visitou o posto $id."
                    val key = id * 10
                    sql.execSQL("""INSERT INTO Entry(id,book,kind,title,text,status,category,image,number,parent,time,usage,original)
                        VALUES(?,?,'Memória','',?,'Oficial','','',0,0,0,'','')""", arrayOf<Any>(key, book, text))
                    sql.execSQL("INSERT INTO Passage(rowid,owner,body) VALUES(?,?,?)", arrayOf<Any>(key, key, "\n$text"))
                }
            }
            previous = size
            val prior = db.get(book, first.id)!!
            db.save(prior.copy(text = "O farol de âmbar guarda a passagem $size.", status = "Corrigida"))
            summaries.refresh(book)
            room.close()
            open()
            val pss = Debug.getPss()
            val start = System.nanoTime()
            val opened = db.book(book)!!
            val openEnd = System.nanoTime()
            val nodes = room.summaries().nodes(book)
            val readEnd = System.nanoTime()
            val candidates = db.candidates(book, "Farol de âmbar")
            val retrievalEnd = System.nanoTime()
            val context = ContextAssembler.assemble(candidates, 16000, "", "")
            val assembled = System.nanoTime()
            assertEquals(book, opened.id)
            assertTrue(nodes.any { it.level == "STORY" })
            assertTrue("passagem $size" in context)
            val delta = Debug.getPss() - pss
            val sql = room.openHelper.readableDatabase
            fun pragma(name: String): Long = sql.query("PRAGMA $name").use { it.moveToFirst(); it.getLong(0) }
            val bytes = (pragma("page_count") - pragma("freelist_count")) * pragma("page_size")
            val next = db.get(book, first.id)!!
            db.save(next.copy(text = "O farol de âmbar guarda o canal $size.", status = "Corrigida"))
            val update = System.nanoTime()
            val changed = summaries.refresh(book)
            val updated = System.nanoTime()
            assertEquals(1, changed)
            report("longScale", "size=$size openMs=${(openEnd-start)/1e6} readMs=${(readEnd-openEnd)/1e6} " +
                "retrieveMs=${(retrievalEnd-readEnd)/1e6} contextMs=${(assembled-retrievalEnd)/1e6} " +
                "updateMs=${(updated-update)/1e6} pssKiB=$delta bytes=$bytes chars=${context.length}")
        }
    }

    @Test fun continuationAcrossModes() = runBlocking {
        val commands = listOf("Continue.", "Continua.", "Prossiga.", "Pode seguir.", "Escreva mais.",
            "Continue a cena.", "Continue de onde paramos.")
        val situations = listOf("diálogo", "combate", "discussão", "investigação", "romance", "viagem", "decisão")
        for (mode in modes) {
            val book = story(mode)
            val viewer = if (mode == IMMERSIVE) PUBLIC else ""
            val first = save(book, CHAPTER, "A guarda prometeu proteger o cais.", number = 1)
            repeat(24) { save(book, CHAPTER, "A guarda subiu a estrada $it.", number = it + 2) }
            val actor = save(book, CHARACTER, """{"Personalidade":"Atenta"}""", "Lira")
            val scene = save(book, SCENE, "Lira espera na porta.", number = 26)
            save(book, CHAT, "Espere comigo.", title = "Você", status = CHAT)
            save(book, CHAT, "A sentinela baixou a lança.", title = GEMINI, status = SUGGESTION)
            save(book, MEMORY, "Um futuro casamento.", status = SUGGESTION)
            for ((index, query) in commands.withIndex()) {
                val event = situations[index]
                val note = JSONObject().put("event", "Momento de $event").put("present", org.json.JSONArray(listOf(actor.id)))
                    .put("location", "Torre azul").put("dialogue", "Ainda não").put("actions", "Apontei a porta")
                    .put("injuries", "Corte na mão").put("goal", "Salvar Lira").put("pending", "Escolher a rota")
                    .put("hooks", "Sino distante").put("conflicts", "Cerco da guarda")
                save(book, MEMORY, note.toString(), status = OFFICIAL, category = SCENE_NOTE)
                summaries.refresh(book)
                val snapshot = db.candidates(book, query, viewer)
                val context = request(snapshot, query, viewer, 4000)
                val instruction = requests.last().instructions
                assertTrue("Continue a partir" in instruction)
                assertTrue("A sentinela baixou a lança." in context)
                assertTrue("Espere comigo." in context)
                for (marker in listOf("Momento de $event", "Torre azul", "Ainda não", "Apontei a porta",
                    "Corte na mão", "Salvar Lira", "Escolher a rota", "Sino distante", "Cerco da guarda", "[${actor.id}]"))
                    assertTrue("$mode $query $marker", marker in context)
                assertEquals(scene.id, snapshot.active!!.id)
                assertEquals(snapshot.state, db.state(book))
                if (mode == IMMERSIVE) assertTrue("Nunca decida ações" in instruction && "sentimentos" in instruction)
                if (mode == AUTHOR) assertTrue("Só o autor aprova" in instruction)
                if (mode == NARRATOR) assertTrue("terceira pessoa" in instruction)
            }
            assertEquals(OFFICIAL, db.get(book, first.id)!!.status)
            assertTrue(db.all(book).any { it.status == SUGGESTION && it.text == "Um futuro casamento." })
        }
        assertEquals(21, requests.size)
    }

    @Test fun longCampaign() = runBlocking {
        val id = story()
        val people = cast(id)
        relations(id, people)
        val chapters = mutableMapOf<Int, Entry>()
        val sizes = listOf(10, 25, 50, 100, 200)
        for (i in 1..200) {
            val event = events.firstOrNull { it.number == i }?.statement ?: returns[i] ?: "A guarda cruzou o vale $i."
            val text = "Na manhã $i, a maré baixou. " + "O vento corria sobre as pedras. ".repeat(18) +
                event + " " + "A chuva voltou ao amanhecer. ".repeat(20) + "O sino tocou."
            chapters[i] = save(id, CHAPTER, text, "Capítulo $i", i)
            if (i !in sizes) continue
            summaries.refresh(id)
            val snapshot = db.candidates(id, "Continue.")
            val context = request(snapshot, "Continue.")
            val plain = ContextAssembler.assemble(snapshot.copy(summaries = emptyList()), 16000, "", "")
            val available = events.filter { it.number < i }
            val selected = snapshot.memory.map { it.owner }.distinct().size
            val count = Regex("Resumo derivado").findAll(context).count()
            val recovered = available.count { it.statement in context }
            val preserved = available.count { it.statement in plain }
            val duplicates = available.count { context.indexOf(it.statement) != context.lastIndexOf(it.statement) }
            val levels = listOf("SCENE", "CHAPTER", "ARC", "STORY").map { level ->
                available.count { e -> snapshot.summaries.any { it.level == level && e.statement in it.content } }
            }
            report("longStory", "chapters=$i cast=${people.size} entries=${db.all(id).size} chars=${context.length} " +
                "plain=${plain.length} selected=$selected summaries=$count recent=${snapshot.recent.size} " +
                "old=$recovered/${available.size} raw=$preserved duplicates=$duplicates levels=$levels")
            assertEquals("Eventos antigos aos $i capítulos", available.size, recovered)
            assertEquals(0, duplicates)
            assertTrue("Regra ausente", "A magia só funciona ao luar." in context)
            assertTrue("Pendência ausente", "O cerco de Sarga" in context)
            assertTrue("Trecho ativo ausente", "Na manhã $i" in context)
            assertTrue(available.all { event -> event.statement in db.get(id, chapters.getValue(event.number).id)!!.text })
            assertTrue(levels.all { it == available.size })
        }
        room.close()
        open()
        assertEquals(30, db.entities(id).size)
        assertEquals(200, db.entries(id, CHAPTER).first().size)
        for ((number, text) in returns) assertTrue(text in db.get(id, chapters.getValue(number).id)!!.text)
        val ranks = mutableListOf<Int>()
        val positions = mutableListOf<Int>()
        val evidence = mutableListOf<Boolean>()
        for (event in events) {
            val chapter = chapters.getValue(event.number)
            assertTrue(event.statement in db.get(id, chapter.id)!!.text)
            val snapshot = db.candidates(id, event.query)
            val context = request(snapshot, event.query)
            ranks += snapshot.memory.map { it.owner }.distinct().indexOf(chapter.id) + 1
            positions += context.indexOf(event.statement)
            evidence += chapter.id in snapshot.direct
        }
        val mrr = ranks.sumOf { if (it == 0) 0.0 else 1.0 / it } / ranks.size
        val absent = listOf("Quem pilotou o avião?", "Qual é o código do satélite?", "Quem venceu a corrida de carros?")
        val fp = absent.count { db.candidates(id, it).direct.isNotEmpty() }
        report("longQuality", "r5=${ranks.count { it in 1..5 }} r10=${ranks.count { it in 1..10 }} " +
            "mrr=$mrr fp=$fp ranks=$ranks direct=$evidence contextOffsets=$positions")
        assertTrue(requests.none { it.json })
        assertTrue("Acontecimentos ausentes da solicitação", positions.all { it >= 0 })
        assertTrue(evidence.all { it })
        val paraphrases = listOf("Qual compromisso Andorinha assumiu?" to 1,
            "Qual aparelho de orientação foi entregue?" to 5, "Quem ficou devendo dinheiro?" to 3,
            "Por que o caminho sobre o rio ficou intransitável?" to 37, "Qual general morreu?" to 61)
        val indirect = paraphrases.map { (query, number) ->
            val snapshot = db.candidates(id, query)
            val context = request(snapshot, query)
            val target = chapters.getValue(number)
            val rank = snapshot.memory.map { it.owner }.distinct().indexOf(target.id) + 1
            "$rank/${events.first { it.number == number }.statement in context}"
        }
        assertTrue(indirect.all { it.endsWith("/true") })
        val ambiguous = db.candidates(id, "Quem conhece Lia e Lina?")
        assertTrue(people.take(2).all { it.id in ambiguous.direct })
        val identity = db.candidates(id, "Andorinha")
        report("longQuality", "paraphrases=$indirect ambiguous=${ambiguous.direct.size} " +
            "requests=${requests.size} extraction=${requests.count { it.json }}")
        val profiles = Identities(db.entities(id))
        assertEquals(people[0].id, profiles.resolve("Andorinha")!!.id)
        assertEquals(people[1].id, profiles.resolve("Lina")!!.id)
        assertEquals(people[2].id, profiles.resolve("Nilo")!!.id)
        assertEquals(people[3].id, profiles.resolve("Nila")!!.id)
        assertNull(profiles.resolve("Li"))
        for (person in people) assertEquals(person.text, db.get(id, person.id)!!.text)
        val trajectory = db.entries(id, TIMELINE).first().filter { it.title == "Lia e Rui" }
        assertEquals(8, trajectory.size)
        assertEquals((0..7).map { it * 10 + 2 }, trajectory.map { it.number })
        assertEquals((90 downTo 83).toList(), trajectory.map { it.details().getInt("readerOrder") })
        assertTrue(people[0].id in identity.direct)
        val context = request(identity, "Andorinha")
        assertTrue("Lia" in context && "Capa 0" in context)
        assertTrue("Lina" in context && "Capa 1" in context)
        assertTrue("Lia ama Rui." in context && "Rui considera Lia uma amiga." in context)
        assertTrue("Plano futuro" in context)
        assertTrue("A guarda talvez abandone o porto." in context)
        assertTrue("A magia só funciona ao luar." in context)
        assertTrue("Ordem real 3" in context && "Ordem de leitura 9" in context)
        assertTrue(trajectory.all { it.text in context })
        assertTrue("Possível romance de Nila e Arven." in context && SUGGESTION in context)
    }
}
