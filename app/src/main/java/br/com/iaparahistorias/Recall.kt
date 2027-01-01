package br.com.iaparahistorias

import java.text.Normalizer
import kotlin.math.sqrt

const val AUTHOR = "Autor"
const val NARRATOR = "Narrador"
const val IMMERSIVE = "Imersivo"
const val SCENE = "Cenas"
const val PLAYER = "Meu personagem"
const val DIARY = "Diário"
const val ITEMS = "Pertences"
const val WORLD = "Universo"
const val RULES = "Regras"
const val LOCATIONS = "Locais"
const val TIMELINE = "Cronologia"
const val LINKS = "Relacionamentos"
const val ARCS = "Arcos"
const val KNOWLEDGE = "Conhecimento"
const val PUBLIC = "Público"
const val PRIVATE = "Reservado"
const val PLAYER_ONLY = "Jogador"
val modes = listOf(AUTHOR, NARRATOR, IMMERSIVE)
val worldSections = listOf(ORGANIZATION, PENDING, WORLD, LOCATIONS, RULES, TIMELINE, LINKS, PLAN, ARCS)
val knowledgeTypes = listOf("Sabe", "Acredita", "Suspeita", "Rumor", "Informação falsa", "Segredo", "Desconhece")

fun Book.sections(): List<String> {
    val base = when (mode) {
        AUTHOR -> listOf(CHAT, CHAPTER, CHARACTER, MEMORY)
        NARRATOR -> listOf(CHAT, SCENE, CHARACTER, MEMORY)
        else -> listOf(CHAT, PLAYER, DIARY, ITEMS, LINKS, KNOWLEDGE, SCENE, CHARACTER, MEMORY)
    }
    return (base + worldSections + KNOWLEDGE).distinct()
}

fun Entry.visibleTo(viewer: String): Boolean {
    if (!isCurrent()) return false
    if (viewer.isBlank()) return true
    if (kind == CHAT) return audience == viewer
    if (kind == CHARACTER) return viewer != PUBLIC && (audience == viewer || names().contains(viewer.trim().lowercase()))
    if (kind == PLAYER || kind == DIARY || kind == ITEMS) return viewer == PLAYER_ONLY
    return audience == PUBLIC || audience == viewer
}

fun Entry.conflicts(other: Entry): Boolean = incompatible(other)

val facts = setOf("Aprovada", "Já ocorreu", "Corrigida", OFFICIAL)

object Recall {
    private val tokens = Regex("[a-z0-9]{2,}")
    private val accents = Regex("\\p{M}")
    private val stop = "que para com uma dos das por como sobre capitulo escreva historia desenvolva onde qual quando mais este essa ele ela seu sua seus suas foi nao ao da de do os as em um no na se eu meu minha".split(" ").toSet()
    private val groups = listOf(
        "morte morreu morrer morto morta faleceu falecimento obito",
        "casa lar residencia moradia domicilio",
        "rei monarca soberano regente soberana rainha",
        "irma irmao irmaos fraternal",
        "segredo secreto oculto escondido sigilo confidencial",
        "barco navio embarcacao veleiro",
        "fuga fugiu escapar escapou fugir",
        "ferida ferimento machucado ferido ferida lesao",
        "arma espada lamina punhal adaga",
        "medo temor receio pavor terror",
        "viagem jornada trajeto percurso",
        "sumiu desapareceu desaparecimento desaparecido desaparecida",
        "promessa juramento prometeu jurou",
        "amigo amiga amizade companheiro companheira",
        "cidade vila povoado municipio",
        "pai papai progenitor", "mae mamae progenitora",
        "roubo furto roubou furtou", "amor paixao romance apaixonado",
        "conflito briga disputa confronto", "guerra batalha combate",
        "magia feitico encantamento feiticaria", "dinheiro ouro moedas fortuna",
        "floresta bosque mata", "prisao cadeia carcere", "cavalo montaria",
        "veneno envenenamento toxina", "identidade nome apelido"
    ).flatMap { group -> group.split(" ").map { it to group.substringBefore(' ') } }.toMap()

    fun terms(value: String): Set<String> = tokens.findAll(
        Normalizer.normalize(value.lowercase(), Normalizer.Form.NFD).replace(accents, "")
    ).map { it.value }.filterNot { it in stop }.toSet()

    // Sparse concept embeddings. Each dimension represents a concept or a local entity.
    private fun vector(terms: Set<String>) = terms.map { groups[it] ?: it }.toSet()

    fun searchTerms(query: String): Set<String> {
        val terms = terms(query)
        val concepts = vector(terms)
        return terms + groups.filterValues { it in concepts }.keys
    }

    fun similar(query: String, text: String): Boolean =
        vector(terms(query)).intersect(vector(terms(text))).isNotEmpty()

    fun rank(query: String, hits: List<Hit>): List<Hit> = scored(query, hits).map { it.first }

    internal fun scored(query: String, hits: List<Hit>, anchors: Set<String>? = null): List<Pair<Hit, Double>> {
        val exact = terms(query)
        val input = vector(exact)
        val linked = hits.filter { it.kind == LINKS || it.kind == CHARACTER }
            .filter { hit -> vector(terms(hit.body)).intersect(input).size >= 2 }
            .flatMap { terms(it.title) }.toSet()
        return hits.mapNotNull { hit ->
            val words = terms(hit.body)
            if (anchors != null && words.none { it in anchors }) return@mapNotNull null
            val concept = vector(words)
            val shared = input.count { it in concept }
            val literal = exact.count { it in words }
            val relation = linked.count { it in words }
            if (shared + relation == 0) return@mapNotNull null
            val score = (shared + literal + relation * .65) / sqrt(1.0 + concept.size)
            hit to score
        }.sortedByDescending { it.second }
    }

    private val sentenceBreak = Regex("(?<=[.!?])\\s+|\\n+")
    private val plot = Regex("segredo|promet|jurou|morreu|descobriu|revelou|decidiu|perdeu|recebeu|traiç|dívida|deve|ameaç|feri|desaparec|desabou|não |voltou|entregou|reconcilia|separaç", RegexOption.IGNORE_CASE)
    internal fun events(text: String): List<String> = text.split(sentenceBreak)
        .filter { plot.containsMatchIn(it) }.distinct()

    fun summary(text: String): String {
        val sentences = text.split(sentenceBreak).filter { it.isNotBlank() }.distinct()
        if (sentences.isEmpty()) return ""
        val relevant = sentences.filter { plot.containsMatchIn(it) }
        val chosen = (listOf(sentences.first(), sentences.last()) + relevant.take(3) +
            sentences[sentences.size / 2]).toSet()
        val ordered = sentences.filter { it in chosen }
        val quota = 520 / ordered.size
        return ordered.joinToString(" ") { it.take(quota) }.take(520)
    }
}
