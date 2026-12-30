package br.com.iaparahistorias

data class Patch(val storyId: Long, val activeId: Long?, val location: String? = null, val goal: String? = null)

/** A resposta pertence a uma única geração e só é aplicável após conclusão explícita. */
class GenerationStream(private val id: String, private val base: SceneState) {
    private var complete = false

    fun receive(generationId: String, event: GenerationEvent): String {
        require(id == generationId && !complete)
        return when (event) {
            is GenerationEvent.Fragment -> event.text
            GenerationEvent.Complete -> { complete = true; "" }
            is GenerationEvent.Error -> throw ProviderError(event.reason)
        }
    }

    fun completed(): Patch {
        check(complete)
        return Patch(base.storyId, base.activeChapterId)
    }
}

class ProviderError(val reason: Failure) : Exception()
