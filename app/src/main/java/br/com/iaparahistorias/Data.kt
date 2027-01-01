package br.com.iaparahistorias

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

const val OPENING = "Abertura"
const val CHAT = "Conversa"
const val CHAPTER = "Capítulos"
const val CHARACTER = "Personagens"
const val MEMORY = "Memória"
const val PLAN = "Planejamento"
const val VERSION = "Versão"
const val OFFICIAL = "Oficial"
const val DRAFT = "Rascunho"
const val SUGGESTION = "Sugestão da IA"
const val DISCARDED = "Descartada"

val categories = listOf("Poderes", "Limitações", "Mortes", "Missões", "Objetivos", "Conflitos", "Investigações", "Ameaças", "Personagens", "Características físicas", "Personalidades", "Apelidos",
    "Relacionamentos", "Lugares", "Cronologia", "Acontecimentos importantes", "Segredos",
    "Regras do universo", "Decisões do autor", "Ideias para capítulos futuros", "Arcos narrativos",
    "Preferências de escrita", "Capítulos anteriores")
val states = listOf("Em discussão", SUGGESTION, DRAFT, OFFICIAL, "Aprovada", "Já ocorreu", DISCARDED, "Corrigida")
val profile = listOf("Apelidos", "Títulos", "Identidades alternativas", "Poderes", "Limitações", "Idade", "Aparência", "Personalidade", "História pessoal",
    "Habilidades", "Objetivos", "Medos", "Relacionamentos", "Situação atual", "Informações adicionais")

@Entity
data class Book(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String, val summary: String, val genre: String, val style: String,
    val cover: String, val created: Long = System.currentTimeMillis(),
    val updated: Long = created,
    @ColumnInfo(defaultValue = "Autor") val mode: String = AUTHOR,
    @ColumnInfo(defaultValue = "") val opening: String = ""
)

@Entity(foreignKeys = [ForeignKey(entity = Book::class, parentColumns = ["id"],
    childColumns = ["book"], onDelete = ForeignKey.CASCADE)], indices = [Index("book"), Index("book", "sourceId")])
data class Entry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val book: Long, val kind: String, val title: String = "", val text: String = "",
    val status: String = "", val category: String = "", val image: String = "",
    val number: Int = 0, val parent: Long = 0, val time: Long = System.currentTimeMillis(),
    val usage: String = "", val original: String = "",
    @ColumnInfo(defaultValue = "Público") val audience: String = PUBLIC,
    @ColumnInfo(defaultValue = "Autor") val origin: String = AUTHOR,
    @ColumnInfo(defaultValue = "0") val sourceId: Long = 0,
    @ColumnInfo(defaultValue = "") val summary: String = "",
    @ColumnInfo(defaultValue = "0") val revision: Long = 0,
    @ColumnInfo(defaultValue = "0") val sourceRevision: Long = 0,
    @ColumnInfo(defaultValue = "0") val supersedesId: Long = 0,
    @ColumnInfo(defaultValue = "''") val metadata: String = ""
)

@Entity(foreignKeys = [ForeignKey(entity = Entry::class, parentColumns = ["id"],
    childColumns = ["owner"], onDelete = ForeignKey.CASCADE)], indices = [Index("owner")])
data class Passage(@PrimaryKey(autoGenerate = true) val rowid: Long = 0,
                   val owner: Long, val body: String)

