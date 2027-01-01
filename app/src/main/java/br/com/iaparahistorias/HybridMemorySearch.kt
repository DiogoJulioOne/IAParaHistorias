package br.com.iaparahistorias

import androidx.room.withTransaction
import kotlinx.coroutines.*

internal enum class Fusion { RRF, WEIGHTED_RRF, NORMALIZED, COMPLEMENT }

internal data class HybridResult(
    val snapshot: Candidates, val matches: List<Hit>, val context: String,
    val fallback: Boolean, val textNs: Long, val semanticNs: Long, val fusionNs: Long
)

internal object HybridRanking {
    val questionWords = setOf("quem", "porque", "era", "esta", "estao", "tem", "teve", "fica",
        "qual", "quais", "sao", "foi", "por", "isso", "pelo", "pela", "aos", "ou",
        "sobre", "ate", "continue", "continuar", "aconteceu", "acontece", "depois")

    fun anchors(query: String) = Recall.searchTerms(query) - questionWords

    private const val OFFSET = 10
    private const val TEXT_WEIGHT = 2.0

    private fun normalized(scores: List<Double>): List<Double> {
        val low = scores.minOrNull() ?: return emptyList()
        val high = scores.maxOrNull()!!
        return scores.map { if (high == low) 1.0 else (it - low) / (high - low) }
    }

    fun combine(text: List<Pair<Hit, Double>>, semantic: List<SemanticHit>, strategy: Fusion): List<Hit> {
        val lexical = text.distinctBy { it.first.body.trim() }
        val dense = semantic.distinctBy { it.source.body.trim() }
        if (strategy == Fusion.COMPLEMENT) {
            val ordered = lexical.take(5).map { it.first } + dense.map { it.source } + lexical.drop(5).map { it.first }
            val corrections = ordered.filter { it.status == "Corrigida" }.associateBy { it.body.trim() }
            return ordered.distinctBy { it.body.trim() }.map { corrections[it.body.trim()] ?: it }
        }
        val scores = linkedMapOf<String, Double>()
        val sources = linkedMapOf<String, Hit>()
        fun add(hit: Hit, value: Double) {
            val key = hit.body.trim()
            scores[key] = scores.getOrDefault(key, 0.0) + value
            if (key !in sources || hit.status == "Corrigida") sources[key] = hit
        }
        val textScores = if (strategy == Fusion.NORMALIZED) normalized(lexical.map { it.second }) else emptyList()
        val denseScores = if (strategy == Fusion.NORMALIZED) normalized(dense.map { it.similarity }) else emptyList()
        val weight = if (strategy == Fusion.WEIGHTED_RRF) TEXT_WEIGHT else 1.0
        lexical.forEachIndexed { index, (hit, _) ->
            add(hit, if (strategy == Fusion.NORMALIZED) textScores[index] else weight / (OFFSET + index + 1))
        }
        dense.forEachIndexed { index, hit ->
            add(hit.source, if (strategy == Fusion.NORMALIZED) denseScores[index] else 1.0 / (OFFSET + index + 1))
        }
        return scores.keys.sortedByDescending { scores.getValue(it) }.map { sources.getValue(it) }
    }
}

internal class HybridMemorySearch(
    private val room: Stories,
    private val semantic: SemanticMemorySearch,
    private val timeoutMs: Long = 1500,
    private val resourcesAvailable: () -> Boolean = {
        val runtime = Runtime.getRuntime()
        runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory() >= 8L * 1024 * 1024
    }
) {
    private val library = room.library()
    private val dao = room.embeddings()

    private suspend fun semanticHits(book: Long, query: String, viewer: String): List<SemanticHit> {
        if (!resourcesAvailable() || query.isBlank()) return emptyList()
        return try {
            withTimeoutOrNull(timeoutMs) {
                semantic.search(book, query, 10, SemanticFilter(viewer))
            }.orEmpty()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun verified(book: Long, hits: List<SemanticHit>, eligible: Set<Hit>): List<SemanticHit> {
        val model = hits.firstOrNull()?.model ?: return emptyList()
        if (dao.pending(book, model.name, model.version, model.dimension, 1).isNotEmpty()) return emptyList()
        val sources = dao.searchSources(book, model.name, model.version, model.dimension,
            hits.map { it.passage }).associateBy { it.passage }
        return hits.filter { hit ->
            val current = sources[hit.passage]
            current != null && current.revision == hit.revision && current.hit == hit.source &&
                current.hit in eligible && current.hash == sha256(hit.source.body.toByteArray())
        }
    }

    suspend fun search(book: Long, query: String, viewer: String = PUBLIC, limit: Int = 16000,
                       strategy: Fusion = Fusion.COMPLEMENT): HybridResult = withContext(Dispatchers.Default) {
        val perspective = viewer.ifBlank { PUBLIC }
        val start = System.nanoTime()
        val dense = semanticHits(book, query, perspective)
        ensureActive()
        val semanticEnd = System.nanoTime()
        val (text, valid) = room.withTransaction {
            val current = library.retrieve(book, query, perspective, false, true)
            val verified = verified(book, dense, current.eligible.toHashSet())
            current to verified
        }
        ensureActive()
        val textEnd = System.nanoTime()
        val base = text.snapshot
        val lexical = text.scored.asSequence().filter { (hit, _) ->
            hit.status == "Corrigida" || base.current(hit.body) == hit.body
        }.distinctBy { it.first.body.trim() }.take(96).toList()
        // A proximidade vetorial sozinha não comprova que a obra contém uma resposta.
        val supported = if (lexical.isEmpty()) emptyList() else valid
        val matches = HybridRanking.combine(lexical, supported, strategy).take(96)
        val priorities = text.priorities.distinctBy { it.body.trim() }
        val recent = if (matches.isEmpty()) emptyList() else text.recent
        val memory = (priorities + matches + recent).distinctBy { it.body.trim() }.take(96)
        val snapshot = base.copy(memory = memory)
        val context = ContextAssembler.assemble(snapshot, limit, perspective, "")
        HybridResult(snapshot, matches, context, valid.isEmpty(), textEnd - semanticEnd,
            semanticEnd - start, System.nanoTime() - textEnd)
    }
}
