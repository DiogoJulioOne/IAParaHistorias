package br.com.iaparahistorias

import org.junit.Assert.*
import org.junit.Test

class ResponseLengthTest {
    @Test fun explicitUnitsOverrideDefault() {
        assertEquals(ResponseLength(500, false), ResponseLength.from("Escreva 500 palavras.", 1500))
        assertEquals(ResponseLength(2500, true), ResponseLength.from("Até 2.500 caracteres", 800))
        assertEquals(ResponseLength(2000, false), ResponseLength.from("Use 2 mil palavras", 500))
        assertEquals(ResponseLength(900, false), ResponseLength.from("Às 18 horas", 900))
        assertEquals(ResponseLength(900, false), ResponseLength.from("100 tokens", 900))
        assertTrue(ResponseLength.from("4000 palavras", 800).tokenBudget >
            ResponseLength.from("4000 caracteres", 800).tokenBudget)
    }

    @Test fun wordsApplyToChatAndOpeningInAllModes() {
        for (mode in modes) {
            for (task in listOf(CHAT, OPENING)) {
                val intent = ContinuityManager.intent(task, "continue")
                val instructions = ModePolicy.instructions(mode, task, intent, ResponseLength(950, false))
                assertTrue(instructions.contains("950 palavras"))
                assertTrue(instructions.contains("conclua a frase"))
            }
        }
    }
}