@Fts4(contentEntity = Passage::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity
data class SearchText(val body: String)

data class Hit(val kind: String, val title: String, val status: String, val category: String,
               val number: Int, val body: String, val owner: Long, val audience: String, val origin: String,
               val metadata: String = "")

internal class MemoryVisibility(private val identities: Identities, private val viewer: String,
                                private val opening: Boolean = false,
                                private val person: Entry? = identities.resolve(viewer)) {
    val perspective = person?.title ?: viewer

    fun allows(hit: Hit): Boolean = with(hit) {
        val meta = if (metadata.isBlank()) null else org.json.JSONObject(metadata)
        val subject = meta?.optLong("subject") ?: 0L
        when {
            kind == KNOWLEDGE && subject != 0L -> viewer.isBlank() || person?.id == subject ||
                (viewer == PLAYER_ONLY && identities.byId(subject)?.kind == PLAYER)
            kind == KNOWLEDGE -> viewer.isBlank() || (audience == perspective && perspective != PUBLIC)
            category == "Segredos" && audience == PUBLIC -> viewer.isBlank()
            kind == CHARACTER -> viewer.isBlank() || owner == person?.id ||
                (audience == PUBLIC && (opening || status in facts))
            viewer.isBlank() -> true
            kind in listOf(PLAYER, DIARY, ITEMS) -> false
            audience == PUBLIC -> true
            else -> audience == perspective
        }
    }
}

internal data class TextRetrieval(
    val snapshot: Candidates, val eligible: List<Hit>, val scored: List<Pair<Hit, Double>>,
    val priorities: List<Hit>, val recent: List<Hit>
)

@Dao
abstract class Library {
    @Query("SELECT * FROM Book ORDER BY updated DESC")
    abstract fun books(): Flow<List<Book>>
    @Query("SELECT * FROM Entry WHERE book=:book AND kind=:kind ORDER BY number,id")
    abstract fun entries(book: Long, kind: String): Flow<List<Entry>>
    @Query("SELECT * FROM Entry WHERE book=:book AND parent=:id AND kind='Versão' ORDER BY id DESC")
    abstract suspend fun versions(book: Long, id: Long): List<Entry>
    @Query("SELECT * FROM Entry WHERE id=:id AND book=:book")
    abstract suspend fun get(book: Long, id: Long): Entry?
    @Upsert protected abstract suspend fun putBook(book: Book): Long
    @Query("SELECT * FROM Book WHERE id=:id")
    abstract suspend fun book(id: Long): Book?
    @Query("SELECT * FROM SceneState WHERE storyId=:id")
    abstract suspend fun state(id: Long): SceneState?
    @Upsert protected abstract suspend fun putState(state: SceneState)

    @Query("""UPDATE Entry SET status='Sugestão · revisão desatualizada'
        WHERE book=:storyId AND kind='Conversa' AND status='Sugestão da IA'
        AND category IN ('Continuar','Reescrever','Trecho')""")
    protected abstract suspend fun invalidateSuggestions(storyId: Long)

    private suspend fun updateState(state: SceneState) {
        putState(state)
        invalidateSuggestions(state.storyId)
    }

    @Query("""UPDATE NarrativeSummary SET state='STALE' WHERE book=:book AND state='READY'
        AND (level='STORY' OR id IN (
            WITH RECURSIVE affected(id) AS (
                SELECT summary FROM SummarySource WHERE entryId=:source
                UNION SELECT s.summary FROM SummarySource s JOIN affected a ON s.childId=a.id
            ) SELECT id FROM affected
        ))""")
    protected abstract suspend fun invalidateSummaries(book: Long, source: Long)

    @Query("""SELECT n.* FROM NarrativeSummary n WHERE n.book=:book AND n.state='READY'
        AND EXISTS (SELECT 1 FROM NarrativeSummary r WHERE r.book=:book AND r.level='STORY'
            AND r.state='READY' AND r.canonRev=:canonRev)
        ORDER BY n.updatedAt DESC,n.id DESC""")
    protected abstract suspend fun summaries(book: Long, canonRev: Long): List<NarrativeSummary>

    @Query("""UPDATE NarrativeSummary SET state='REVIEW' WHERE book=:book AND (id=:id OR level='STORY')""")
    protected abstract suspend fun flagSummary(book: Long, id: Long)

    @Transaction
    open suspend fun saveBook(book: Book): Long {
        val before = book(book.id)
        require(book.id == 0L || before != null) { "História excluída" }
        val id = putBook(book)
        if (before == null) putState(SceneState(id))
        else if (before.copy(updated = book.updated) != book) {
            invalidateSummaries(book.id, 0)
            val current = state(book.id)!!
            updateState(current.copy(workingRev = current.workingRev + 1, updatedAt = book.updated))
        }
        return id
    }

    @Transaction
    open suspend fun createStory(book: Book, universe: String, player: Entry?, model: String): Book {
        require(book.id == 0L)
        val id = saveBook(book)
        if (universe.isNotBlank()) save(Entry(book = id, kind = WORLD, title = "Fundamentos",
            text = universe, status = "Aprovada"))
        if (player != null) save(player.copy(book = id))
        save(Entry(book = id, kind = CHAT, title = model, origin = model, category = OPENING,
            status = "Gerando"))
        return book.copy(id = id)
    }

    @Query("SELECT * FROM Entry WHERE book=:id AND kind='Conversa' AND category='Abertura' LIMIT 1")
    abstract suspend fun opening(id: Long): Entry?

    @Transaction
    open suspend fun retryOpening(id: Long, model: String): Boolean {
        val old = opening(id) ?: return false
        if (old.status == SUGGESTION || old.status == "Gerando") return false
        save(old.copy(title = model, origin = model, status = "Gerando", text = "", usage = ""))
        return true
    }

    @Query("UPDATE Entry SET status='Interrompida' WHERE kind='Conversa' AND status='Gerando'")
    abstract suspend fun recoverInterrupted()

    @Query("""SELECT * FROM Entry WHERE book=:id AND kind IN ('Capítulos','Cenas')
        AND status!='Descartada' AND text!='' ORDER BY CASE WHEN status='Rascunho' THEN 0 ELSE 1 END,
        id DESC LIMIT 1""")
    protected abstract suspend fun fallback(id: Long): Entry?

    @Transaction
    open suspend fun activate(book: Long, id: Long) {
        val item = get(book, id) ?: return
        val current = state(book) ?: return
        if (item.kind !in listOf(CHAPTER, SCENE) || current.activeChapterId == id) return
        updateState(current.reset().copy(activeChapterId = id, sceneIndex = if (item.kind == SCENE) item.number else 0,
            workingRev = current.workingRev + 1, updatedAt = System.currentTimeMillis()))
    }

    private suspend fun revise(before: Entry?, after: Entry?) {
        val item = after ?: before ?: return
        if (item.kind == VERSION || before == after) return
        if (item.kind == CHAT) {
            val current = state(item.book) ?: return
            if (current.sourceId == item.id && (after == null || after.status != SUGGESTION))
                updateState(current.reset().copy(workingRev = current.workingRev + 1))
            return
        }
        val current = state(item.book)!!
        val narrative = item.kind == CHAPTER || item.kind == SCENE
        val canonical = after?.status in facts || (before?.status in facts && (!narrative || after == null))
        val working = narrative || !canonical
        val active = if (narrative && after != null && after.isCurrent() &&
            (before == null || current.activeChapterId == item.id)) after.id
            else if (current.activeChapterId == item.id) fallback(item.book)?.id else current.activeChapterId
        val base = if (active != current.activeChapterId || current.sourceId == item.id ||
            (narrative && active == item.id && before?.text != after?.text)) current.reset() else current
        val revised = if (after?.category == SCENE_NOTE && after.status in facts)
            base.withDetails(org.json.JSONObject(after.text), after) else base
        updateState(revised.copy(activeChapterId = active,
            sceneIndex = if (active == current.activeChapterId && (!narrative || item.id != active)) current.sceneIndex
                else if (after?.kind == SCENE) after.number else 0,
            canonRev = current.canonRev + if (canonical) 1 else 0,
            workingRev = current.workingRev + if (working) 1 else 0,
            updatedAt = System.currentTimeMillis()))
    }
    @Delete abstract suspend fun removeBook(book: Book)
    @Upsert protected abstract suspend fun put(entry: Entry): Long
    @Query("UPDATE Book SET updated=:time WHERE id=:id")
    protected abstract suspend fun touch(id: Long, time: Long)
    @Query("""DELETE FROM Embedding WHERE book=:book AND NOT EXISTS
        (SELECT 1 FROM EmbeddingSource WHERE embedding=Embedding.id)""")
    protected abstract suspend fun clearUnusedEmbeddings(book: Long)

    @Query("DELETE FROM Passage WHERE owner=:id")
    protected abstract suspend fun clear(id: Long)
    @Insert protected abstract suspend fun index(passages: List<Passage>): List<Long>

    @Query("""SELECT p.body, s.embedding FROM Passage p JOIN EmbeddingSource s ON s.passage=p.rowid
        JOIN Embedding v ON v.id=s.embedding WHERE p.owner=:owner AND v.book=:book""")
    protected abstract suspend fun indexedPassages(owner: Long, book: Long): List<IndexedPassage>

    @Insert protected abstract suspend fun rebind(sources: List<EmbeddingSource>)
    @Query("DELETE FROM Entry WHERE book=:book AND (id=:id OR (kind='Versão' AND parent=:id))")
    protected abstract suspend fun erase(book: Long, id: Long)

    @Transaction
    open suspend fun importBooks(stories: List<Pair<Book, List<Entry>>>, scenes: List<String> = emptyList()) {
        for ((index, pair) in stories.withIndex()) {
            val (book, records) = pair
            val id = saveBook(book)
            val mapping = mutableMapOf<Long, Long>()
            for (entry in records) {
                require(entry.id > 0 && entry.id !in mapping)
                val saved = save(entry.copy(id = 0, book = id, parent = 0, sourceId = 0, metadata = "", supersedesId = 0))
                mapping[entry.id] = saved.id
            }
            for (entry in records.filter { it.parent != 0L || it.sourceId != 0L || it.metadata.isNotBlank() || it.supersedesId != 0L }) {
                val saved = get(id, mapping.getValue(entry.id))!!
                put(saved.copy(metadata = entry.metadata, parent = entry.parent, sourceId = entry.sourceId,
                    supersedesId = entry.supersedesId).remapReferences(mapping))
            }
            scenes.getOrNull(index)?.takeIf { it.isNotBlank() }?.let { putState(restoreState(id, it, mapping)) }
            touch(id, book.updated)
        }
    }

    @Query("SELECT * FROM Entry WHERE book=:book AND sourceId=:id AND kind!='Versão'")
    protected abstract suspend fun dependents(book: Long, id: Long): List<Entry>

    @Query("SELECT * FROM Entry WHERE book=:book AND kind IN ('Personagens','Meu personagem','Locais','Organizações')")
    abstract suspend fun entities(book: Long): List<Entry>

    @Query("""SELECT * FROM Entry WHERE book=:book AND kind='Conversa' AND status='Sugestão da IA'
        AND usage='' AND category IN ('Abertura','Conversa','Continuar','Escrever')
        ORDER BY id DESC LIMIT 3""")
    abstract suspend fun pendingTurns(book: Long): List<Entry>

    @Query("""SELECT * FROM Entry WHERE book=:book AND kind=:kind AND status NOT IN ('Descartada','Revisar origem')
        AND (title=:title COLLATE NOCASE OR metadata!='')""")
    abstract suspend fun comparable(book: Long, kind: String, title: String): List<Entry>

    @Query("""SELECT * FROM Entry WHERE book=:book AND kind='Conversa'
        AND title='Você' AND id<:id ORDER BY id DESC LIMIT 1""")
    protected abstract suspend fun previousTurn(book: Long, id: Long): Entry?

    @Transaction
    internal open suspend fun consolidate(base: SceneState, sources: List<Entry>, batch: MemoryBatch): Boolean {
        val story = book(base.storyId) ?: return false
        if (state(story.id) != base || sources.isEmpty() || sources.any {
            it.book != story.id || it.usage.isNotBlank() || get(story.id, it.id) != it ||
                !(it.kind == CHAT && it.status == SUGGESTION || it.kind == CHAPTER && it.status == OFFICIAL)
        }) return false
        val newest = sources.last()
        if (sources.any { it.audience != newest.audience }) return false
        val identities = Identities(entities(story.id))
        for (proposal in batch.records) {
            require(proposal.book == story.id && proposal.status == SUGGESTION)
            val source = sources.single { it.id == proposal.sourceId }
            require(source.revision == proposal.sourceRevision)
            val existing = comparable(story.id, proposal.kind, proposal.title)
            if (existing.any { it.title == proposal.title && it.text == proposal.text &&
                it.category == proposal.category && it.audience == proposal.audience && it.subject() == proposal.subject()
            }) continue
            if (proposal.isEntity() && identities.matching(proposal).isNotEmpty()) continue
            val candidate = proposal.copy(status = "Aprovada")
            val conflict = existing.any { candidate.incompatible(it) }
            val evidence = proposal.details().optString("evidence")
            val needsReview = story.mode == AUTHOR || conflict || proposal.future() ||
                proposal.kind in listOf(CHARACTER, ORGANIZATION, KNOWLEDGE, LINKS) ||
                proposal.details().has("change") || proposal.category in listOf("Resolvida", "Correção") ||
                evidence != proposal.text || story.mode == IMMERSIVE
            save(if (needsReview) proposal else candidate)
        }
        if (batch.scene != null) {
            val current = requireNotNull(state(story.id))
            if (story.mode == AUTHOR) {
                save(Entry(book = story.id, kind = MEMORY, title = SCENE_NOTE, category = SCENE_NOTE,
                    status = SUGGESTION, text = batch.scene.toString(), sourceId = newest.id,
                    audience = newest.audience, origin = newest.title))
            } else {
                val previous = if (current.audience == newest.audience || current.audience.isBlank()) current else current.reset()
                val details = batch.scene
                if (story.mode == IMMERSIVE) {
                    // A fonte das ações do jogador é sempre o turno que ele escreveu.
                    details.remove("actions")
                    details.remove("dialogue")
                    val user = if (newest.category == OPENING) null else previousTurn(story.id, newest.id)
                    if (user != null && user.audience == newest.audience && ContinuityManager.intent(CHAT, user.text) == IntentKind.NORMAL)
                        details.put("actions", user.text.takeLast(600))
                }
                putState(previous.withDetails(details, newest).copy(workingRev = current.workingRev + 1,
                    updatedAt = System.currentTimeMillis()))
            }
        }
        for (source in sources) put(source.copy(usage = "Memória processada"))
        return true
    }

    @Query("""SELECT v.text FROM Entry e JOIN Entry v ON e.id=v.parent AND v.book=e.book
        WHERE e.book=:book AND e.status='Corrigida' AND v.kind='Versão' AND v.text!='' AND v.text!=e.text
        AND length(v.text)<=:maxLength""")
    internal abstract suspend fun replacements(book: Long, maxLength: Int = Int.MAX_VALUE): List<String>

    private suspend fun reviewDependents(previous: Entry, after: Entry?) {
        for (item in dependents(previous.book, previous.id)) {
            if (item.status in listOf(REVIEW, DISCARDED)) continue
            val quote = item.details().optString("evidence")
            val confirmed = after != null && after.status in facts && quote.isNotBlank() && quote in after.text
            if (confirmed) put(item.copy(sourceRevision = after!!.revision))
            else save(item.copy(status = REVIEW, sourceId = if (after == null) 0L else item.sourceId), true)
        }
    }

    @Transaction
    open suspend fun remove(entry: Entry) {
        val before = get(entry.book, entry.id) ?: return
        if (before.status in facts) invalidateSummaries(before.book, before.id)
        reviewDependents(before, null)
        erase(entry.book, entry.id)
        clearUnusedEmbeddings(entry.book)
        revise(before, null)
        touch(entry.book, System.currentTimeMillis())
    }

    @Transaction
    open suspend fun save(entry: Entry, checkpoint: Boolean = false): Entry {
        val previous = get(entry.book, entry.id)
        require(entry.id == 0L || previous != null) { "Registro ausente nesta história" }
        if (previous != null && previous == entry.copy(summary = previous.summary)) return previous
        val source = if (entry.sourceId != 0L) get(entry.book, entry.sourceId) else null
        require(entry.sourceId == 0L || source != null || entry.status == REVIEW)
        require(entry.sourceId == 0L || entry.id != entry.sourceId)
        require(entry.sourceId == 0L || source?.sourceId != entry.id || entry.id == 0L)
        val meta = entry.details()
        if (entry.category == SCENE_NOTE && entry.status in facts) require(org.json.JSONObject(entry.text).length() > 0)
        for (field in listOf("subject", "target", "depends")) {
            val ref = meta.optLong(field)
            require(ref == 0L || get(entry.book, ref) != null) { "Referência de outra história" }
        }
        val snapshot = previous != null && (checkpoint || entry.status == "Corrigida" ||
            (entry.kind != CHAT && entry.kind != VERSION && previous.status in facts))
        val version = if (previous != null && snapshot)
            put(previous.copy(id = 0, kind = VERSION, parent = previous.id, time = System.currentTimeMillis()))
        else 0L
        val changed = entry.copy(usage = if (entry.kind == CHAPTER && previous?.text != entry.text) "" else entry.usage,
            revision = if (previous == null || entry.kind == CHAT) entry.revision else previous.revision + 1,
            sourceRevision = source?.revision ?: entry.sourceRevision,
            supersedesId = if (entry.status == "Corrigida" && version != 0L) version else entry.supersedesId)
        val record = if (entry.kind in listOf(CHAPTER, SCENE, ARCS))
            changed.copy(summary = Recall.summary(entry.text)) else changed
        if (record.status in facts || previous?.status in facts) invalidateSummaries(record.book, record.id)
        if (record.status in facts && record.sourceId != 0L) invalidateSummaries(record.book, record.sourceId)
        val inserted = put(record)
        val saved = if (entry.id == 0L) record.copy(id = inserted) else record
        if (entry.kind != VERSION && (entry.kind != CHAT || entry.status != "Gerando")) {
            val retained = if (previous != null && saved.kind != CHAT && saved.isCurrent() && saved.text.isNotBlank())
                indexedPassages(saved.id, saved.book).associate { it.body to it.embedding }
            else emptyMap()
            clear(saved.id)
            val parts = (entry.title + "\n" + entry.text).windowed(1100, 940, partialWindows = true)
            val ids = index(parts.map { Passage(owner = saved.id, body = it) })
            if (retained.isNotEmpty()) {
                val unchanged = parts.mapIndexedNotNull { i, text ->
                    retained[text]?.let { EmbeddingSource(ids[i], it, saved.revision) }
                }
                if (unchanged.isNotEmpty()) rebind(unchanged)
            }
            if (previous != null && entry.kind != CHAT) clearUnusedEmbeddings(entry.book)
        }
        if (previous != null && (previous.text != saved.text || previous.status != saved.status)) {
            reviewDependents(previous, saved)
        }
        revise(previous, saved)
        touch(entry.book, System.currentTimeMillis())
        return saved
    }

    @Query("SELECT * FROM Entry WHERE book=:book ORDER BY id")
    abstract suspend fun all(book: Long): List<Entry>

    @Query("SELECT * FROM Entry WHERE book=:book AND kind=:kind AND title=:title COLLATE NOCASE")
    abstract suspend fun related(book: Long, kind: String, title: String): List<Entry>

    @Query("""SELECT * FROM Entry WHERE book=:book AND kind='Conversa' AND text!=''
        AND (title='Você' OR status='Sugestão da IA') ORDER BY id DESC LIMIT 12""")
    protected abstract suspend fun dialogue(book: Long): List<Entry>

    @Query("""SELECT kind,title,status,category,number,Passage.body,owner,audience,origin,metadata
        FROM Passage JOIN Entry ON Entry.id=owner WHERE book=:book AND status NOT IN ('Descartada','Revisar origem')
        AND (kind!='Capítulos' OR status IN ('Oficial','Corrigida')) AND kind NOT IN ('Versão','Conversa')
        AND (kind!='Capítulos' OR owner IN (:owners) OR owner IN
            (SELECT id FROM Entry WHERE book=:book AND kind='Capítulos' AND status IN ('Oficial','Corrigida') ORDER BY id DESC LIMIT 20))
        AND category!='Desconhece' AND (:viewer='' OR audience IN (:viewer,'Público') OR kind='Personagens' OR metadata!='')
        ORDER BY Entry.id DESC,Passage.rowid DESC""")
    protected abstract suspend fun passages(book: Long, viewer: String, owners: List<Long>): List<Hit>

    @Query("""SELECT kind,title,status,category,number,Passage.body,owner,audience,origin,metadata
        FROM Passage JOIN Entry ON Entry.id=owner WHERE book=:book AND kind='Meu personagem'
        AND status!='Descartada' AND category!='Desconhece' AND audience='Jogador'
        ORDER BY Entry.id DESC,Passage.rowid DESC""")
    protected abstract suspend fun playerPassages(book: Long): List<Hit>

    @Query("""SELECT DISTINCT owner FROM SearchText JOIN Passage ON Passage.rowid=SearchText.rowid
        JOIN Entry ON Entry.id=owner WHERE book=:book AND status NOT IN ('Descartada','Revisar origem')
        AND kind NOT IN ('Versão','Conversa') AND SearchText MATCH :terms""")
    protected abstract suspend fun lexical(book: Long, terms: String): List<Long>

    @Query("SELECT e.id FROM Entry e WHERE e.book=:book " + validOrigin)
    protected abstract suspend fun currentSources(book: Long): List<Long>

    @Transaction
    open suspend fun candidates(id: Long, prompt: String, viewer: String = "", opening: Boolean = false): Candidates =
        retrieve(id, prompt, viewer, opening, false).snapshot

    // O mecanismo híbrido chama esta leitura dentro da transação de validação final.
    internal suspend fun retrieve(id: Long, prompt: String, viewer: String, opening: Boolean,
                                  hybrid: Boolean): TextRetrieval {
        val book = requireNotNull(book(id))
        val state = requireNotNull(state(id))
        val active = state.activeChapterId?.let { get(id, it) }?.takeIf {
            it.kind in listOf(CHAPTER, SCENE) && it.visibleTo(viewer) && it.status != DISCARDED && it.text.isNotBlank()
        } ?: fallback(id)?.takeIf { it.visibleTo(viewer) }
        val identities = Identities(entities(id))
        val visibility = if (hybrid) requireNotNull(scopedVisibility(identities, viewer)) { "Perspectiva inválida" }
            else MemoryVisibility(identities, viewer, opening)
        val perspective = visibility.perspective
        val scene = if (viewer.isBlank() || state.audience in listOf("", PUBLIC, perspective)) state else state.reset()
        val query = "$prompt ${identities.aliases(prompt)} ${scene.location} ${scene.immediateGoal} ${scene.lastEvent}"
        val terms = Recall.searchTerms(query).take(32)
        val owners = if (terms.isEmpty()) emptySet() else lexical(book.id,
            terms.joinToString(" OR ") { "\"$it\"" }).toSet()
        val valid = if (hybrid) currentSources(id).toHashSet() else null
        val hits = passages(book.id, perspective, owners.toList()).filter {
            it.owner != active?.id && (valid == null || it.owner in valid && it.audience != PRIVATE) &&
                (visibility.allows(it) || viewer == PLAYER_ONLY && it.audience == PLAYER_ONLY &&
                    it.kind in listOf(PLAYER, DIARY, ITEMS))
        }
        val player = if (book.mode == IMMERSIVE && (!hybrid || viewer == PLAYER_ONLY))
            playerPassages(id).filter { valid == null || it.owner in valid } else emptyList()

        val scored = Recall.scored(query, hits, if (hybrid) HybridRanking.anchors(query) else null)
        val ranked = scored.map { it.first }
        val recent = hits.filter { it.status in facts }
            .distinctBy { it.owner }.take(20)
        val important = hits.filter { it.status == "Corrigida" || it.kind == RULES ||
            it.kind == KNOWLEDGE || it.kind == CHARACTER }.distinctBy { it.owner }
        val matching = hits.filter { it.owner in owners }
        val selected = (if (hybrid) matching + ranked else ranked + matching)
            .distinct().sortedByDescending { it.status in facts }
        val foundations = hits.filter { it.kind in listOf(WORLD, RULES, ORGANIZATION, LOCATIONS, CHARACTER) ||
            it.status == "Corrigida" }.distinctBy { it.owner }
        val corrected = foundations.filter { it.status == "Corrigida" }
        val keyFacts = foundations.filter { it.status in facts && it.kind in listOf(WORLD, RULES) }
        val ongoing = hits.filter { it.kind in listOf(PLAN, ARCS, LINKS, PENDING) }
        val timeline = hits.filter { it.kind == TIMELINE && it.status in facts }
            .distinctBy { it.owner }.sortedWith(compareBy({ it.number }, { it.owner }))
        val memory = (player + corrected + keyFacts + selected + foundations + important + ongoing + timeline + recent)
            .distinct().take(96)
        val history = dialogue(book.id).filter { it.visibleTo(perspective) ||
            (it.category == OPENING && it.audience == PUBLIC) }.reversed()
        val obsolete = replacements(id).filter { it.length >= 3 && !it.startsWith("{") }.distinct()
        var snapshot = Candidates(book, scene, active, memory, history, obsolete)
        if (!hybrid && !opening && viewer in listOf("", PUBLIC, PLAYER_ONLY)) {
            val nodes = try {
                summaries(id, state.canonRev)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: android.database.sqlite.SQLiteException) {
                emptyList()
            }
            val conflict = nodes.firstOrNull { node ->
                node.contentHash != sha256(node.content.toByteArray()) || snapshot.current(node.content) != node.content
            }
            if (conflict != null) flagSummary(id, conflict.id)
            else if (nodes.isNotEmpty()) {
                val direct = selected.map { it.owner }.toSet()
                snapshot = snapshot.copy(summaries = nodes, direct = direct)
            }
        }
        val priorities = player + corrected + keyFacts + foundations + important + ongoing
        return TextRetrieval(snapshot, hits, scored, priorities, recent)
    }

    @Transaction
    open suspend fun finish(base: SceneState, message: Entry, patch: Patch?, valid: () -> Boolean): Boolean {
        val current = state(base.storyId) ?: return false
        if (message.book != base.storyId || get(message.book, message.id)?.status != "Gerando") return false
        val accepted = message.status == SUGGESTION && message.text.isNotBlank() && valid() && current == base && patch != null && patch.storyId == base.storyId &&
            patch.activeId == base.activeChapterId
        val result = if (!accepted && message.status == SUGGESTION)
            message.copy(status = "Sugestão · revisão desatualizada") else message
        save(result)
        if (!accepted) return false
        val updated = current.copy(location = patch!!.location ?: current.location,
            immediateGoal = patch.goal ?: current.immediateGoal)
        if (updated != current) updateState(updated.copy(workingRev = current.workingRev + 1,
            updatedAt = System.currentTimeMillis()))
        return true
    }

    @Transaction
    open suspend fun applySuggestion(item: Entry): Entry? {
        if (item.kind != CHAT || item.status != SUGGESTION || item.category !in listOf("Reescrever", "Trecho", "Continuar")) return null
        if (get(item.book, item.id) != item || book(item.book)?.mode != AUTHOR) return null
        val target = get(item.book, item.parent) ?: return null
        if (target.kind != CHAPTER || target.text != item.original) return null
        val result = when (item.category) {
            "Trecho" -> {
                val end = item.image.toIntOrNull() ?: return null
                if (item.number !in 0..end || end > target.text.length) return null
                target.text.replaceRange(item.number, end, item.text)
            }
            "Continuar" -> target.text + "\n\n" + item.text
            else -> item.text
        }
        return save(target.copy(text = result, status = DRAFT), true)
    }
}

val migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Book ADD COLUMN mode TEXT NOT NULL DEFAULT 'Autor'")
        db.execSQL("ALTER TABLE Entry ADD COLUMN audience TEXT NOT NULL DEFAULT 'Público'")
        db.execSQL("ALTER TABLE Entry ADD COLUMN origin TEXT NOT NULL DEFAULT 'Autor'")
        db.execSQL("ALTER TABLE Entry ADD COLUMN sourceId INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE Entry ADD COLUMN summary TEXT NOT NULL DEFAULT ''")
        db.execSQL("UPDATE Entry SET origin=title WHERE kind='Conversa' AND title!='Você'")
        db.execSQL("UPDATE Entry SET summary=substr(text,1,520) WHERE kind='Capítulos'")
        db.execSQL("INSERT INTO Passage(owner,body) SELECT id,text FROM Entry WHERE kind='Conversa' AND text!=''")
    }
}

val openingMigration = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Book ADD COLUMN opening TEXT NOT NULL DEFAULT ''")
    }
}

@Database(entities = [Book::class, Entry::class, Passage::class, SearchText::class, SceneState::class,
    Embedding::class, EmbeddingSource::class, NarrativeSummary::class, SummarySource::class], version = 7)
abstract class Stories : RoomDatabase() {
    abstract fun library(): Library
    internal abstract fun embeddings(): EmbeddingDao
    internal abstract fun summaries(): SummaryDao
}
