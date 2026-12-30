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

val categories = listOf("Personagens", "Características físicas", "Personalidades", "Apelidos",
    "Relacionamentos", "Lugares", "Cronologia", "Acontecimentos importantes", "Segredos",
    "Regras do universo", "Decisões do autor", "Ideias para capítulos futuros", "Arcos narrativos",
    "Preferências de escrita", "Capítulos anteriores")
val states = listOf("Em discussão", SUGGESTION, "Aprovada", "Já ocorreu", DISCARDED, "Corrigida")
val profile = listOf("Apelidos", "Idade", "Aparência", "Personalidade", "História pessoal",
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
    childColumns = ["book"], onDelete = ForeignKey.CASCADE)], indices = [Index("book")])
data class Entry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val book: Long, val kind: String, val title: String = "", val text: String = "",
    val status: String = "", val category: String = "", val image: String = "",
    val number: Int = 0, val parent: Long = 0, val time: Long = System.currentTimeMillis(),
    val usage: String = "", val original: String = "",
    @ColumnInfo(defaultValue = "Público") val audience: String = PUBLIC,
    @ColumnInfo(defaultValue = "Autor") val origin: String = AUTHOR,
    @ColumnInfo(defaultValue = "0") val sourceId: Long = 0,
    @ColumnInfo(defaultValue = "") val summary: String = ""
)

@Entity(foreignKeys = [ForeignKey(entity = Entry::class, parentColumns = ["id"],
    childColumns = ["owner"], onDelete = ForeignKey.CASCADE)], indices = [Index("owner")])
data class Passage(@PrimaryKey(autoGenerate = true) val rowid: Long = 0,
                   val owner: Long, val body: String)

