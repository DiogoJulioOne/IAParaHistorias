package br.com.iaparahistorias

import org.junit.Assert.*
import org.junit.Test

class HybridRankingTest {
    private val model = EmbeddingModel("test", "1", 2)
    private fun hit(id: Long, body: String) = Hit(MEMORY, "", OFFICIAL, "", 0, body, id, PUBLIC, AUTHOR)

    @Test fun agreementAndDeterministicTies() {
        val a = hit(1, "Coroa")
        val b = hit(2, "Espada")
        val c = hit(3, "Anel")
        val text = listOf(a to 5.0, b to 2.0)
        val semantic = listOf(SemanticHit(c, 3, 0, 0.9, model), SemanticHit(b, 2, 0, 0.8, model),
            SemanticHit(b.copy(owner = 4), 4, 0, 0.7, model))
        for (strategy in Fusion.entries) {
            val result = HybridRanking.combine(text, semantic, strategy)
            assertEquals(setOf(a, b, c), result.toSet())
            assertEquals(3, result.size)
            assertEquals(result, HybridRanking.combine(text, semantic, strategy))
        }
        assertEquals(listOf(b, a, c), HybridRanking.combine(text, semantic, Fusion.RRF))
        assertEquals(listOf(a, b, c), HybridRanking.combine(text, semantic, Fusion.COMPLEMENT))
        assertEquals(listOf(a, c, b), HybridRanking.combine(text, semantic, Fusion.NORMALIZED))
    }

    @Test fun scaleIndependenceAndCorrectionPrecedence() {
        val first = hit(1, "Pedra")
        val second = hit(2, "Ferro")
        val correction = first.copy(owner = 3, status = "Corrigida")
        val semantic = listOf(SemanticHit(correction, 3, 1, 0.5, model))
        val text = listOf(first to 100.0, second to 5.0)
        for (strategy in Fusion.entries) {
            val result = HybridRanking.combine(text, semantic, strategy)
            assertEquals(result, HybridRanking.combine(text.map { it.first to it.second * 1000 }, semantic, strategy))
            assertEquals(2, result.size)
            assertEquals(correction, result.first())
        }
    }
}
