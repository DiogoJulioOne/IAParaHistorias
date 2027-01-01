package br.com.iaparahistorias

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.TreeSet
import kotlin.math.sqrt

internal data class SemanticFilter(
    val viewer: String = PUBLIC,
    val kinds: Set<String> = emptySet(),
    val categories: Set<String> = emptySet(),
    val onlyFacts: Boolean = false,
    val minimum: Double? = null
)

internal data class SemanticHit(val source: Hit, val passage: Long, val revision: Long, val similarity: Double, val model: EmbeddingModel)
internal class SemanticModelUnavailable(cause: Exception) : Exception("Modelo local indisponível", cause)

internal fun cosine(left: FloatArray?, right: FloatArray?): Double? {
    if (left == null || right == null || left.isEmpty() || left.size != right.size) return null
    var dot = 0.0
    var a = 0.0
    var b = 0.0
    for (i in left.indices) {
        val x = left[i].toDouble()
        val y = right[i].toDouble()
        if (!x.isFinite() || !y.isFinite()) return null
        dot += x * y
        a += x * x
        b += y * y
    }
    if (a == 0.0 || b == 0.0) return null
    return (dot / (sqrt(a) * sqrt(b))).coerceIn(-1.0, 1.0)
}

internal fun decodeVector(bytes: ByteArray?, dimension: Int): FloatArray? {
    if (bytes == null || dimension <= 0 || bytes.size != dimension * Float.SIZE_BYTES) return null
    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    return FloatArray(dimension).also { buffer.get(it) }
}

private data class Ranked(val row: SearchRow, val score: Double)

private val ranking = compareByDescending<Ranked> { it.score }
    .thenByDescending { it.row.hit.status == "Corrigida" }
    .thenBy { it.row.passage }

internal fun scopedVisibility(identities: Identities, viewer: String): MemoryVisibility? {
    if (viewer == PUBLIC || viewer == PLAYER_ONLY) return MemoryVisibility(identities, viewer, person = null)
    val person = identities.resolve(viewer) ?: return null
    if (person.kind != CHARACTER || person.title in listOf(PUBLIC, PRIVATE, PLAYER_ONLY) ||
        identities.resolve(person.title)?.id != person.id) return null
    return MemoryVisibility(identities, viewer, person = person)
}

internal class SemanticMemorySearch(
    private val room: Stories,
    private val provider: () -> EmbeddingProvider,
    private val onComparison: suspend (Long) -> Unit = {}
) {
    private val dao = room.embeddings()
    private val library = room.library()

    private fun SemanticFilter.accepts(hit: Hit, visibility: MemoryVisibility): Boolean {
        if (onlyFacts && (hit.status !in facts || hit.kind == PLAN || hit.category == "Ideias para capítulos futuros")) return false
        if (kinds.isNotEmpty() && hit.kind !in kinds) return false
        if (categories.isNotEmpty() && hit.category !in categories) return false
        if (hit.kind in listOf(PLAYER, DIARY, ITEMS)) return viewer == PLAYER_ONLY && hit.audience == PLAYER_ONLY
        if (hit.audience == PRIVATE || hit.audience.isBlank()) return false
        return try {
            visibility.allows(hit)
        } catch (_: org.json.JSONException) {
            false
        }
    }

    private suspend fun embed(text: String, engine: EmbeddingProvider): FloatArray? {
        try {
            engine.initialize()
            val vector = engine.embed(listOf(text)).single()
            require(vector.size == engine.model.dimension && vector.all { it.isFinite() })
            return vector.takeIf { it.any { value -> value != 0f } }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw SemanticModelUnavailable(error)
        }
    }

    suspend fun search(book: Long, query: String, limit: Int = 5,
                       filter: SemanticFilter = SemanticFilter()): List<SemanticHit> = withContext(Dispatchers.Default) {
        require(limit in 0..100)
        require(filter.minimum == null || filter.minimum in -1.0..1.0)
        if (query.isBlank() || limit == 0 || book <= 0) return@withContext emptyList()
        val access = scopedVisibility(Identities(library.entities(book)), filter.viewer) ?: return@withContext emptyList()
        val engine = provider()
        val model = engine.model
        val input = engine.use { embed(query, it) } ?: return@withContext emptyList()
        val best = TreeSet(ranking)
        val byContent = mutableMapOf<Long, Ranked>()
        var after = 0L
        while (true) {
            ensureActive()
            val rows = dao.searchBatch(book, model.name, model.version, model.dimension, after)
            if (rows.isEmpty()) break
            after = rows.last().passage
            val start = System.nanoTime()
            for (row in rows) {
                ensureActive()
                if (!filter.accepts(row.hit, access)) continue
                val score = cosine(input, decodeVector(row.vector, model.dimension)) ?: continue
                if (filter.minimum != null && score < filter.minimum) continue
                val item = Ranked(row, score)
                val duplicate = byContent[row.embedding]
                if (duplicate != null && ranking.compare(item, duplicate) >= 0) continue
                if (duplicate != null) best.remove(duplicate)
                best.add(item)
                byContent[row.embedding] = item
                if (best.size > limit) byContent.remove(best.pollLast()!!.row.embedding)
            }
            onComparison(System.nanoTime() - start)
        }
        if (best.isEmpty()) return@withContext emptyList()

        // A indexação e a edição podem avançar durante a comparação. Só ler o texto dos finalistas.
        room.withTransaction {
            val current = scopedVisibility(Identities(library.entities(book)), filter.viewer) ?: return@withTransaction emptyList()
            val sources = dao.searchSources(book, model.name, model.version, model.dimension,
                best.map { it.row.passage }).associateBy { it.passage }
            val maxLength = sources.values.maxOfOrNull { it.hit.body.length } ?: return@withTransaction emptyList()
            val obsolete = library.replacements(book, maxLength).filter { it.length >= 3 && !it.startsWith("{") }
            best.mapNotNull { (row, score) ->
                ensureActive()
                val fresh = sources[row.passage] ?: return@mapNotNull null
                val hit = fresh.hit
                if (fresh.revision != row.revision || fresh.embedding != row.embedding ||
                    !fresh.vector.contentEquals(row.vector) || !filter.accepts(hit, current) ||
                    sha256(hit.body.toByteArray()) != fresh.hash) return@mapNotNull null
                if (hit.status != "Corrigida" && obsolete.any { hit.body.contains(it, ignoreCase = true) })
                    return@mapNotNull null
                SemanticHit(hit, fresh.passage, fresh.revision, score, model)
            }
        }
    }
}
