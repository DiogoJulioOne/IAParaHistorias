package br.com.iaparahistorias

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

const val REVIEW = "Revisar origem"
const val ORGANIZATION = "Organizações"
const val PENDING = "Pendências"
const val SCENE_NOTE = "Estado da cena"

enum class MemoryLayer(val label: String) {
    PERMANENT("Permanente"), LONG("Longo prazo"), MEDIUM("Médio prazo"), IMMEDIATE("Imediata")
}

fun Entry.layer(): MemoryLayer = when {
    kind in listOf(CHAT, SCENE, DIARY, ITEMS) || category == SCENE_NOTE -> MemoryLayer.IMMEDIATE
    kind in listOf(PLAN, ARCS, PENDING) || category in listOf("Segredos", "Objetivos", "Missões",
        "Conflitos", "Investigações", "Ameaças", "Ideias para capítulos futuros", "Arcos narrativos") ->
        MemoryLayer.MEDIUM
    kind in listOf(TIMELINE, LINKS, CHAPTER, KNOWLEDGE) || category in listOf("Mortes", "Cronologia",
        "Acontecimentos importantes", "Relacionamentos", "Capítulos anteriores", "Decisões do autor") ->
        MemoryLayer.LONG
    else -> MemoryLayer.PERMANENT
}

fun Entry.future() = kind == PLAN || category == "Ideias para capítulos futuros" ||
    details().optString("presentation").equals("Planejado", true)

fun Entry.details() = if (metadata.isBlank()) JSONObject() else JSONObject(metadata)
fun Entry.subject() = details().optLong("subject")
fun Entry.isEntity() = kind in listOf(PLAYER, CHARACTER, ORGANIZATION, LOCATIONS)
fun Entry.isCurrent() = status != DISCARDED && status != REVIEW && category != "Desconhece"

private fun normalized(value: String) = Normalizer.normalize(value.trim(), Normalizer.Form.NFC).lowercase()

fun Entry.names(): Set<String> {
    val fields = if (kind in listOf(CHARACTER, PLAYER)) runCatching { JSONObject(text) }.getOrNull() else null
    return (listOf(title) + listOf("Apelidos", "Títulos", "Identidades alternativas").flatMap {
        fields?.optString(it).orEmpty().split(',', ';', '\n')
    }).map(::normalized).filter(String::isNotBlank).toSet()
}

class Identities(records: List<Entry>) {
    private val entities = records.filter { it.isEntity() && it.isCurrent() }
    fun resolve(name: String): Entry? = entities.singleOrNull { normalized(name) in it.names() }
    fun matching(record: Entry) = entities.filter { it.id != record.id && it.names().any(record.names()::contains) }
    fun byId(id: Long) = entities.firstOrNull { it.id == id }
    fun aliases(prompt: String): String = entities.filter { entity ->
        entity.names().any { name ->
            name.length > 1 && Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(name) +
                "(?![\\p{L}\\p{N}])").containsMatchIn(normalized(prompt)) && resolve(name)?.id == entity.id
        }
    }.joinToString(" ") { it.title }
}

fun Entry.incompatible(other: Entry): Boolean {
    if (id == other.id || book != other.book || kind != other.kind || audience != other.audience ||
        status !in facts || other.status !in facts || future() || other.future()) return false
    if (kind == TIMELINE && number != other.number) return false
    if (kind == LINKS && (subject() != other.subject() ||
        details().optLong("target") != other.details().optLong("target"))) return false
    if (kind == KNOWLEDGE && subject() != other.subject()) return false
    val sameTopic = normalized(title) == normalized(other.title) ||
        (subject() != 0L && subject() == other.subject() && category == other.category)
    if (!sameTopic) return false
    val previous = other.details().optString("date")
    val next = details().optString("date")
    if (previous.isNotBlank() && next.isNotBlank() && previous != next) return false
    return text.trim() != other.text.trim() || category != other.category ||
        (kind == TIMELINE && details().optString("place") != other.details().optString("place"))
}

fun Entry.contextDetails(): String {
    val meta = details()
    val parts = mutableListOf<String>()
    if (kind == TIMELINE) parts += "Ordem real $number"
    for ((key, label) in listOf("date" to "Data", "presentation" to "Apresentação",
        "readerOrder" to "Ordem de leitura", "place" to "Local", "consequences" to "Consequências",
        "depends" to "Depende de", "learned" to "Como soube", "when" to "Quando soube",
        "change" to "Evolução", "subject" to "Entidade", "target" to "Destino")) {
        val value = meta.optString(key)
        if (value.isNotBlank() && value != "0") parts += "$label $value"
    }
    return parts.joinToString(" · ")
}

fun Entry.remapReferences(ids: Map<Long, Long>): Entry {
    val meta = details()
    for (field in listOf("subject", "target", "depends")) {
        if (meta.has(field)) meta.put(field, ids[meta.optLong(field)] ?: 0L)
    }
    return copy(parent = ids[parent] ?: 0, sourceId = ids[sourceId] ?: 0,
        supersedesId = ids[supersedesId] ?: 0, metadata = if (meta.length() == 0) "" else meta.toString())
}

internal fun JSONArray.ids(): List<Long> = (0 until length()).map { getLong(it) }
