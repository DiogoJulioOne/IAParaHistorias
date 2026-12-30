package br.com.iaparahistorias

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelSelectionTest {
    @Test fun selectedModelSurvivesUpgrade() {
        assertEquals(GEMINI, selectedModel("Gemini"))
        assertEquals(ALTERNATIVE, selectedModel("Gemini 3.6 Flash"))
        assertEquals("gemini-3.5-flash-lite", selectedModel("gemini-3.5-flash-lite"))
        assertEquals(GEMINI, selectedModel(null))
    }
}
