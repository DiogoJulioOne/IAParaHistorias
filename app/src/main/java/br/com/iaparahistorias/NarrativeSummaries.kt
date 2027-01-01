package br.com.iaparahistorias

import androidx.room.withTransaction
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject

private const val EXTRACTIVE = "local-extrativo-3"
private fun digest(value: String) = sha256(value.toByteArray())

private data class SourceSet(val book: Book, val revision: Long, val entries: List<SummaryInput>)
private data class Draft(val node: NarrativeSummary, val links: List<SummarySource>)

internal class NarrativeSummaries(private val room: Stories, private val beforeBatch: suspend () -> Unit = {}) {
    private val dao = room.summaries()
    private val library = room.library()

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun observe(active: Flow<Long?>, running: Flow<Boolean>) {
        combine(active, running) { book, busy -> if (busy) null else book }.distinctUntilChanged()
            .flatMapLatest { book ->
                if (book == null) flowOf(null)
                else combine(dao.observe(book), dao.revisions(book)) { entries, revision ->
                    Triple(book, entries, revision)
                }.distinctUntilChanged()
            }.collectLatest { request ->
                if (request == null) return@collectLatest
                delay(350)
                try {
                    refresh(request.first)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // O próximo evento ou a reabertura retoma o trabalho. O chat usa as fontes originais.
                }
            }
    }

    private suspend fun sources(id: Long): SourceSet? {
        val book = library.book(id) ?: return null
        val state = library.state(id) ?: return null
        val entries = dao.inputs(id).filter {
            it.metadata.isBlank() || JSONObject(it.metadata).optString("presentation").lowercase() != "planejado"
        }
        return SourceSet(book.copy(updated = 0), state.canonRev, entries)
    }

