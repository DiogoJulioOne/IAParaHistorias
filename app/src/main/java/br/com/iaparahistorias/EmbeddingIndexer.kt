package br.com.iaparahistorias

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class EmbeddingIndexer(private val dao: EmbeddingDao, private val provider: EmbeddingProvider) {
    private val model = provider.model

    suspend fun observe(generating: Flow<Boolean>) {
        dao.pendingBook(model.name, model.version, model.dimension)
            .combine(generating) { book, busy -> if (busy) null else book }
            .distinctUntilChanged()
            .collectLatest { book ->
                if (book == null) return@collectLatest
                try {
                    index(book)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A próxima abertura pode retomar os trechos pendentes. O FTS4 segue independente.
                }
            }
    }

    suspend fun index(book: Long) = withContext(Dispatchers.IO) {
        var started = false
        try {
            while (true) {
                ensureActive()
                val items = dao.pending(book, model.name, model.version, model.dimension, 8)
                if (items.isEmpty()) break
                val hashes = items.associateWith { sha256(it.body.toByteArray()) }
                val unique = hashes.entries.distinctBy { it.value }
                val known = mutableMapOf<String, Embedding>()
                for ((_, hash) in unique) {
                    dao.find(book, hash, model.name, model.version, model.dimension)?.let { known[hash] = it }
                }
                val needed = unique.filter { it.value !in known }
                if (needed.isNotEmpty()) {
                    if (!started) {
                        provider.initialize()
                        started = true
                    }
                    val vectors = provider.embed(needed.map { it.key.body })
                    require(vectors.size == needed.size)
                    for ((index, vector) in vectors.withIndex()) {
                        require(vector.size == model.dimension && vector.all { it.isFinite() })
                        val hash = needed[index].value
                        val empty = vector.all { it == 0f }
                        val bytes = if (empty) byteArrayOf() else ByteBuffer.allocate(vector.size * 4)
                            .order(ByteOrder.LITTLE_ENDIAN).apply { asFloatBuffer().put(vector) }.array()
                        known[hash] = Embedding(book = book, hash = hash, model = model.name,
                            version = model.version, dimension = model.dimension, vector = bytes,
                            state = if (empty) "EMPTY" else "READY")
                    }
                }
                ensureActive()
                dao.commit(book, hashes.map { (item, hash) -> IndexedItem(item, known.getValue(hash)) })
                delay(80)
            }
        } finally {
            provider.close()
        }
    }
}
