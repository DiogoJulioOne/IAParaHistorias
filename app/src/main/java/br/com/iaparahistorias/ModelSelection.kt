package br.com.iaparahistorias

const val GEMINI = GeminiModels.DEFAULT
const val ALTERNATIVE = "gemini-3.6-flash"

fun selectedModel(value: String?): String = when (value) {
    "Gemini 3.6 Flash" -> ALTERNATIVE
    in GeminiModels.freeText -> value!!
    else -> GEMINI
}