    suspend fun refresh(id: Long): Int = withContext(Dispatchers.Default) {
        val initial = room.withTransaction {
            val source = sources(id) ?: return@withTransaction null
            Triple(source, dao.nodes(id), dao.links(id))
        } ?: return@withContext 0
        val (source, old, links) = initial
        if (old.any { it.level == "STORY" && it.state == "READY" && it.model == EXTRACTIVE && it.canonRev == source.revision } &&
            old.all { it.state == "READY" && it.contentHash == digest(it.content) }) return@withContext 0
        val index = old.associateBy { it.level to it.slot }
        val previous = links.groupBy { it.summary }
        val original = links.filter { it.entryId != null }.associateBy { it.entryId }
        val drafts = mutableListOf<Draft>()
        val now = System.currentTimeMillis()
        val used = mutableSetOf<Long>()
        val entries = source.entries.associateBy { it.id }
        suspend fun <T> read(inputs: List<SummaryInput>, transform: (Entry) -> T): List<T> {
            val result = ArrayList<T>(inputs.size)
            for (batch in inputs.chunked(64)) {
                currentCoroutineContext().ensureActive()
                val records = dao.sources(id, batch.map { it.id }).associateBy { it.id }
                for (input in batch) {
                    val entry = requireNotNull(records[input.id])
                    require(entry.revision == input.revision)
                    result.add(transform(entry))
                }
            }
            return result
        }
        val attached = source.entries.filter { it.sourceId in entries }.groupBy { it.sourceId }
        val obsolete = library.replacements(id).filter { it.length >= 3 && !it.startsWith("{") }

        suspend fun node(level: String, slot: Long, inputs: List<SummaryInput>,
                         children: List<NarrativeSummary>, premise: String = ""): NarrativeSummary {
            currentCoroutineContext().ensureActive()
            val saved = index[level to slot]
            val changed = inputs.filter { original[it.id]?.revision != it.revision }
            val hashes = read(changed) { entry ->
                entry.id to digest(entry.title + "\n" + entry.text + "\n" + entry.metadata)
            }.toMap()
            val refs = inputs.map { input ->
                val hash = hashes[input.id] ?: original.getValue(input.id).hash
                SummarySource(0, 0, input.id, null, input.revision, hash)
            } + children.map { child ->
                SummarySource(0, 0, null, child.id, child.updatedAt, child.hash)
            }
            val signature = digest("$EXTRACTIVE|$level|$slot|$premise|" +
                refs.joinToString("|") { "${it.entryId}:${it.revision}:${it.hash}" })
            if (saved != null && saved.state == "READY" && saved.hash == signature &&
                saved.contentHash == digest(saved.content) && (level != "STORY" || saved.canonRev == source.revision) &&
                previous[saved.id]?.size == refs.size) {
                used.add(saved.id)
                return saved
            }
            val parts = read(inputs) { entry ->
                val body = when {
                    entry.category == SCENE_NOTE -> {
                        val data = JSONObject(entry.text)
                        val fields = listOf("present", "location", "event", "actions", "dialogue", "injuries", "conditions",
                            "conflicts", "goal", "hooks", "pending")
                        fields.filterNot { source.book.mode == IMMERSIVE && it in listOf("actions", "dialogue") }.mapNotNull { key ->
                            data.optString(key).takeIf { it.isNotBlank() }
                        }.joinToString(" · ")
                    }
                    entry.summary.isNotBlank() && entry.text.length <= 520 -> entry.summary
                    else -> Recall.summary(entry.text)
                }
                val label = listOf(entry.title, entry.category).filter { it.isNotBlank() }.joinToString(" · ")
                if (label.isBlank()) body else "$label: $body"
            } + children.map { it.content }
            val text = condense(listOf(premise) + parts, level)
            require(text.isNotBlank())
            val review = children.any { it.state != "READY" } || obsolete.any { text.contains(it, ignoreCase = true) }
            val record = NarrativeSummary(saved?.id ?: 0, id, level, slot, text, signature, digest(text),
                source.revision, if (review) "REVIEW" else "READY", EXTRACTIVE, saved?.createdAt ?: now, now)
            if (saved != null) used.add(saved.id)
            drafts.add(Draft(record, refs))
            return record
        }

        val chapters = source.entries.filter { it.kind == CHAPTER }
        val scenes = source.entries.filter { it.kind == SCENE }
        val byChapter = scenes.groupBy { it.parent }
        val chapterIds = chapters.map { it.id }.toSet()
        val chapterNodes = mutableListOf<Pair<SummaryInput, NarrativeSummary>>()
        for (chapter in chapters) {
            val related = byChapter[chapter.id].orEmpty()
            val sub = related.map { scene ->
                node("SCENE", scene.id, listOf(scene) + attached[scene.id].orEmpty(), emptyList())
            }
            val inputs = listOf(chapter) + attached[chapter.id].orEmpty()
            val scenesInChapter = if (sub.isEmpty()) listOf(node("SCENE", -chapter.id, inputs, emptyList())) else sub
            chapterNodes.add(chapter to node("CHAPTER", chapter.id,
                if (sub.isEmpty()) emptyList() else inputs, scenesInChapter))
        }
        for (scene in scenes.filter { it.parent !in chapterIds }) {
            val leaf = node("SCENE", scene.id, listOf(scene) + attached[scene.id].orEmpty(), emptyList())
            chapterNodes.add(scene to node("CHAPTER", -scene.id, emptyList(), listOf(leaf)))
        }
        val arcs = mutableListOf<NarrativeSummary>()
        val groups = chapterNodes.sortedWith(compareBy({ it.first.number }, { it.first.id })).groupBy { (input, _) ->
            input.parent.takeIf { entries[it]?.kind == ARCS } ?: 0L
        }
        for ((parent, group) in groups) {
            if (parent != 0L) {
                arcs.add(node("ARC", parent, listOf(entries.getValue(parent)), group.map { it.second }))
            } else for (chunk in group.chunked(5)) {
                arcs.add(node("ARC", -chunk.first().first.id, emptyList(), chunk.map { it.second }))
            }
        }
        val sceneIds = scenes.map { it.id }.toSet()
        val global = source.entries.filter {
            it.kind !in listOf(CHAPTER, SCENE) && it.id !in groups && it.sourceId !in chapterIds &&
                it.sourceId !in sceneIds
        }
        if (arcs.isNotEmpty() || global.isNotEmpty()) {
            val premise = listOf(source.book.summary, source.book.opening).filter { it.isNotBlank() }.joinToString(" ")
            node("STORY", 0, global, arcs, premise)
        }

        val outdated = old.filter { it.id !in used }
        if (drafts.isEmpty() && outdated.isEmpty()) return@withContext 0
        val resolved = mutableMapOf<String, Long>()
        for (batch in drafts.chunked(8)) {
            beforeBatch()
            ensureActive()
            room.withTransaction {
                if (sources(id) != source) return@withTransaction false
                for ((record, refs) in batch) {
                    val inserted = dao.put(record)
                    val key = if (record.id == 0L) inserted else record.id
                    resolved[record.hash] = key
                    dao.clear(key)
                    dao.bind(refs.mapIndexed { position, link ->
                        link.copy(summary = key, position = position,
                            childId = if (link.childId == 0L) resolved.getValue(link.hash) else link.childId)
                    })
                }
                true
            }.also { if (!it) return@withContext 0 }
        }
        room.withTransaction {
            if (sources(id) == source) for (node in outdated) dao.remove(id, node.id)
        }
        drafts.size
    }
}

private fun condense(parts: List<String>, level: String): String {
    val limit = when (level) {
        "SCENE" -> 750
        "CHAPTER" -> 900
        "ARC" -> 1400
        else -> 1800
    }
    val unique = parts.filter { it.isNotBlank() }.distinct()
    val full = unique.joinToString("\n")
    if (full.length <= limit) return full
    // Preservar acontecimentos completos antes de distribuir o espaço restante entre as fontes.
    val events = Recall.events(full).filter { it.length <= 240 }
    val highlights = mutableListOf<String>()
    var used = 0
    for (event in events) {
        if (used + event.length + 1 > limit * 2 / 3) break
        highlights.add(event)
        used += event.length + 1
    }
    val quota = ((limit - used) / unique.size).coerceAtLeast(2)
    val outline = unique.joinToString("\n") { part ->
        if (part.length <= quota) part else {
            val condensed = Recall.summary(part)
            if (condensed.length <= quota) condensed
            else condensed.take(quota - 1).substringBeforeLast(' ', condensed.take(quota - 1)) + "…"
        }
    }
    return (highlights + outline).joinToString("\n").take(limit)
}
