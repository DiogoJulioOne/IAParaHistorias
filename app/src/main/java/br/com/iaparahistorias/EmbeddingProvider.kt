package br.com.iaparahistorias

import android.content.res.AssetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.security.MessageDigest
import java.text.Normalizer
import kotlin.math.sqrt

internal data class EmbeddingModel(val name: String, val version: String, val dimension: Int)

internal interface EmbeddingProvider : Closeable {
    val model: EmbeddingModel
    suspend fun initialize()
    suspend fun embed(texts: List<String>): List<FloatArray>
}

internal fun sha256(data: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(data).toHexString()

/** A tabela compacta usa subpalavras Unigram, média e normalização L2. */
internal class LocalEmbeddings(private val readModel: () -> ByteArray) : EmbeddingProvider {
    constructor(assets: AssetManager) : this({ assets.open("pt19.bin").use { it.readBytes() } })

    override val model = EmbeddingModel("m2v-bge-m3-ptbr-en", "pt19-int8-v1", 64)
    private class Piece(val score: Int, val scale: Float, val weights: ByteArray)
    private var pieces: Map<String, Piece>? = null

    override suspend fun initialize() = withContext(Dispatchers.Default) {
        if (pieces != null) return@withContext
        val bytes = readModel()
        require(sha256(bytes) == "b3d0e5f92be846fbec171b7189e9eb3a730aa39aacd126bddee67d6d4fd12956")
        val table = HashMap<String, Piece>(8192)
        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readInt() == 0x50543139)
            val count = input.readUnsignedShort()
            require(count == 6144 && input.readUnsignedShort() == model.dimension)
            repeat(count) { index ->
                if (index % 128 == 0) ensureActive()
                val token = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }.decodeToString()
                val score = input.readShort().toInt()
                val scale = input.readFloat()
                require(scale.isFinite() && scale > 0f)
                val weights = ByteArray(model.dimension).also { input.readFully(it) }
                require(table.put(token, Piece(score, scale, weights)) == null)
            }
            require(input.read() == -1)
        }
        pieces = table
    }

    override suspend fun embed(texts: List<String>) = withContext(Dispatchers.Default) {
        val table = checkNotNull(pieces)
        texts.map { text ->
            ensureActive()
            val sum = FloatArray(model.dimension)
            val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()
            for (match in words.findAll(normalized)) {
                ensureActive()
                accumulate("▁" + match.value, table, sum)
            }
            val length = sqrt(sum.sumOf { it.toDouble() * it }).toFloat()
            if (length > 0f) for (i in sum.indices) sum[i] /= length
            sum
        }
    }

    private fun accumulate(word: String, table: Map<String, Piece>, sum: FloatArray) {
        val scores = IntArray(word.length + 1) { Int.MIN_VALUE }
        val previous = IntArray(scores.size)
        val chosen = arrayOfNulls<Piece>(scores.size)
        scores[0] = 0
        for (start in word.indices) {
            if (scores[start] == Int.MIN_VALUE) continue
            for (end in start + 1..minOf(start + 24, word.length)) {
                val piece = table[word.substring(start, end)] ?: continue
                val score = scores[start] + piece.score
                if (score > scores[end]) {
                    scores[end] = score
                    previous[end] = start
                    chosen[end] = piece
                }
            }
        }
        var end = word.length
        while (end > 0) {
            val piece = chosen[end] ?: return
            for (i in sum.indices) sum[i] += piece.weights[i] * piece.scale
            end = previous[end]
        }
    }

    override fun close() { pieces = null }

    private companion object {
        val words = Regex("[a-záàâãéêíóôõúüç]{1,80}")
    }
}
