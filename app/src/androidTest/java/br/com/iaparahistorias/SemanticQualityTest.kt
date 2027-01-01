package br.com.iaparahistorias

import android.os.Bundle
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SemanticQualityTest {
    internal data class Example(val memory: String, val query: String, val distractor: String)

    internal val examples = listOf(
        Example("O pai de Aldren morreu durante o cerco à capital.",
            "Por que Aldren tem medo de perder sua família?", "O pai de Aldrin venceu a batalha da capital."),
        Example("O monarca Périon abdicou do trono de prata.",
            "Quem renunciou à coroa?", "Périon entregou a coroa de flores à noiva."),
        Example("A bruxa Iara consome uma lembrança a cada feitiço.",
            "Qual é o preço da magia de Iara?", "A magia de Yara esgota as reservas de água."),
        Example("A irmã de Nilo se casou com o capitão dos guardas.",
            "Quem é o cunhado de Nilo?", "O irmão de Nilo é capitão de um navio."),
        Example("A espiã Tália usa o codinome Andorinha.",
            "Quem se esconde por trás da identidade de Andorinha?", "Tália criou uma andorinha ferida."),
        Example("Depois do incêndio, Eron tem pesadelos com labaredas.",
            "Que trauma faz Eron acordar assustado?", "Eron dorme mal por causa do barulho da taverna."),
        Example("A duquesa Liora foi envenenada na ceia.",
            "Quem sofreu uma intoxicação no jantar?", "A duquesa Liana serviu uma ceia ao rei."),
        Example("Um golpe de machado abriu o ombro esquerdo de Borin.",
            "Como Borin se feriu?", "Borin quebrou o braço direito num acidente."),
        Example("Dália jurou proteger o filho da rainha.",
            "Que promessa Dália fez sobre o príncipe?", "Dália prometeu devolver a espada da rainha."),
        Example("O conselho dos mercadores recusou o novo imposto do duque.",
            "Por que os comerciantes enfrentaram a nobreza?", "O duque vendeu uma licença aos comerciantes."),
        Example("Há três séculos, a enchente cobriu o antigo santuário.",
            "Quando o templo submergiu?", "O novo templo foi construído há vinte anos."),
        Example("Mira não matou o mensageiro na ponte.",
            "Quem foi inocentada da morte do emissário?", "Mira matou o assassino do mensageiro."),
        Example("O dragão de cinzas só desperta ao ouvir um sino.",
            "O que acorda a criatura adormecida?", "O sino anuncia o início das aulas."),
        Example("A capitã Selene escondeu o mapa sob uma tábua do convés.",
            "Onde foi guardada a carta náutica?", "Selene rasgou a carta de despedida."),
        Example("A coroa de Valtor foi roubada pelos rebeldes.",
            "Quem furtou a joia real?", "A coroa de Valtor foi consertada pelo ourives."),
        Example("A herdeira do norte fugiu a cavalo pela mata.",
            "Como a princesa escapou pela floresta?", "A princesa atravessou a floresta numa carruagem."),
        Example("O ferreiro Aroldo forjou uma lâmina de obsidiana.",
            "Quem fabricou a espada de pedra vulcânica?", "Aroldo afiou a espada de aço do príncipe."),
        Example("O general Darion perdeu a visão na batalha do vale.",
            "Por que Darion ficou cego?", "O general Darian perdeu o ouvido no vale."),
        Example("Um pacto de sangue impede Nara de mentir.",
            "Por que Nara sempre fala a verdade?", "Nara fala sobre a verdade que descobriu."),
        Example("A ponte de pedra caiu durante o terremoto.",
            "Qual travessia foi destruída pelo tremor?", "O tremor danificou a muralha de pedra."),
        Example("O oráculo proibiu a entrada de crianças na cripta.",
            "Quem não pode visitar a sepultura?", "As crianças levaram flores ao cemitério."),
        Example("A fortaleza de Orma fica no litoral sul.",
            "Onde está o castelo de Orma?", "Orma nasceu no litoral norte."),
        Example("O bardo Cael é o pai biológico da princesa.",
            "Qual é o segredo da origem da filha da rainha?", "O bardo Kael cantou para a filha da rainha."),
        Example("O aprendiz recebeu a tarefa de localizar o grimório perdido.",
            "Qual é a missão de encontrar o livro mágico?", "O aprendiz recebeu um livro de receitas.")
    )
    internal val absent = listOf("Quem inventou a locomotiva?", "Qual o preço da gasolina?",
        "Quem governa Marte?", "Qual era a senha do computador?", "Onde fica o aeroporto?", "Quem ganhou o campeonato?")

    private data class Run(val position: Int, val count: Int, val ms: Double)

    private fun report(label: String, runs: List<Run>) {
        val valid = runs.take(examples.size)
        val misses = runs.drop(examples.size)
        val mrr = valid.sumOf { if (it.position == 0) 0.0 else 1.0 / it.position } / valid.size
        val top5 = valid.count { it.position in 1..5 }
        val top10 = valid.count { it.position in 1..10 }
        val falsePositives = misses.count { it.count > 0 }
        val empty = runs.count { it.count == 0 }
        val time = runs.map { it.ms }.average()
        val output = "$label recall5=$top5 recall10=$top10 MRR=$mrr empty=$empty FP=$falsePositives ms=$time " +
            "positions=${valid.map { it.position }}"
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("quality", output) })
    }

    @Test fun compareWithExistingRetrieval() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val room = Room.inMemoryDatabaseBuilder(app, Stories::class.java).build()
        try {
            val db = room.library()
            val book = db.saveBook(Book(title = "Orma", summary = "", genre = "", style = "", cover = ""))
            val expected = examples.mapIndexed { i, case ->
                db.save(Entry(book = book, kind = MEMORY, text = case.distractor, status = OFFICIAL))
                val record = Entry(book = book, kind = MEMORY, text = case.memory, status = OFFICIAL)
                if (i == 21) {
                    val obsolete = db.save(record.copy(text = "A fortaleza de Orma fica no litoral norte."))
                    db.save(obsolete.copy(text = case.memory, status = "Corrigida")).id
                } else db.save(record).id
            }
            EmbeddingIndexer(room.embeddings(), LocalEmbeddings(app.assets)).index(book)
            val engine = SemanticMemorySearch(room, { LocalEmbeddings(app.assets) })
            val semantic = mutableListOf<Run>()
            val fts = mutableListOf<Run>()
            val thresholds = listOf(0.3, 0.5, 0.7, 0.85)
            val variants = thresholds.associateWith { mutableListOf<Run>() }
            for ((i, query) in (examples.map { it.query } + absent).withIndex()) {
                val target = expected.getOrNull(i)
                val start = System.nanoTime()
                val hits = engine.search(book, query, examples.size * 2)
                val end = System.nanoTime()
                assertTrue(hits.none { "fortaleza de Orma fica no litoral norte" in it.source.body })
                val startFts = System.nanoTime()
                val current = db.candidates(book, query).memory
                val endFts = System.nanoTime()
                val ms = (end - start) / 1e6
                semantic += Run(hits.indexOfFirst { it.source.owner == target } + 1, hits.size, ms)
                fts += Run(current.indexOfFirst { it.owner == target } + 1, current.size, (endFts - startFts) / 1e6)
                for ((threshold, results) in variants) {
                    val kept = hits.filter { it.similarity >= threshold }
                    results += Run(kept.indexOfFirst { it.source.owner == target } + 1, kept.size, ms)
                }
            }
            report("semantic", semantic)
            report("FTS4+Recall", fts)
            for ((threshold, results) in variants) report("min=$threshold", results)
            assertTrue(semantic.any { it.position == 1 })
            assertTrue(semantic.count { it.position in 1..10 } >= examples.size / 2)
            assertTrue(semantic.first().position in 1..10)
        } finally {
            room.close()
        }
    }
}
