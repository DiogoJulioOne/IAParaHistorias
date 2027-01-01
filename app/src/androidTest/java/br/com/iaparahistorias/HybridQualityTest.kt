package br.com.iaparahistorias

import android.os.Bundle
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class HybridQualityTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private data class Case(val memory: String, val query: String, val distractor: String,
                            val previous: String? = null, val viewer: String = PUBLIC)
    private data class Observation(val rank: Int, val count: Int, val ns: Long, val chars: Int, val sent: Boolean)

    private fun report(name: String, rows: List<Observation>, expected: Int, baseline: List<Observation>) {
        val answered = rows.take(expected)
        val mrr = answered.sumOf { if (it.rank > 0) 1.0 / it.rank else 0.0 } / expected
        val lostAll = answered.indices.filter { baseline[it].rank > 0 && answered[it].rank == 0 }
        val exclusive = answered.indices.filter { baseline[it].rank == 0 && answered[it].rank > 0 }
        val lost = answered.indices.filter { baseline[it].rank in 1..10 && answered[it].rank !in 1..10 }
        val gained = answered.indices.filter { baseline[it].rank !in 1..10 && answered[it].rank in 1..10 }
        val output = "$name r5=${answered.count { it.rank in 1..5 }} r10=${answered.count { it.rank in 1..10 }} " +
            "MRR=$mrr FP=${rows.drop(expected).count { it.count > 0 }} empty=${rows.count { it.count == 0 }} " +
            "chars=${rows.map { it.chars }.average()} sent=${answered.count { it.sent }} ms=${rows.map { it.ns }.average()/1e6} " +
            "lostAll=${lostAll.map { it+1 }} new=${exclusive.map { it+1 }} lost10=${lost.map { it+1 }} gained10=${gained.map { it+1 }} pos=${answered.map { it.rank }}"
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("hybrid", output) })
    }

    private suspend fun evaluate(name: String, cases: List<Case>, absent: List<String>, strategies: List<Fusion>) {
        val room = Room.inMemoryDatabaseBuilder(app, Stories::class.java).build()
        try {
            val db = room.library()
            val book = db.saveBook(Book(title = "Arquivo", summary = "", genre = "", style = "", cover = ""))
            val actors = cases.map { it.viewer }.filter { it != PUBLIC }.distinct().associateWith { viewer ->
                db.save(Entry(book = book, title = viewer, kind = CHARACTER, audience = viewer,
                    text = "{}", status = OFFICIAL))
            }
            val ids = cases.map { case ->
                db.save(Entry(book = book, kind = MEMORY, text = case.distractor, status = OFFICIAL))
                val subject = actors[case.viewer]
                val item = Entry(book = book, kind = if (subject == null) MEMORY else KNOWLEDGE,
                    text = case.memory, audience = case.viewer, status = OFFICIAL,
                    metadata = if (subject == null) "" else """{"subject":${subject.id}}""")
                if (case.previous == null) db.save(item).id
                else {
                    val old = db.save(item.copy(text = case.previous))
                    db.save(old.copy(status = "Corrigida", text = case.memory)).id
                }
            }
            if (name == "independent") db.save(Entry(book = book, kind = SCENE, title = "Último turno",
                text = "O portão se fechou atrás de Elvar.", status = OFFICIAL))
            EmbeddingIndexer(room.embeddings(), LocalEmbeddings(app.assets)).index(book)
            val semantic = SemanticMemorySearch(room, { LocalEmbeddings(app.assets) })
            val hybrid = HybridMemorySearch(room, semantic, timeoutMs = 15000)
            val baseline = mutableListOf<Observation>()
            val dense = mutableListOf<Observation>()
            val reports = strategies.associateWith { mutableListOf<Observation>() }
            val queries = cases.map { it.query } + absent
            for ((index, query) in queries.withIndex()) {
                val viewer = cases.getOrNull(index)?.viewer ?: PUBLIC
                val target = ids.getOrNull(index)
                fun observe(hits: List<Hit>, context: String, ns: Long) = Observation(
                    hits.indexOfFirst { it.owner == target } + 1, hits.size, ns, context.length,
                    target != null && "#$target [" in context)
                val start = System.nanoTime()
                val current = db.candidates(book, query, viewer)
                val textEnd = System.nanoTime()
                val candidates = semantic.search(book, query, 96, SemanticFilter(viewer)).map { it.source }
                val denseEnd = System.nanoTime()
                val context = ContextAssembler.assemble(current, 16000, viewer, "")
                baseline += observe(current.memory, context, textEnd - start)
                dense += observe(candidates, ContextAssembler.assemble(current.copy(memory = candidates),
                    16000, viewer, ""), denseEnd - textEnd)
                for ((strategy, rows) in reports) {
                    val result = hybrid.search(book, query, viewer, strategy = strategy)
                    assertFalse(result.fallback)
                    assertTrue(result.context.length <= 16000)
                    assertEquals(current.excerpt, result.snapshot.excerpt)
                    assertTrue(result.matches.none { it.audience != PUBLIC && it.audience != viewer })
                    rows += observe(result.matches, result.context, result.textNs + result.semanticNs + result.fusionNs)
                }
            }
            report("$name textual", baseline, cases.size, baseline)
            report("$name semantic", dense, cases.size, baseline)
            for ((strategy, rows) in reports) report("$name $strategy", rows, cases.size, baseline)
        } finally {
            room.close()
        }
    }

    @Test fun compareFusionStrategies() = runBlocking {
        val original = SemanticQualityTest()
        val cases = original.examples.mapIndexed { i, row ->
            Case(row.memory, row.query, row.distractor, if (i == 21) "A fortaleza de Orma fica no litoral norte." else null)
        }
        evaluate("original", cases, original.absent, Fusion.entries)
    }

    @Test fun independentValidation() = runBlocking {
        val cases = listOf(
            Case("Elvar perdeu a mãe na avalanche.", "Por que Elvar ficou órfão?", "Elvin perdeu a mãe na guerra."),
            Case("O regente proibiu navios no estreito.", "Qual ordem do soberano impede a passagem dos barcos?",
                "O regente mandou construir barcos no estaleiro."),
            Case("Só Maelis sabe que o alçapão leva à mina.", "Que passagem secreta Maelis conhece?",
                "A passagem pública de Maelis leva ao jardim.", viewer = "Maelis"),
            Case("Taren não aceitou o suborno do juiz.", "Taren recusou dinheiro do magistrado?",
                "Tarim aceitou o suborno do juiz."),
            Case("A espada de Fenn é de cobre.", "Qual metal foi usado na lâmina de Fenn?",
                "A espada de Fenna é de ferro.", "A espada de Fenn é de prata."),
            Case("A seca destruiu as lavouras e causou fome.", "Por que faltou comida depois da estiagem?",
                "A seca impediu a travessia do rio."),
            Case("No inverno de 812, Kaia jurou cuidar do órfão.", "Que promessa antiga Kaia fez?",
                "Kaia prometeu entregar um bilhete amanhã."),
            Case("A torre caiu antes da fundação da cidade.", "Que ruína antecede o nascimento da vila?",
                "A torre nova foi erguida depois da fundação da cidade."),
            Case("Neris ficou surda após a explosão da forja.", "Que sequela a explosão deixou em Neris?",
                "Nerisa perdeu a mão na explosão da forja."),
            Case("O portão só abre com a voz da sentinela.", "Continue a cena do portão. Como abrir a entrada?",
                "A sentinela guardava o portão de outro castelo."),
            Case("O arauto entregou uma carta ao inimigo.", "Quem levou a mensagem ao adversário?",
                "O arauto queimou uma carta da irmã."),
            Case("A feiticeira usou o próprio sangue para curar o lobo.", "O que custou o feitiço de cura?",
                "O lobo sangrou ao atacar a feiticeira.")
        )
        evaluate("independent", cases, listOf("Quem dirigiu o automóvel?", "Qual o valor do ingresso?",
            "Onde nasceu o astronauta?", "Quem inventou o rádio?"), listOf(Fusion.COMPLEMENT))
    }
}