@Fts4(contentEntity = Passage::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity
data class SearchText(val body: String)

data class Hit(val kind: String, val title: String, val status: String, val category: String,
               val number: Int, val body: String, val owner: Long, val audience: String, val origin: String)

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

    @Transaction
    open suspend fun saveBook(book: Book): Long {
        val before = book(book.id)
        require(book.id == 0L || before != null) { "História excluída" }
        val id = putBook(book)
        if (before == null) putState(SceneState(id))
        else if (before.copy(updated = book.updated) != book) {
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
        updateState(current.copy(activeChapterId = id, sceneIndex = if (item.kind == SCENE) item.number else 0,
            workingRev = current.workingRev + 1, updatedAt = System.currentTimeMillis()))
    }

    private suspend fun revise(before: Entry?, after: Entry?) {
        val item = after ?: before ?: return
        if (item.kind in listOf(CHAT, VERSION) || before == after) return
        val current = state(item.book)!!
        val narrative = item.kind == CHAPTER || item.kind == SCENE
        val canonical = after?.status in facts || (before?.status in facts && (!narrative || after == null))
        val working = narrative || !canonical
        val active = if (narrative && after != null && after.status != DISCARDED) after.id
            else if (current.activeChapterId == item.id) fallback(item.book)?.id else current.activeChapterId
        updateState(current.copy(activeChapterId = active,
            sceneIndex = if (active == current.activeChapterId && !narrative) current.sceneIndex
                else if (after?.kind == SCENE) after.number else 0,
            canonRev = current.canonRev + if (canonical) 1 else 0,
            workingRev = current.workingRev + if (working) 1 else 0,
            updatedAt = System.currentTimeMillis()))
    }
    @Delete abstract suspend fun removeBook(book: Book)
    @Upsert protected abstract suspend fun put(entry: Entry): Long
    @Query("UPDATE Book SET updated=:time WHERE id=:id")
    protected abstract suspend fun touch(id: Long, time: Long)
    @Query("DELETE FROM Passage WHERE owner=:id")
    protected abstract suspend fun clear(id: Long)
    @Insert protected abstract suspend fun index(passages: List<Passage>)
    @Query("DELETE FROM Entry WHERE book=:book AND (id=:id OR (kind='Versão' AND parent=:id))")
    protected abstract suspend fun erase(book: Long, id: Long)

    @Transaction
    open suspend fun importBooks(stories: List<Pair<Book, List<Entry>>>) {
        for ((book, records) in stories) {
            val id = saveBook(book)
            val mapping = mutableMapOf<Long, Long>()
            for (entry in records) {
                require(entry.id > 0 && entry.id !in mapping)
                val saved = save(entry.copy(id = 0, book = id, parent = 0, sourceId = 0))
                mapping[entry.id] = saved.id
            }
            for (entry in records.filter { it.parent != 0L || it.sourceId != 0L }) {
                val saved = get(id, mapping.getValue(entry.id))!!
                put(saved.copy(parent = mapping[entry.parent] ?: 0, sourceId = mapping[entry.sourceId] ?: 0))
            }
            touch(id, book.updated)
        }
    }

    @Transaction
    open suspend fun remove(entry: Entry) {
        val before = get(entry.book, entry.id) ?: return
        erase(entry.book, entry.id)
        revise(before, null)
        touch(entry.book, System.currentTimeMillis())
    }

    @Transaction
    open suspend fun save(entry: Entry, checkpoint: Boolean = false): Entry {
        val previous = get(entry.book, entry.id)
        require(entry.id == 0L || previous != null) { "Registro ausente nesta história" }
        if (previous != null && previous == entry.copy(summary = previous.summary)) return previous
        if ((checkpoint || previous?.status == OFFICIAL && entry.status == DRAFT) && previous != null) {
            put(previous.copy(id = 0, kind = VERSION, parent = previous.id, time = System.currentTimeMillis()))
        }
        val record = if (entry.kind in listOf(CHAPTER, SCENE, ARCS))
            entry.copy(summary = Recall.summary(entry.text)) else entry
        val inserted = put(record)
        val saved = if (entry.id == 0L) record.copy(id = inserted) else record
        if (entry.kind != VERSION && (entry.kind != CHAT || entry.status != "Gerando")) {
            clear(saved.id)
            val parts = (entry.title + "\n" + entry.text).windowed(1100, 940, partialWindows = true)
            index(parts.map { Passage(owner = saved.id, body = it) })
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

    @Query("""SELECT kind,title,status,category,number,Passage.body,owner,audience,origin
        FROM Passage JOIN Entry ON Entry.id=owner WHERE book=:book AND status!='Descartada'
        AND (kind!='Capítulos' OR status='Oficial') AND kind NOT IN ('Versão','Conversa')
        AND (:viewer='' OR (category!='Desconhece' AND ((:opening AND kind='Personagens' AND audience='Público') OR (audience=:viewer AND (kind!='Personagens' OR :viewer!='Público')) OR
        (audience='Público' AND kind NOT IN ('Personagens','Meu personagem','Diário','Pertences','Conversa')))))
        ORDER BY Entry.id DESC,Passage.rowid DESC""")
    protected abstract suspend fun passages(book: Long, viewer: String, opening: Boolean): List<Hit>

    @Query("""SELECT kind,title,status,category,number,Passage.body,owner,audience,origin
        FROM Passage JOIN Entry ON Entry.id=owner WHERE book=:book AND kind='Meu personagem'
        AND status!='Descartada' AND category!='Desconhece' AND audience='Jogador'
        ORDER BY Entry.id DESC,Passage.rowid DESC""")
    protected abstract suspend fun playerPassages(book: Long): List<Hit>

    @Query("""SELECT DISTINCT owner FROM SearchText JOIN Passage ON Passage.rowid=SearchText.rowid
        JOIN Entry ON Entry.id=owner WHERE book=:book AND SearchText MATCH :terms""")
    protected abstract suspend fun lexical(book: Long, terms: String): List<Long>

    @Transaction
    open suspend fun candidates(id: Long, prompt: String, viewer: String = "", opening: Boolean = false): Candidates {
        val book = requireNotNull(book(id))
        val state = requireNotNull(state(id))
        val active = state.activeChapterId?.let { get(id, it) }?.takeIf {
            it.kind in listOf(CHAPTER, SCENE) && it.visibleTo(viewer) && it.status != DISCARDED && it.text.isNotBlank()
        } ?: fallback(id)?.takeIf { it.visibleTo(viewer) }
        val terms = Recall.terms(prompt).take(32)
        val owners = if (terms.isEmpty()) emptySet() else lexical(book.id,
            terms.joinToString(" OR ") { "\"$it\"" }).toSet()
        val hits = passages(book.id, viewer, opening).filter { it.owner != active?.id }
        val player = if (book.mode == IMMERSIVE) playerPassages(id) else emptyList()

        val ranked = Recall.rank(prompt, hits)
        val recent = hits.filter { it.status in facts }
            .distinctBy { it.owner }.take(20)
        val important = hits.filter { it.status == "Corrigida" || it.kind == RULES ||
            it.kind == KNOWLEDGE || it.kind == CHARACTER }.distinctBy { it.owner }
        val selected = ranked.sortedByDescending { it.owner in owners && it.status in facts }
        val foundations = hits.filter { it.kind in listOf(WORLD, RULES, PLAN, ARCS, LINKS, CHARACTER) }
        val memory = (player + foundations + selected + important + recent).distinct().take(96)
        val history = dialogue(book.id).filter { it.visibleTo(viewer) || it.category == OPENING }.reversed()
        return Candidates(book, state, active, memory, history)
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

@Database(entities = [Book::class, Entry::class, Passage::class, SearchText::class, SceneState::class], version = 4)
abstract class Stories : RoomDatabase() {
    abstract fun library(): Library
}
