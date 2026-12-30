package br.com.iaparahistorias

import kotlinx.coroutines.flow.Flow

data class GenerationRequest(val prompt: String, val model: String, val instructions: String = "", val maxTokens: Int = 2048,
                             val json: Boolean = false)

sealed interface GenerationEvent {
    data class Fragment(val text: String) : GenerationEvent
    data object Complete : GenerationEvent
    data class Error(val reason: Failure) : GenerationEvent
}

enum class Failure {
    MISSING_KEY, INVALID_KEY, PERMISSION, MODEL, QUOTA, UNAVAILABLE, CONNECTION, TIMEOUT,
    INTERRUPTED, EMPTY, BLOCKED, LIMIT, STORAGE, INVALID_RESPONSE
}

sealed interface ModelResult {
    data class Available(val models: List<String>) : ModelResult
    data class Error(val reason: Failure) : ModelResult
}

interface AIProvider {
    suspend fun validate(key: String): ModelResult
    fun generate(request: GenerationRequest): Flow<GenerationEvent>
    // Cancelar a coroutine coletora interrompe a requisição e fecha o stream.
}
